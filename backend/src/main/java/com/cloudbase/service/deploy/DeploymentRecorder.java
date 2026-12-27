package com.cloudbase.service.deploy;

import com.cloudbase.entity.DeploymentEntity;
import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.model.DeploymentStatus;
import com.cloudbase.model.ServiceStatus;
import com.cloudbase.repository.DeploymentRepository;
import com.cloudbase.repository.ServiceRepository;
import com.cloudbase.service.CustomerMessages;
import com.cloudbase.service.DeploymentEventPublisher;
import com.cloudbase.service.support.TimedLine;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * The state machine of a deployment row: QUEUED → BUILDING → DEPLOYING → SUCCESS, FAILED or CANCELLED. Every change
 * takes the row lock and is ignored once the deployment has finished, so a late step can never revive it. Only
 * short database transactions; nothing here talks to Docker.
 */
@Service
@Transactional
public class DeploymentRecorder {

    private static final Logger log = LoggerFactory.getLogger(DeploymentRecorder.class);

    private final DeploymentRepository deployments;
    private final ServiceRepository services;
    private final DeploymentEventPublisher events;

    public DeploymentRecorder(DeploymentRepository deployments, ServiceRepository services,
                              DeploymentEventPublisher events) {
        this.deployments = deployments;
        this.services = services;
        this.events = events;
    }

    /** What a new deployment row says about where it came from. */
    public record Origin(String triggeredBy, String commitSha, String imageTag, String rollbackOf) {
    }

    /** A new row that becomes the service's current deployment. */
    public DeploymentEntity open(ServiceEntity service, Origin origin, DeploymentStatus status,
                                 ServiceStatus serviceStatus, String composeSnapshot) {
        DeploymentEntity deployment = deployments.save(DeploymentEntity.builder()
                .id("dep-" + UUID.randomUUID().toString().substring(0, 8))
                .serviceId(service.getId())
                .projectId(service.getProject().getId())
                .status(status)
                .stage(status == DeploymentStatus.QUEUED ? "queued" : "building")
                .triggeredBy(origin.triggeredBy())
                .commitSha(origin.commitSha())
                .imageTag(origin.imageTag())
                .rollbackOf(origin.rollbackOf())
                .composeSnapshot(composeSnapshot)
                .startedAt(Instant.now())
                .build());
        service.setLatestDeploymentId(deployment.getId());
        service.setStatus(serviceStatus);
        services.save(service);
        events.publishServiceStatusUpdate(service);
        events.publishDeploymentUpdate(deployment);
        return deployment;
    }

    /** Ends everything still in flight for a service, for example because a newer deploy replaces it. */
    public void cancelInFlight(String serviceId, String reason) {
        for (DeploymentEntity active : deployments.findByServiceIdAndStatusInAndFinishedAtIsNull(
                serviceId, DeploymentStatus.IN_FLIGHT)) {
            change(active.getId(), d -> finish(d, DeploymentStatus.CANCELLED, reason, reason));
        }
    }

    /** Cancels one deployment on request; its service goes back to STOPPED when this was the current attempt. */
    public DeploymentEntity cancel(String deploymentId, String reason) {
        change(deploymentId, d -> finish(d, DeploymentStatus.CANCELLED, reason, reason));
        DeploymentEntity deployment = deployments.findById(deploymentId).orElseThrow();
        services.findByIdWithProject(deployment.getServiceId())
                .filter(s -> deploymentId.equals(s.getLatestDeploymentId()))
                .filter(s -> s.getStatus() == ServiceStatus.DEPLOYING || s.getStatus() == ServiceStatus.BUILDING
                        || s.getStatus() == ServiceStatus.PENDING)
                .ifPresent(s -> setServiceStatus(s, ServiceStatus.STOPPED));
        return deployment;
    }

    /** Moves on to a stage and adds a line to the owner's deploy log. */
    public void stage(String deploymentId, DeploymentStatus status, String stage, String message) {
        change(deploymentId, d -> {
            d.setStatus(status);
            d.setStage(stage);
            String line = logLine(stage, message);
            d.setLogs(append(d.getLogs(), line));
            events.publishLog(d.getServiceId(), d.getId(), line);
        });
    }

    /** The service follows its current deployment from BUILDING to DEPLOYING. */
    public void serviceDeploying(String serviceId, String deploymentId) {
        services.findByIdWithProject(serviceId)
                .filter(s -> deploymentId.equals(s.getLatestDeploymentId()) && s.getStatus() == ServiceStatus.BUILDING)
                .ifPresent(s -> setServiceStatus(s, ServiceStatus.DEPLOYING));
    }

    /** The stack exists now: remembered at once, so a crash after this still knows what to clean up or update. */
    public void stackAccepted(String serviceId, String deploymentId, Integer stackId) {
        if (stackId == null) return;
        services.findById(serviceId).ifPresent(s -> {
            s.setPortainerStackId(stackId);
            services.save(s);
        });
        change(deploymentId, d -> d.setPortainerStackId(stackId));
    }

    /**
     * @param startedWith the variables the container was started with; an edit made meanwhile still needs a deploy
     * @return whether this call finished the deployment
     */
    public boolean succeeded(String serviceId, String deploymentId, Map<String, Object> startedWith) {
        boolean finished = change(deploymentId, d -> {
            d.setStatus(DeploymentStatus.SUCCESS);
            d.setStage("success");
            d.setFinishedAt(Instant.now());
            d.setLogs(append(d.getLogs(), logLine("success", "Service running and its public address answers")));
        });
        if (finished) {
            services.findByIdWithProject(serviceId).ifPresent(s -> {
                if (Objects.equals(startedWith, s.getEnvVars())) {
                    s.setEnvPendingDeploy(false);
                }
                setServiceStatus(s, ServiceStatus.RUNNING);
            });
            log.info("Deploy succeeded service={} deployment={}", serviceId, deploymentId);
        }
        return finished;
    }

    /**
     * The owner sees what happened and what to do; the raw error (internal hosts, API paths) is only logged.
     *
     * @return whether this call finished the deployment
     */
    public boolean failed(String serviceId, String deploymentId, String rawError) {
        return failed(serviceId, deploymentId, rawError, false);
    }

    /** @param previousRuns nothing was replaced: the version before this one still serves the app */
    public boolean failed(String serviceId, String deploymentId, String rawError, boolean previousRuns) {
        String message = CustomerMessages.deployFailure(rawError, previousRuns);
        boolean finished = change(deploymentId, d -> finish(d, DeploymentStatus.FAILED, message, message));
        if (finished) {
            services.findByIdWithProject(serviceId)
                    .filter(s -> deploymentId.equals(s.getLatestDeploymentId()))
                    .ifPresent(s -> setServiceStatus(s, previousRuns ? ServiceStatus.RUNNING : ServiceStatus.FAILED));
            log.error("Deploy failed service={} deployment={}: {}", serviceId, deploymentId, rawError);
        }
        return finished;
    }

    @Transactional(readOnly = true)
    public boolean isInFlight(String deploymentId) {
        return deployments.findById(deploymentId).map(d -> d.getStatus().isInFlight()).orElse(false);
    }

    /** Deployments of a service that reached the deploy path (GitHub build progress rows have no compose file). */
    static boolean isRealAttempt(DeploymentEntity deployment) {
        return deployment.getComposeSnapshot() != null;
    }

    @Transactional(readOnly = true)
    public List<DeploymentEntity> inFlight(String serviceId) {
        return deployments.findByServiceIdAndStatusInAndFinishedAtIsNull(serviceId, DeploymentStatus.IN_FLIGHT);
    }

    /** Applies a change under the row lock unless the deployment is gone or finished. */
    private boolean change(String deploymentId, Consumer<DeploymentEntity> change) {
        DeploymentEntity deployment = deployments.findByIdForUpdate(deploymentId).orElse(null);
        if (deployment == null || !deployment.getStatus().isInFlight()) {
            return false;
        }
        change.accept(deployment);
        deployments.save(deployment);
        events.publishDeploymentUpdate(deployment);
        return true;
    }

    /** The stage stays as it is: with the status it says how far the deployment came. */
    private static void finish(DeploymentEntity deployment, DeploymentStatus status, String error, String line) {
        deployment.setStatus(status);
        deployment.setFinishedAt(Instant.now());
        if (deployment.getErrorMessage() == null || deployment.getErrorMessage().isBlank()) {
            deployment.setErrorMessage(error);
        }
        deployment.setLogs(append(deployment.getLogs(),
                status == DeploymentStatus.FAILED ? logLine("failed", line) : line));
    }

    private void setServiceStatus(ServiceEntity service, ServiceStatus status) {
        service.setStatus(status);
        services.save(service);
        events.publishServiceStatusUpdate(service);
    }

    private static String logLine(String stage, String message) {
        String title = switch (stage) {
            case "queued" -> "Queued";
            case "building" -> "Building";
            case "deploying" -> "Deploying";
            case "verify" -> "Verify";
            case "success" -> "Success";
            case "failed" -> "Failed";
            default -> stage;
        };
        return new TimedLine(Instant.now().truncatedTo(ChronoUnit.SECONDS), "[" + title + "] " + message).toString();
    }

    private static String append(String log, String line) {
        return log == null || log.isBlank() ? line : log + "\n" + line;
    }
}
