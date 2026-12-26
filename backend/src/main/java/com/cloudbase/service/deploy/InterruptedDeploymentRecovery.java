package com.cloudbase.service.deploy;

import com.cloudbase.entity.DeploymentEntity;
import com.cloudbase.model.DeploymentStatus;
import com.cloudbase.repository.DeploymentRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;

/**
 * Continues deployments that a restart of the API interrupted. Every step can be repeated, so they simply run
 * again. Older ones are ended by {@link StaleDeploymentCleanup}.
 */
@Component
class InterruptedDeploymentRecovery {

    private static final Logger log = LoggerFactory.getLogger(InterruptedDeploymentRecovery.class);
    private static final Duration RESUME_WITHIN = Duration.ofMinutes(15);

    private final DeploymentRepository deployments;
    private final DeploymentPipeline pipeline;

    InterruptedDeploymentRecovery(DeploymentRepository deployments, DeploymentPipeline pipeline) {
        this.deployments = deployments;
        this.pipeline = pipeline;
    }

    @EventListener(ApplicationReadyEvent.class)
    void resume() {
        Instant now = Instant.now();
        for (DeploymentEntity d : deployments.findStaleInFlight(DeploymentStatus.IN_FLIGHT, now)) {
            if (DeploymentRecorder.isRealAttempt(d) && d.getStartedAt().isAfter(now.minus(RESUME_WITHIN))) {
                log.info("Resuming deployment {} of {} after a restart", d.getId(), d.getServiceId());
                pipeline.enqueue(d.getServiceId(), d.getId());
            }
        }
    }
}
