package com.cloudbase.service.backup;

import com.cloudbase.entity.BackupEntity;
import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.entity.UserEntity;
import com.cloudbase.model.BackupKind;
import com.cloudbase.model.BackupStatus;
import com.cloudbase.model.ServiceSourceType;
import com.cloudbase.model.ServiceStatus;
import com.cloudbase.repository.BackupRepository;
import com.cloudbase.service.deploy.ServiceLocks;
import com.cloudbase.service.support.AccessGuard;
import com.cloudbase.service.support.AfterCommit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;

/** Backups of databases and of app volumes: one a day by itself, more on request, and putting one back. */
@Service
public class BackupService {

    private static final Logger log = LoggerFactory.getLogger(BackupService.class);
    private static final Duration DAILY = Duration.ofHours(24);
    /** Each holds a request thread for as long as the visitor's connection needs. */
    private static final int PARALLEL_DOWNLOADS = 6;
    /** So one account cannot hold every place. */
    private static final int DOWNLOADS_PER_USER = 2;

    private final AccessGuard access;
    private final BackupRepository backups;
    private final BackupWorker worker;
    private final BackupHost host;
    private final ServiceLocks locks;
    private final TransactionTemplate transactions;
    private final Semaphore downloads = new Semaphore(PARALLEL_DOWNLOADS);
    private final Map<String, Integer> downloadsByUser = new ConcurrentHashMap<>();

    BackupService(AccessGuard access, BackupRepository backups, BackupWorker worker, BackupHost host,
                  ServiceLocks locks, TransactionTemplate transactions) {
        this.access = access;
        this.backups = backups;
        this.worker = worker;
        this.host = host;
        this.locks = locks;
        this.transactions = transactions;
    }

    /** A backup file ready to be sent. */
    public record Download(String userId, String fileName, long size, Content content) {
    }

    public interface Content {
        void writeTo(OutputStream out) throws IOException;
    }

    @Transactional(readOnly = true)
    public List<BackupEntity> list(String serviceId, UserEntity user) {
        access.service(serviceId, user);
        return backups.findByServiceIdOrderByCreatedAtDesc(serviceId);
    }

    @Transactional
    public BackupEntity create(String serviceId, UserEntity user) {
        AccessGuard.requireCanManage(user);
        access.service(serviceId, user);
        ServiceEntity service = access.lockedService(serviceId);
        requirePossible(service);
        BackupEntity backup = open(serviceId, BackupKind.MANUAL);
        AfterCommit.run(() -> worker.save(serviceId, backup.getId()));
        return backup;
    }

    @Transactional
    public BackupEntity restore(String serviceId, String backupId, UserEntity user) {
        AccessGuard.requireCanManage(user);
        access.service(serviceId, user);
        ServiceEntity service = access.lockedService(serviceId);
        requirePossible(service);
        if (!BackupRecipe.canBeRestored(service)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This older MySQL service stores its tables in MySQL's own "
                    + "system schema, which cannot be replaced here. Download the backup and load it into a new MySQL service.");
        }
        BackupEntity backup = ready(serviceId, backupId);
        backup.setStatus(BackupStatus.RESTORING);
        backup.setMessage(null);
        BackupEntity safety = open(serviceId, BackupKind.BEFORE_RESTORE);
        log.info("Restoring backup {} of {}, requested by {}", backupId, serviceId, user.getId());
        AfterCommit.run(() -> worker.restore(serviceId, backupId, safety.getId()));
        return backup;
    }

    public void delete(String serviceId, String backupId, UserEntity user) {
        AccessGuard.requireCanManage(user);
        ServiceEntity service = access.service(serviceId, user);
        find(serviceId, backupId);
        locks.runExclusively(List.of(serviceId), () -> delete(service, backupId)); // never while one is being put back
    }

    private void delete(ServiceEntity service, String backupId) {
        BackupEntity backup = find(service.getId(), backupId);
        if (BackupStatus.BUSY.contains(backup.getStatus())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This backup is in use. Wait until it is finished.");
        }
        try {
            host.delete(service, List.of(backup));
        } catch (RuntimeException e) {
            log.warn("Backup {} not deleted: {}", backupId, e.getMessage());
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "The backup could not be deleted. Try again in a minute.");
        }
        transactions.executeWithoutResult(tx -> backups.deleteById(backupId));
    }

    public Download download(String serviceId, String backupId, UserEntity user) {
        ServiceEntity service = access.service(serviceId, user);
        BackupEntity backup = ready(serviceId, backupId);
        log.info("Backup {} of {} downloaded by {}", backupId, serviceId, user.getId());
        return new Download(user.getId(), BackupHost.fileName(backup, BackupRecipe.of(service)),
                backup.getSizeBytes() == null ? -1 : backup.getSizeBytes(), out -> {
                    try (InputStream file = host.open(service, backup)) {
                        file.transferTo(out);
                    }
                });
    }

    /** Runs a download, unless too many are running already. */
    public void send(Download download, OutputStream out) throws IOException {
        try {
            if (downloadsByUser.merge(download.userId(), 1, Integer::sum) > DOWNLOADS_PER_USER) {
                throw tooMany("Wait until one of your other downloads is finished.");
            }
            if (!downloads.tryAcquire()) {
                throw tooMany("Too many downloads right now. Try again in a minute.");
            }
            try {
                download.content().writeTo(out);
            } finally {
                downloads.release();
            }
        } finally {
            downloadsByUser.computeIfPresent(download.userId(), (id, count) -> count > 1 ? count - 1 : null);
        }
    }

    private static ResponseStatusException tooMany(String message) {
        return new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, message);
    }

    @Scheduled(fixedDelayString = "${cloudbase.backup.check-ms:600000}", initialDelayString = "${cloudbase.backup.check-initial-ms:300000}")
    void makeDailyBackups() {
        for (String serviceId : backups.findServicesDue(Instant.now().minus(DAILY), BackupStatus.BUSY)) {
            try {
                transactions.executeWithoutResult(tx -> {
                    access.lockedService(serviceId);
                    if (backups.existsByServiceIdAndStatusIn(serviceId, BackupStatus.BUSY)) return;
                    BackupEntity backup = open(serviceId, BackupKind.DAILY);
                    AfterCommit.run(() -> worker.save(serviceId, backup.getId()));
                });
            } catch (RuntimeException e) {
                log.warn("Daily backup of {} not started: {}", serviceId, e.getMessage());
            }
        }
    }

    private void requirePossible(ServiceEntity service) {
        if (!BackupRecipe.fits(service)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "This service keeps no data. Add a volume in Settings to store files that are backed up.");
        }
        if (backups.existsByServiceIdAndStatusIn(service.getId(), BackupStatus.BUSY)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A backup or restore is already running.");
        }
        if (service.getSourceType() == ServiceSourceType.DATABASE && service.getStatus() != ServiceStatus.RUNNING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The database must be running. Start it, then try again.");
        }
        if (service.getStatus() == ServiceStatus.BUILDING || service.getStatus() == ServiceStatus.DEPLOYING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A deploy is running. Wait for it to finish, then try again.");
        }
    }

    private BackupEntity open(String serviceId, BackupKind kind) {
        return backups.save(BackupEntity.builder()
                .id("bk-" + UUID.randomUUID().toString().substring(0, 12))
                .serviceId(serviceId)
                .kind(kind)
                .status(BackupStatus.RUNNING)
                .createdAt(Instant.now())
                .build());
    }

    private BackupEntity ready(String serviceId, String backupId) {
        BackupEntity backup = find(serviceId, backupId);
        if (backup.getStatus() != BackupStatus.READY) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This backup is not ready to use.");
        }
        return backup;
    }

    /** Only among this service's own, so an id from another account finds nothing. */
    private BackupEntity find(String serviceId, String backupId) {
        return backups.findByIdAndServiceId(backupId, serviceId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Backup not found"));
    }
}
