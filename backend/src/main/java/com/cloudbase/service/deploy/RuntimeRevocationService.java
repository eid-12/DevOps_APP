package com.cloudbase.service.deploy;

import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.repository.ServiceRepository;
import com.cloudbase.service.support.AfterCommit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import reactor.core.scheduler.Schedulers;

import java.util.List;

/**
 * Takes the services of an account off the host once an admin suspends it or disables its deploys. Data and settings
 * stay, so the owner can deploy again after being re-enabled. Runs in the background: the admin's decision holds
 * whether or not the host answers, and what could not be removed is tried again until it is gone.
 */
@Service
public class RuntimeRevocationService {

    private static final Logger log = LoggerFactory.getLogger(RuntimeRevocationService.class);

    private final ServiceRepository services;
    private final DeploymentRecorder recorder;
    private final InfrastructureTeardown teardown;
    private final ServiceLocks locks;
    private final TransactionTemplate transactions;

    public RuntimeRevocationService(ServiceRepository services, DeploymentRecorder recorder,
                                    InfrastructureTeardown teardown, ServiceLocks locks,
                                    TransactionTemplate transactions) {
        this.services = services;
        this.recorder = recorder;
        this.teardown = teardown;
        this.locks = locks;
        this.transactions = transactions;
    }

    public void revokeAfterCommit(String ownerId, String reason) {
        AfterCommit.run(() -> Schedulers.boundedElastic().schedule(() -> {
            log.info("Removing the running services of account {}: {}", ownerId, reason);
            revoke(services.findByOwnerIdWithProject(ownerId), "Cancelled — " + reason);
        }));
    }

    /** Whatever an earlier attempt left running, for example because the host was unreachable. */
    @Scheduled(fixedDelayString = "${cloudbase.revocation.retry-ms:300000}", initialDelayString = "120000")
    void retryUnfinished() {
        revoke(services.findDeployedOfBlockedOwners(), "Cancelled — deployment access disabled");
    }

    private void revoke(List<ServiceEntity> affected, String reason) {
        for (ServiceEntity service : affected) {
            try {
                // First, so that a deploy in progress gives up before the lock is waited for.
                recorder.cancelInFlight(service.getId(), reason);
                locks.runExclusively(List.of(service.getId()), () -> revokeOne(service.getId()));
            } catch (RuntimeException e) {
                log.warn("Could not take service {} off the host yet: {}", service.getId(), e.getMessage());
            }
        }
    }

    private void revokeOne(String serviceId) {
        // Read again: a deploy that just ended may have recorded its stack only now.
        ServiceEntity service = services.findByIdWithProject(serviceId).orElse(null);
        if (service == null) return;
        if (teardown.removeRuntimeKeepData(service)) {
            transactions.executeWithoutResult(tx -> services.markStoppedClearRuntime(serviceId));
        } else {
            log.warn("Service {} is still on the host; trying again later", serviceId);
        }
    }
}
