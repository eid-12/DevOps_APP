package com.cloudbase.service.app;

import com.cloudbase.dto.ProjectDtos.UpdateEnvVarsRequest;
import com.cloudbase.dto.ProjectDtos.UpdateServiceRequest;
import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.entity.UserEntity;
import com.cloudbase.model.ResourceQuota;
import com.cloudbase.model.ServiceSourceType;
import com.cloudbase.model.ServiceStatus;
import com.cloudbase.model.VolumeMount;
import com.cloudbase.repository.DeploymentRepository;
import com.cloudbase.repository.ServiceRepository;
import com.cloudbase.service.ci.CiBootstrapService;
import com.cloudbase.service.ComposeInputValidator;
import com.cloudbase.service.ContainerRuntimeService;
import com.cloudbase.service.DockerJanitor;
import com.cloudbase.service.PlanQuotaService;
import com.cloudbase.service.VolumeMountValidator;
import com.cloudbase.service.deploy.DeploymentRecorder;
import com.cloudbase.service.deploy.InfrastructureTeardown;
import com.cloudbase.service.deploy.ServiceLocks;
import com.cloudbase.service.domain.VanitySubdomainService;
import com.cloudbase.service.support.AccessGuard;
import com.cloudbase.service.support.EnvVars;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Everything an owner does with an existing service except deploying it. Calls to Docker and GitHub happen between
 * short transactions, never inside one.
 */
@Service
public class ServiceManagementService {

    private static final Logger log = LoggerFactory.getLogger(ServiceManagementService.class);

    private final AccessGuard access;
    private final ServiceRepository services;
    private final DeploymentRepository deployments;
    private final PlanQuotaService quotas;
    private final CiBootstrapService ciBootstrap;
    private final ContainerRuntimeService runtime;
    private final DeploymentRecorder recorder;
    private final InfrastructureTeardown teardown;
    private final ServiceLocks locks;
    private final VanitySubdomainService vanity;
    private final DockerJanitor janitor;
    private final ServiceNames names;
    private final TransactionTemplate transactions;

    public ServiceManagementService(AccessGuard access, ServiceRepository services, DeploymentRepository deployments,
                                    PlanQuotaService quotas, CiBootstrapService ciBootstrap,
                                    ContainerRuntimeService runtime,
                                    DeploymentRecorder recorder, InfrastructureTeardown teardown, ServiceLocks locks,
                                    VanitySubdomainService vanity, DockerJanitor janitor, ServiceNames names,
                                    TransactionTemplate transactions) {
        this.access = access;
        this.services = services;
        this.deployments = deployments;
        this.quotas = quotas;
        this.ciBootstrap = ciBootstrap;
        this.runtime = runtime;
        this.recorder = recorder;
        this.teardown = teardown;
        this.locks = locks;
        this.vanity = vanity;
        this.janitor = janitor;
        this.names = names;
        this.transactions = transactions;
    }

    /** The service with the status Docker reports right now (the stored one when Docker does not answer). */
    public ServiceEntity get(String serviceId, UserEntity user) {
        ServiceEntity service = access.service(serviceId, user);
        ServiceStatus stored = service.getStatus();
        ServiceStatus live = runtime.resolveLiveStatus(service);
        if (live != stored && services.updateStatusIfUnchanged(serviceId, stored, live) > 0) {
            service.setStatus(live);
        }
        return service;
    }

    // ── Settings ──────────────────────────────────────────────

    /** What an edit needs from GitHub before it may be saved. */
    private record GitHubWork(ServiceEntity edited, UserEntity owner, boolean checkAccess, boolean setUpBuild) {
        boolean isNeeded() {
            return checkAccess || setUpBuild;
        }
    }

    public ServiceEntity update(String serviceId, UserEntity user, UpdateServiceRequest request) {
        AccessGuard.requireCanManage(user);
        access.service(serviceId, user);
        // Try the edit first. When it needs GitHub, it is undone, GitHub is asked without a transaction, and it is
        // applied again together with the result.
        GitHubWork work = transactions.execute(tx -> {
            GitHubWork needed = applyEdit(serviceId, user, request);
            if (needed.isNeeded()) tx.setRollbackOnly();
            return needed;
        });
        if (work.isNeeded()) {
            if (work.checkAccess()) {
                ciBootstrap.assertCanPush(work.owner(), SourceDetails.repositoryOf(work.edited()));
            }
            Map<String, Object> result = ciBootstrap.bootstrapGitHubService(work.owner(), work.edited());
            transactions.executeWithoutResult(tx -> {
                applyEdit(serviceId, user, request);
                storeSetupResult(serviceId, result);
            });
        }
        return access.service(serviceId, user);
    }

    private GitHubWork applyEdit(String serviceId, UserEntity user, UpdateServiceRequest request) {
        ServiceEntity service = access.lockedService(serviceId);
        if (service.getSourceType() == ServiceSourceType.DATABASE) {
            SourceDetails.pinDatabaseNames(service);
        }
        // An unchanged name is left alone: services made before this rule may share one, and must still be editable.
        if (request.name() != null && !request.name().isBlank() && !request.name().trim().equals(service.getName())) {
            service.setName(names.require(service.getProject().getId(), serviceId, request.name()));
        }
        Map<String, Object> before = SourceDetails.of(service);
        if (request.sourceDetails() != null) {
            service.setSourceDetails(SourceDetails.forUpdate(service, request.sourceDetails()));
            if (service.getSourceDetails().get("containerPort") instanceof Number port) {
                service.setContainerPort(port.intValue());
            }
        }
        if (request.runtime() != null && !request.runtime().isBlank()) {
            Map<String, Object> details = SourceDetails.of(service);
            details.put("runtime", request.runtime().trim());
            service.setSourceDetails(details);
        }
        applyLimits(service, user, request.quota());
        applyVolume(service, user, request.volume(), Boolean.TRUE.equals(request.removeVolume()));

        Map<String, Object> after = SourceDetails.of(service);
        boolean github = service.getSourceType() == ServiceSourceType.GITHUB;
        return new GitHubWork(service, access.ownerOf(service.getProject()),
                github && SourceDetails.repositoryChanged(before, after),
                github && SourceDetails.buildChanged(before, after));
    }

    private void applyLimits(ServiceEntity service, UserEntity user, ResourceQuota limits) {
        if (limits == null) return;
        ComposeInputValidator.requireResourceLimits(limits.memoryMb(), limits.cpuMilli(), limits.storageGb());
        quotas.requireRoomFor(user, limits.memoryMb() - service.getQuotaMemoryMb(), 0,
                limits.cpuMilli() - service.getQuotaCpuMilli());
        service.setQuotaMemoryMb(limits.memoryMb());
        service.setQuotaCpuMilli(limits.cpuMilli());
        service.setQuotaStorageGb(limits.storageGb());
    }

    private void applyVolume(ServiceEntity service, UserEntity user, VolumeMount volume, boolean remove) {
        if (remove) {
            service.setVolumeMountPath(null);
            service.setVolumeSizeGb(null);
        } else if (volume != null) {
            int current = service.getVolumeSizeGb() == null ? 0 : service.getVolumeSizeGb();
            quotas.requireRoomFor(user, 0, volume.sizeGb() - current, 0);
            service.setVolumeMountPath(VolumeMountValidator.normalizeAndValidate(volume.mountPath()));
            service.setVolumeSizeGb(volume.sizeGb());
        }
    }

    /** Repeats the build setup of a GitHub service: Dockerfile, workflow and webhook. */
    public ServiceEntity syncGitHubCi(String serviceId, UserEntity user) {
        AccessGuard.requireCanManage(user);
        ServiceEntity service = access.service(serviceId, user);
        if (service.getSourceType() != ServiceSourceType.GITHUB) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "CI sync is only for GitHub services");
        }
        Map<String, Object> result = ciBootstrap.bootstrapGitHubService(access.ownerOf(service.getProject()), service);
        transactions.executeWithoutResult(tx -> storeSetupResult(serviceId, result));
        return access.service(serviceId, user);
    }

    private void storeSetupResult(String serviceId, Map<String, Object> result) {
        ServiceEntity service = services.findByIdWithProject(serviceId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Service not found"));
        Map<String, Object> details = SourceDetails.withSetupResult(SourceDetails.of(service), result);
        service.setSourceDetails(details);
        if (details.get("containerPort") instanceof Number port) {
            service.setContainerPort(port.intValue());
        }
    }

    @Transactional
    public ServiceEntity updateEnv(String serviceId, UserEntity user, UpdateEnvVarsRequest request) {
        AccessGuard.requireCanManage(user);
        access.service(serviceId, user);
        ServiceEntity service = access.lockedService(serviceId);
        service.setEnvVars(EnvVars.keepSharedCopies(service.getEnvVars(), EnvVars.fromRequest(request.envVars())));
        service.setEnvPendingDeploy(true);
        return service;
    }

    // ── Lifecycle ─────────────────────────────────────────────

    /** Ends any deploy in progress and stops the container. Reports a failure instead of claiming it stopped. */
    public ServiceEntity stop(String serviceId, UserEntity user) {
        AccessGuard.requireCanManage(user);
        access.service(serviceId, user);
        ServiceStatus before = transactions.execute(tx -> {
            ServiceEntity service = access.lockedService(serviceId);
            ServiceStatus status = service.getStatus();
            recorder.cancelInFlight(serviceId, "Cancelled by stop");
            service.setStatus(ServiceStatus.STOPPED); // first, so a deploy that is just finishing stops what it started
            return status;
        });
        ServiceEntity service = access.service(serviceId, user);
        try {
            runtime.stop(service);
        } catch (RuntimeException e) {
            log.warn("Stopping {} failed: {}", serviceId, e.getMessage());
            services.updateStatusIfUnchanged(serviceId, ServiceStatus.STOPPED,
                    isBusy(before) ? ServiceStatus.FAILED : before);
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                    "The service could not be stopped, so it may still be running. Try again in a minute.");
        }
        return service;
    }

    public ServiceEntity restart(String serviceId, UserEntity user) {
        AccessGuard.requireCanManage(user);
        ServiceEntity service = access.service(serviceId, user);
        if (isBusy(service.getStatus())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A deploy is running. Wait for it to finish, then restart.");
        }
        if (service.isQuarantined()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "This service is paused for safety and restarts on its own once its network isolation is confirmed.");
        }
        try {
            if (service.getStatus() == ServiceStatus.STOPPED) {
                runtime.start(service);
            } else {
                runtime.restart(service);
            }
        } catch (ResponseStatusException e) {
            throw e;
        } catch (RuntimeException e) {
            log.warn("Restarting {} failed: {}", serviceId, e.getMessage());
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Restart failed. Try Deploy if the service is not running.");
        }
        services.updateStatusIfUnchanged(serviceId, service.getStatus(), ServiceStatus.RUNNING);
        return access.service(serviceId, user);
    }

    /** Containers and data go first; the row only when that worked, so nothing keeps running unseen. */
    public void delete(String serviceId, UserEntity user) {
        AccessGuard.requireCanManage(user);
        requireNotDeploying(access.service(serviceId, user));
        log.info("Deleting service {}, requested by {}", serviceId, user.getId());
        remove(serviceId, () -> access.service(serviceId, user));
    }

    /** For the clean-up job, which has already seen that nothing is being deployed. */
    void removeForgottenPreview(String serviceId) {
        remove(serviceId, () -> services.findByIdWithProject(serviceId).filter(s -> s.getPreviewOf() != null)
                .orElseThrow(() -> new IllegalStateException("no longer a preview")));
    }

    private void remove(String serviceId, Supplier<ServiceEntity> read) {
        locks.runExclusively(List.of(serviceId), () -> {
            recorder.cancelInFlight(serviceId, "Cancelled by delete");
            teardown.removeService(read.get());
            transactions.executeWithoutResult(tx -> {
                ServiceEntity service = access.lockedService(serviceId);
                vanity.clearIfServiceDeleted(serviceId, service.getProject().getOwnerId());
                deployments.deleteByServiceId(serviceId);
                services.delete(service);
            });
        });
        janitor.requestPass(); // clears what the teardown could not, such as an image that is only now unused
        log.info("Service {} deleted", serviceId);
    }

    public static void requireNotDeploying(ServiceEntity service) {
        if (service.getStatus() == ServiceStatus.BUILDING || service.getStatus() == ServiceStatus.DEPLOYING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Stop or wait for the active deploy on \"" + service.getName()
                            + "\" before deleting. CloudBase will not delete mid-deploy.");
        }
    }

    private static boolean isBusy(ServiceStatus status) {
        return status == ServiceStatus.BUILDING || status == ServiceStatus.DEPLOYING || status == ServiceStatus.PENDING;
    }
}
