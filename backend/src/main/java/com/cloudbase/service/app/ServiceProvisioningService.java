package com.cloudbase.service.app;

import com.cloudbase.dto.ProjectDtos.CreateServiceRequest;
import com.cloudbase.entity.ProjectEntity;
import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.entity.UserEntity;
import com.cloudbase.model.ResourceQuota;
import com.cloudbase.model.ServiceSourceType;
import com.cloudbase.model.ServiceStatus;
import com.cloudbase.portainer.ComposeGenerator;
import com.cloudbase.repository.ServiceRepository;
import com.cloudbase.service.ci.CiBootstrapService;
import com.cloudbase.service.ComposeInputValidator;
import com.cloudbase.service.PlanQuotaService;
import com.cloudbase.service.VolumeMountValidator;
import com.cloudbase.service.deploy.DeploymentLauncher;
import com.cloudbase.service.deploy.DeploymentRecorder;
import com.cloudbase.service.domain.PlatformDomainService;
import com.cloudbase.service.support.AccessGuard;
import com.cloudbase.service.support.EnvVars;
import com.cloudbase.service.support.IdempotencyService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Creates services. Creation is a sequence of committed steps, not one transaction: the row (with its progress and
 * the idempotency key) commits before any external effect, and each step commits after its effect. A crash therefore
 * leaves a tracked row that {@link #resumeInterruptedSetups} finishes. Repeating a step is safe because GitHub files,
 * webhooks and the stack (named after the service id) are reused. Nothing is ever deleted as compensation.
 */
@Service
public class ServiceProvisioningService {

    private static final Logger log = LoggerFactory.getLogger(ServiceProvisioningService.class);
    private static final String RESOURCE = "service";
    private static final String PENDING_CI = "PENDING_CI";
    private static final String PENDING_DEPLOY = "PENDING_DEPLOY";
    private static final String FAILED = "FAILED";
    private static final String DONE = "DONE";
    private static final Duration RESUME_AFTER = Duration.ofSeconds(60);

    private final AccessGuard access;
    private final IdempotencyService idempotency;
    private final PlanQuotaService quotas;
    private final ServiceRepository services;
    private final CiBootstrapService ciBootstrap;
    private final PlatformDomainService domains;
    private final ComposeGenerator compose;
    private final DeploymentLauncher launcher;
    private final ServiceNames names;
    private final TransactionTemplate transactions;

    public ServiceProvisioningService(AccessGuard access, IdempotencyService idempotency, PlanQuotaService quotas,
                                      ServiceRepository services, CiBootstrapService ciBootstrap,
                                      PlatformDomainService domains, ComposeGenerator compose,
                                      DeploymentLauncher launcher, ServiceNames names,
                                      TransactionTemplate transactions) {
        this.access = access;
        this.idempotency = idempotency;
        this.quotas = quotas;
        this.services = services;
        this.ciBootstrap = ciBootstrap;
        this.domains = domains;
        this.compose = compose;
        this.launcher = launcher;
        this.names = names;
        this.transactions = transactions;
    }

    /** Repeating a request with the same key continues its creation, also one that failed at the GitHub step. */
    public ServiceEntity create(String projectId, UserEntity user, CreateServiceRequest request, String idempotencyKey) {
        AccessGuard.requireCanManage(user);
        String serviceId = transactions.execute(tx -> record(projectId, user, request, idempotencyKey, null));
        finishSetup(serviceId, user.getEmail(), true);
        return access.service(serviceId, user);
    }

    /** A service that tries another branch of {@code original}. Its first deploy comes with the build GitHub starts. */
    ServiceEntity createPreview(ServiceEntity original, UserEntity user, CreateServiceRequest request, String idempotencyKey) {
        String serviceId = transactions.execute(tx ->
                record(original.getProject().getId(), user, request, idempotencyKey, original.getId()));
        finishSetup(serviceId, user.getEmail(), true);
        return access.service(serviceId, user);
    }

    @Scheduled(fixedDelayString = "${cloudbase.setup.resume-ms:60000}",
            initialDelayString = "${cloudbase.setup.resume-initial-ms:30000}")
    public void resumeInterruptedSetups() {
        for (ServiceEntity service : services.findBySetupStateInAndCreatedAtBefore(
                List.of(PENDING_CI, PENDING_DEPLOY), Instant.now().minus(RESUME_AFTER))) {
            try {
                finishSetup(service.getId(), "setup-recovery", false);
            } catch (RuntimeException e) {
                log.warn("Setup recovery failed for {}: {}", service.getId(), e.toString());
            }
        }
    }

    private String record(String projectId, UserEntity user, CreateServiceRequest request, String idempotencyKey,
                          String previewOf) {
        ProjectEntity project = access.project(projectId, user);
        access.lockOwner(project.getOwnerId());
        String input = projectId + "/" + request;
        Optional<ServiceEntity> replay = idempotency.findReplay(
                project.getOwnerId(), idempotencyKey, RESOURCE, input, services::findById);
        if (replay.isPresent()) {
            return replay.get().getId();
        }
        if (previewOf != null) {
            requireRoomForPreview(previewOf, request.name());
        }
        String name = names.require(projectId, null, request.name());
        ServiceSourceType type = request.sourceType();
        ResourceQuota limits = request.quota() == null ? ResourceQuota.defaultQuota() : request.quota();
        ComposeInputValidator.requireResourceLimits(limits.memoryMb(), limits.cpuMilli(), limits.storageGb());
        quotas.requireWithinLimits(user);
        quotas.requireRoomFor(user, limits.memoryMb(),
                request.volume() == null ? 0 : Math.max(0, request.volume().sizeGb()), limits.cpuMilli());

        ServiceEntity service = ServiceEntity.builder()
                .id("svc-" + UUID.randomUUID().toString().substring(0, 8))
                .project(project)
                .name(name)
                .previewOf(previewOf)
                .sourceType(type)
                .sourceDetails(SourceDetails.forCreate(type, name, request.sourceDetails()))
                .status(ServiceStatus.PENDING)
                .quotaMemoryMb(limits.memoryMb())
                .quotaCpuMilli(limits.cpuMilli())
                .quotaStorageGb(limits.storageGb())
                .createdAt(Instant.now())
                .setupState(firstStep(type))
                .build();
        if (type == ServiceSourceType.GITHUB) {
            // Before anything is stored: no service may bind a repository its owner cannot push to.
            ciBootstrap.assertCanPush(access.ownerOf(project), SourceDetails.repositoryOf(service));
        }
        service.setContainerName("cb-" + service.getId());
        service.setContainerPort(compose.resolveContainerPort(service));
        if (type != ServiceSourceType.DATABASE) {
            service.setSubdomain(domains.allocate(service.getId()));
        }
        if (request.volume() != null) {
            service.setVolumeMountPath(VolumeMountValidator.normalizeAndValidate(request.volume().mountPath()));
            service.setVolumeSizeGb(request.volume().sizeGb());
        }
        if (request.envVars() != null && !request.envVars().isEmpty()) {
            service.setEnvVars(EnvVars.fromRequest(request.envVars()));
        }
        services.save(service);
        idempotency.remember(project.getOwnerId(), idempotencyKey, RESOURCE, input, service.getId());
        return service.getId();
    }

    /** Runs with the owner lock held, so two requests at once cannot both take the last place. */
    private void requireRoomForPreview(String serviceId, String name) {
        if (services.existsByPreviewOfAndName(serviceId, name)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "There is already a preview of this branch.");
        }
        if (services.countByPreviewOf(serviceId) >= PreviewService.MAX_PER_SERVICE) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A service can have " + PreviewService.MAX_PER_SERVICE
                    + " previews at a time. Delete one first.");
        }
    }

    /** Runs the remaining steps. Each holds the owner lock, so concurrent retries and recovery take turns. */
    private void finishSetup(String serviceId, String actor, boolean retryFailed) {
        try {
            transactions.executeWithoutResult(tx -> prepareRepository(serviceId, retryFailed));
        } catch (RuntimeException e) {
            transactions.executeWithoutResult(tx -> {
                ServiceEntity service = access.lockedService(serviceId);
                if (PENDING_CI.equals(service.getSetupState())) {
                    service.setSetupState(FAILED);
                    service.setStatus(ServiceStatus.FAILED);
                }
            });
            throw e;
        }
        try {
            transactions.executeWithoutResult(tx -> startFirstDeploy(serviceId, actor));
        } catch (RuntimeException e) {
            log.warn("First deploy of {} could not start: {}", serviceId, e.toString());
            transactions.executeWithoutResult(tx -> {
                ServiceEntity service = access.lockedService(serviceId);
                if (PENDING_DEPLOY.equals(service.getSetupState())) {
                    service.setSetupState(DONE); // the owner sees it failed and can deploy again
                    service.setStatus(ServiceStatus.FAILED);
                }
            });
        }
    }

    private void prepareRepository(String serviceId, boolean retryFailed) {
        ServiceEntity service = access.lockedService(serviceId);
        if (retryFailed && FAILED.equals(service.getSetupState())) {
            service.setSetupState(firstStep(service.getSourceType()));
            service.setStatus(ServiceStatus.PENDING);
        }
        if (PENDING_CI.equals(service.getSetupState())) {
            Map<String, Object> details = ciBootstrap.bootstrapGitHubService(access.ownerOf(service.getProject()), service);
            service.setSourceDetails(details);
            if (details.get("containerPort") instanceof Number port) {
                service.setContainerPort(port.intValue());
            }
            service.setSetupState(PENDING_DEPLOY);
        }
    }

    private void startFirstDeploy(String serviceId, String actor) {
        ServiceEntity service = access.lockedService(serviceId);
        if (PENDING_DEPLOY.equals(service.getSetupState())) {
            service.setSetupState(DONE);
            if (service.getPreviewOf() != null) {
                // There is no image of this branch yet; the build that was just started brings the first deploy.
                if (!CiBootstrapService.isReady(service)) {
                    service.setStatus(ServiceStatus.FAILED);
                }
                return;
            }
            launcher.launch(service, new DeploymentRecorder.Origin(actor, null, null, null));
        }
    }

    private static String firstStep(ServiceSourceType type) {
        return type == ServiceSourceType.GITHUB ? PENDING_CI : PENDING_DEPLOY;
    }
}
