package com.cloudbase.service.deploy;

import com.cloudbase.dto.ProjectDtos.DeployServiceRequest;
import com.cloudbase.entity.DeploymentEntity;
import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.entity.UserEntity;
import com.cloudbase.model.DeploymentStatus;
import com.cloudbase.model.ServiceSourceType;
import com.cloudbase.repository.DeploymentRepository;
import com.cloudbase.repository.ServiceRepository;
import com.cloudbase.service.ComposeInputValidator;
import com.cloudbase.service.support.AccessGuard;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;
import java.util.function.Supplier;

/** What users (and GitHub, on their behalf) can do with deployments. */
@Service
@Transactional
public class DeploymentService {

    private static final int MAX_PAGE = 100;
    private static final List<DeploymentStatus> DELIVERED_OR_RUNNING = List.of(DeploymentStatus.QUEUED,
            DeploymentStatus.BUILDING, DeploymentStatus.DEPLOYING, DeploymentStatus.SUCCESS);

    private final AccessGuard access;
    private final DeploymentRepository deployments;
    private final ServiceRepository services;
    private final DeploymentRecorder recorder;
    private final DeploymentLauncher launcher;

    public DeploymentService(AccessGuard access, DeploymentRepository deployments,
                             ServiceRepository services, DeploymentRecorder recorder, DeploymentLauncher launcher) {
        this.access = access;
        this.deployments = deployments;
        this.services = services;
        this.recorder = recorder;
        this.launcher = launcher;
    }

    @Transactional(readOnly = true)
    public List<DeploymentEntity> list(String serviceId, UserEntity user, int page, int size) {
        access.service(serviceId, user);
        return deployments.findByServiceIdOrderByStartedAtDesc(serviceId,
                PageRequest.of(Math.max(0, page), Math.min(MAX_PAGE, Math.max(1, size))));
    }

    /**
     * A double click or retry with the same input joins the running attempt, however old it is
     * ({@link StaleDeploymentCleanup} ends stuck ones). A different commit or tag supersedes it.
     */
    public DeploymentEntity deploy(String serviceId, UserEntity user, DeployServiceRequest request) {
        AccessGuard.requireCanManage(user);
        access.service(serviceId, user);
        String commit = request == null ? null : request.commitSha();
        String tag = request == null ? null : request.imageTag();
        if (tag != null && !tag.isBlank()) {
            ComposeInputValidator.requireImageTag(tag.trim());
        }
        ServiceEntity service = access.lockedService(serviceId);
        if (service.getPreviewOf() != null && (tag == null || tag.isBlank()) && service.getSourceDetails().get("imageTag") == null) {
            // Without a tag the newest image of the live branch would run here.
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "GitHub has not built this branch yet. The preview starts by itself when the build is done.");
        }
        return join(serviceId, d -> Objects.equals(d.getImageTag(), tag) && Objects.equals(d.getCommitSha(), commit)
                && d.getRollbackOf() == null,
                () -> launcher.launch(service, new DeploymentRecorder.Origin(user.getEmail(), commit, tag, null)));
    }

    /**
     * Runs an earlier version again. For a Docker service that is the image it ran then, which becomes the service's
     * image: its settings show what runs, and the next deploy stays on it. Variables and other settings are kept.
     */
    public DeploymentEntity rollback(String serviceId, String deploymentId, UserEntity user) {
        AccessGuard.requireCanManage(user);
        access.service(serviceId, user);
        DeploymentEntity source = deploymentOf(serviceId, deploymentId);
        if (source.getStatus() != DeploymentStatus.SUCCESS) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Only successful deployments can be rolled back");
        }
        ServiceEntity service = access.lockedService(serviceId);
        if (deploymentId.equals(service.getLatestDeploymentId())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "This deployment is already live");
        }
        return join(serviceId, d -> deploymentId.equals(d.getRollbackOf()), () -> {
            if (service.getSourceType() == ServiceSourceType.DOCKER && source.getImage() != null) {
                useImage(service, source.getImage());
            }
            return launcher.launch(service, new DeploymentRecorder.Origin(
                    user.getEmail(), source.getCommitSha(), source.getImageTag(), source.getId()));
        });
    }

    private void useImage(ServiceEntity service, String image) {
        Map<String, Object> details = new HashMap<>(service.getSourceDetails());
        int colon = image.lastIndexOf(':');
        if (image.contains("@") || colon <= image.lastIndexOf('/')) {
            details.put("imageName", image);
        } else {
            details.put("imageName", image.substring(0, colon));
            details.put("imageTag", image.substring(colon + 1));
        }
        service.setSourceDetails(details);
        services.save(service);
    }

    public DeploymentEntity cancel(String serviceId, String deploymentId, UserEntity user) {
        AccessGuard.requireCanManage(user);
        access.service(serviceId, user);
        if (!deploymentOf(serviceId, deploymentId).getStatus().isInFlight()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Deployment is already finished");
        }
        return recorder.cancel(deploymentId, "Cancelled by user");
    }

    /**
     * Deploys the image GitHub just built for a commit. The owner's lockouts and limits apply as if they had
     * clicked Deploy. GitHub redelivers webhooks: one commit deploys once, unless the earlier attempt failed.
     */
    public DeploymentEntity deployBuiltCommit(String serviceId, String commitSha, String imageTag) {
        ServiceEntity service = access.lockedService(serviceId);
        UserEntity owner = access.ownerOf(service.getProject());
        AccessGuard.requireCanManage(owner);

        Map<String, Object> details = new HashMap<>(service.getSourceDetails());
        details.put("imageTag", ComposeInputValidator.requireImageTag(imageTag));
        service.setSourceDetails(details);
        services.save(service);

        return deployments.findByServiceIdAndCommitShaAndStatusIn(serviceId, commitSha, DELIVERED_OR_RUNNING).stream()
                .filter(DeploymentRecorder::isRealAttempt)
                .findFirst()
                .orElseGet(() -> launcher.launch(service,
                        new DeploymentRecorder.Origin("github-workflow", commitSha, imageTag, null)));
    }

    /** Deploys the version {@code preview} runs now to another service built from the same repository. */
    public DeploymentEntity publish(ServiceEntity preview, String targetId, UserEntity user) {
        DeploymentEntity tried = preview.getLatestDeploymentId() == null ? null
                : deployments.findById(preview.getLatestDeploymentId()).orElse(null);
        if (tried == null || tried.getStatus() != DeploymentStatus.SUCCESS || tried.getImageTag() == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "The preview has no finished deploy yet. Wait until it runs, look at it, then publish.");
        }
        ServiceEntity target = access.lockedService(targetId);
        Map<String, Object> details = new HashMap<>(target.getSourceDetails());
        details.put("imageTag", ComposeInputValidator.requireImageTag(tried.getImageTag()));
        target.setSourceDetails(details);
        services.save(target);
        return join(targetId, d -> Objects.equals(d.getImageTag(), tried.getImageTag()) && d.getRollbackOf() == null,
                () -> launcher.launch(target, new DeploymentRecorder.Origin(
                        user.getEmail(), tried.getCommitSha(), tried.getImageTag(), null)));
    }

    private DeploymentEntity join(String serviceId, Predicate<DeploymentEntity> sameRequest,
                                  Supplier<DeploymentEntity> start) {
        return recorder.inFlight(serviceId).stream()
                .filter(DeploymentRecorder::isRealAttempt)
                .filter(sameRequest)
                .findFirst()
                .orElseGet(start);
    }

    private DeploymentEntity deploymentOf(String serviceId, String deploymentId) {
        DeploymentEntity deployment = deployments.findById(deploymentId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Deployment not found"));
        if (!serviceId.equals(deployment.getServiceId())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Deployment does not belong to this service");
        }
        return deployment;
    }
}
