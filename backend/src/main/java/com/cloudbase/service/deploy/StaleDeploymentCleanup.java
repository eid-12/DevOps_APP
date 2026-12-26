package com.cloudbase.service.deploy;

import com.cloudbase.entity.DeploymentEntity;
import com.cloudbase.model.DeploymentStatus;
import com.cloudbase.repository.DeploymentRepository;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;

/**
 * Ends deployments that never finished (a killed process, a GitHub build whose result never arrived); otherwise
 * the service would look busy forever.
 */
@Component
class StaleDeploymentCleanup {

    private static final Duration STALE_AFTER = Duration.ofMinutes(20);

    private final DeploymentRepository deployments;
    private final DeploymentRecorder recorder;

    StaleDeploymentCleanup(DeploymentRepository deployments, DeploymentRecorder recorder) {
        this.deployments = deployments;
        this.recorder = recorder;
    }

    @Scheduled(fixedDelayString = "${cloudbase.deploy.stale-cleanup-ms:120000}", initialDelayString = "30000")
    void failStaleDeployments() {
        for (DeploymentEntity d : deployments.findStaleInFlight(DeploymentStatus.IN_FLIGHT, Instant.now().minus(STALE_AFTER))) {
            recorder.failed(d.getServiceId(), d.getId(), "The deploy did not finish within "
                    + STALE_AFTER.toMinutes() + " minutes and was ended. Try Redeploy.");
        }
    }
}
