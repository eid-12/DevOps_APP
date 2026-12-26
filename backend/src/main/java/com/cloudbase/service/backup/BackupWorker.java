package com.cloudbase.service.backup;

import com.cloudbase.entity.BackupEntity;
import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.model.BackupKind;
import com.cloudbase.model.BackupStatus;
import com.cloudbase.model.ServiceStatus;
import com.cloudbase.repository.BackupRepository;
import com.cloudbase.repository.ServiceRepository;
import com.cloudbase.service.ContainerRuntimeService;
import com.cloudbase.service.DeploymentEventPublisher;
import com.cloudbase.service.NotificationService;
import com.cloudbase.service.deploy.DeploymentRecorder;
import com.cloudbase.service.deploy.ServiceLocks;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Makes and restores backups in the background, a few at a time and never while the same service is being deployed or
 * deleted. Holds no database transaction while the host works.
 */
@Component
class BackupWorker {

    private static final Logger log = LoggerFactory.getLogger(BackupWorker.class);
    private static final int PARALLEL = 2;
    private static final int KEEP_DAILY = 7;
    private static final int KEEP_OTHERS = 5;
    private static final int KEEP_FAILED = 3;
    /** Whatever their size: the newest, and the one before it. */
    private static final int KEEP_ALWAYS = 2;
    private static final long MAX_TOTAL_BYTES = 5L << 30;
    private static final String INTERRUPTED = "Interrupted by an update of CloudBase. Please try again.";

    private final BackupRepository backups;
    private final ServiceRepository services;
    private final BackupHost host;
    private final ContainerRuntimeService runtime;
    private final DeploymentRecorder deployments;
    private final DeploymentEventPublisher events;
    private final NotificationService notifications;
    private final ServiceLocks locks;
    private final TransactionTemplate transactions;
    private final ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();

    BackupWorker(BackupRepository backups, ServiceRepository services, BackupHost host, ContainerRuntimeService runtime,
                 DeploymentRecorder deployments, DeploymentEventPublisher events, NotificationService notifications,
                 ServiceLocks locks, TransactionTemplate transactions) {
        this.backups = backups;
        this.services = services;
        this.host = host;
        this.runtime = runtime;
        this.deployments = deployments;
        this.events = events;
        this.notifications = notifications;
        this.locks = locks;
        this.transactions = transactions;
        executor.setThreadNamePrefix("backup-");
        executor.setCorePoolSize(PARALLEL);
        executor.setMaxPoolSize(PARALLEL);
        executor.initialize();
    }

    @PreDestroy
    void stop() {
        executor.shutdown();
    }

    void save(String serviceId, String backupId) {
        executor.execute(() -> locks.run(serviceId, () -> withBoth(serviceId, backupId, (service, backup) -> {
            if (makeOne(service, backup)) {
                prune(service);
            } else if (backup.getKind() == BackupKind.DAILY) {
                tell(service, "Daily backup failed", service.getName() + ": " + reload(backup).getMessage());
            }
        })));
    }

    /** Saves the current data as {@code safetyId} first; without that copy nothing is replaced. */
    void restore(String serviceId, String backupId, String safetyId) {
        executor.execute(() -> locks.run(serviceId, () -> withBoth(serviceId, backupId, (service, backup) -> {
            BackupEntity safety = backups.findById(safetyId).orElseThrow();
            if (!makeOne(service, safety)) {
                change(backupId, b -> {
                    b.setStatus(BackupStatus.READY);
                    b.setMessage("Not restored: the current data could not be saved first, so nothing was changed.");
                });
                tell(service, "Restore not started", service.getName()
                        + ": the current data could not be saved first, so nothing was changed.");
                return;
            }
            String problem = putBack(service, backup);
            change(backupId, b -> {
                b.setStatus(BackupStatus.READY);
                b.setMessage(problem);
                if (problem == null) b.setRestoredAt(Instant.now());
            });
            tell(service, problem == null ? "Backup restored" : "Restore failed", service.getName()
                    + (problem == null ? ": the data is back as it was on " + backup.getCreatedAt() + "." : ": " + problem));
            prune(service);
        })));
    }

    /** @return what the owner should know, or null when it worked */
    private String putBack(ServiceEntity service, BackupEntity backup) {
        boolean offline = BackupRecipe.of(service).offline();
        boolean restart = offline && service.getStatus() == ServiceStatus.RUNNING;
        String problem = null;
        try {
            if (restart) {
                // Not RUNNING meanwhile: what should run but does not is started again by TenantIsolationGuard.
                show(service, ServiceStatus.DEPLOYING);
                runtime.stop(service);
            }
            host.restore(service, backup);
        } catch (RuntimeException e) {
            log.warn("Restoring {} of {} failed: {}", backup.getId(), service.getId(), e.toString());
            problem = "The restore did not finish. The data from just before it is saved as the newest backup; restore that one to go back.";
        }
        if (restart) {
            try {
                runtime.start(service);
                show(service, ServiceStatus.RUNNING);
            } catch (RuntimeException e) {
                log.warn("{} did not start after a restore: {}", service.getId(), e.getMessage());
                show(service, ServiceStatus.FAILED); // the guard keeps trying to start it
            }
        }
        return problem;
    }

    private void show(ServiceEntity service, ServiceStatus status) {
        transactions.executeWithoutResult(tx -> services.findByIdWithProject(service.getId()).ifPresent(s -> {
            s.setStatus(status);
            services.save(s);
            events.publishServiceStatusUpdate(s);
        }));
    }

    private boolean makeOne(ServiceEntity service, BackupEntity backup) {
        try {
            long size = host.save(service, backup);
            change(backup.getId(), b -> {
                b.setStatus(BackupStatus.READY);
                b.setSizeBytes(size);
                b.setFinishedAt(Instant.now());
            });
            log.info("Backup {} of {} made: {} bytes", backup.getId(), service.getId(), size);
            return true;
        } catch (RuntimeException e) {
            String message = e instanceof BackupHost.BackupException ? e.getMessage()
                    : "CloudBase could not reach the server that keeps your data. Try again in a few minutes.";
            log.warn("Backup {} of {} failed: {}", backup.getId(), service.getId(), e.toString());
            change(backup.getId(), b -> {
                b.setStatus(BackupStatus.FAILED);
                b.setMessage(message);
                b.setFinishedAt(Instant.now());
            });
            return false;
        }
    }

    /** Keeps the newest daily ones and the newest others; what goes is first deleted on the host, then in the list. */
    private void prune(ServiceEntity service) {
        List<BackupEntity> all = backups.findByServiceIdOrderByCreatedAtDesc(service.getId());
        // Failed ones are counted apart: a bad week must not push out the last good backup.
        List<BackupEntity> surplus = new ArrayList<>();
        surplus.addAll(beyond(KEEP_DAILY, all, b -> b.getStatus() == BackupStatus.READY && b.getKind() == BackupKind.DAILY));
        surplus.addAll(beyond(KEEP_OTHERS, all, b -> b.getStatus() == BackupStatus.READY && b.getKind() != BackupKind.DAILY));
        surplus.addAll(beyond(KEEP_FAILED, all, b -> b.getStatus() == BackupStatus.FAILED));
        surplus.addAll(overSize(all.stream().filter(b -> b.getStatus() == BackupStatus.READY && !surplus.contains(b)).toList()));
        if (surplus.isEmpty()) return;
        try {
            host.delete(service, surplus);
            backups.deleteAll(surplus);
        } catch (RuntimeException e) {
            log.warn("Old backups of {} stay until the next one: {}", service.getId(), e.getMessage());
        }
    }

    private static List<BackupEntity> beyond(int keep, List<BackupEntity> newestFirst, Predicate<BackupEntity> which) {
        return newestFirst.stream().filter(which).skip(keep).toList();
    }

    /** The oldest ones that do not fit in {@link #MAX_TOTAL_BYTES}; one customer must not fill the disk of all. */
    private static List<BackupEntity> overSize(List<BackupEntity> newestFirst) {
        List<BackupEntity> over = new ArrayList<>();
        long total = 0;
        for (int i = 0; i < newestFirst.size(); i++) {
            BackupEntity backup = newestFirst.get(i);
            total += backup.getSizeBytes() == null ? 0 : backup.getSizeBytes();
            if (i >= KEEP_ALWAYS && total > MAX_TOTAL_BYTES) over.add(backup);
        }
        return over;
    }

    private interface Work {
        void on(ServiceEntity service, BackupEntity backup);
    }

    /** Reads both again: the service may have been deleted while this waited. */
    private void withBoth(String serviceId, String backupId, Work work) {
        ServiceEntity service = services.findByIdWithProject(serviceId).orElse(null);
        BackupEntity backup = backups.findById(backupId).orElse(null);
        if (service != null && backup != null && BackupStatus.BUSY.contains(backup.getStatus())) {
            work.on(service, backup);
        }
    }

    private BackupEntity reload(BackupEntity backup) {
        return backups.findById(backup.getId()).orElse(backup);
    }

    private void change(String backupId, Consumer<BackupEntity> change) {
        transactions.executeWithoutResult(tx -> backups.findById(backupId).ifPresent(change));
    }

    private void tell(ServiceEntity service, String title, String text) {
        try {
            notifications.notifyUser(service.getProject().getOwnerId(), title, text,
                    "/projects/" + service.getProject().getId() + "/services/" + service.getId() + "?tab=backups");
        } catch (RuntimeException e) {
            log.warn("Backup notification skipped for {}: {}", service.getId(), e.getMessage());
        }
    }

    /** Work a restart of the API cut off cannot be continued: it ends here, and a service stopped for it runs again. */
    @EventListener(ApplicationReadyEvent.class)
    void endInterrupted() {
        for (BackupEntity backup : backups.findByStatusIn(BackupStatus.BUSY)) {
            boolean restoring = backup.getStatus() == BackupStatus.RESTORING;
            change(backup.getId(), b -> {
                b.setStatus(restoring ? BackupStatus.READY : BackupStatus.FAILED);
                b.setMessage(INTERRUPTED);
                if (!restoring) b.setFinishedAt(Instant.now());
            });
            if (restoring && deployments.inFlight(backup.getServiceId()).isEmpty()) {
                services.updateStatusIfUnchanged(backup.getServiceId(), ServiceStatus.DEPLOYING, ServiceStatus.RUNNING);
            }
        }
    }
}
