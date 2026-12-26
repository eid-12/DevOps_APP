package com.cloudbase.service.project;

import com.cloudbase.dto.ProjectDtos.CreateProjectRequest;
import com.cloudbase.dto.ProjectDtos.UpdateProjectRequest;
import com.cloudbase.entity.ProjectEntity;
import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.entity.UserEntity;
import com.cloudbase.model.ProjectStatus;
import com.cloudbase.model.UserRole;
import com.cloudbase.repository.DeploymentRepository;
import com.cloudbase.repository.ProjectRepository;
import com.cloudbase.service.DockerJanitor;
import com.cloudbase.service.PlanQuotaService;
import com.cloudbase.service.app.ServiceManagementService;
import com.cloudbase.service.deploy.DeploymentRecorder;
import com.cloudbase.service.deploy.InfrastructureTeardown;
import com.cloudbase.service.deploy.ServiceLocks;
import com.cloudbase.service.domain.VanitySubdomainService;
import com.cloudbase.service.support.AccessGuard;
import com.cloudbase.service.support.IdempotencyService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** Projects: the container for a user's services. */
@Service
public class ProjectService {

    private static final Logger log = LoggerFactory.getLogger(ProjectService.class);
    private static final String RESOURCE = "project";
    private static final int PARALLEL_TEARDOWNS = 4;

    private final ProjectRepository projects;
    private final DeploymentRepository deployments;
    private final AccessGuard access;
    private final PlanQuotaService quotas;
    private final IdempotencyService idempotency;
    private final DeploymentRecorder recorder;
    private final InfrastructureTeardown teardown;
    private final ServiceLocks locks;
    private final VanitySubdomainService vanity;
    private final DockerJanitor janitor;
    private final TransactionTemplate transactions;

    public ProjectService(ProjectRepository projects, DeploymentRepository deployments, AccessGuard access,
                          PlanQuotaService quotas, IdempotencyService idempotency, DeploymentRecorder recorder,
                          InfrastructureTeardown teardown, ServiceLocks locks, VanitySubdomainService vanity,
                          DockerJanitor janitor, TransactionTemplate transactions) {
        this.projects = projects;
        this.deployments = deployments;
        this.access = access;
        this.quotas = quotas;
        this.idempotency = idempotency;
        this.recorder = recorder;
        this.teardown = teardown;
        this.locks = locks;
        this.vanity = vanity;
        this.janitor = janitor;
        this.transactions = transactions;
    }

    @Transactional(readOnly = true)
    public List<ProjectEntity> list(UserEntity user) {
        return user.getRole() == UserRole.ADMIN
                ? projects.findAllWithServices()
                : projects.findWithServicesByOwnerId(user.getId());
    }

    @Transactional(readOnly = true)
    public ProjectEntity get(String projectId, UserEntity user) {
        return access.project(projectId, user);
    }

    @Transactional
    public ProjectEntity create(UserEntity user, CreateProjectRequest request, String idempotencyKey) {
        AccessGuard.requireCanManage(user);
        access.lockOwner(user.getId());
        Optional<ProjectEntity> replay = idempotency.findReplay(user.getId(), idempotencyKey, RESOURCE,
                request.toString(), projects::findWithServicesById);
        if (replay.isPresent()) {
            return replay.get();
        }
        quotas.assertNotAlreadyOver(user);
        quotas.assertCanCreateProject(user);

        ProjectEntity project = projects.save(ProjectEntity.builder()
                .id("proj-" + UUID.randomUUID().toString().substring(0, 8))
                .ownerId(user.getId())
                .ownerName(user.getName())
                .name(request.name())
                .description(request.description())
                .status(ProjectStatus.ACTIVE)
                .build());
        idempotency.remember(user.getId(), idempotencyKey, RESOURCE, request.toString(), project.getId());
        return project;
    }

    @Transactional
    public ProjectEntity update(String projectId, UserEntity user, UpdateProjectRequest request) {
        AccessGuard.requireCanManage(user);
        ProjectEntity project = access.project(projectId, user);
        if (request.name() != null && !request.name().isBlank()) {
            project.setName(request.name().trim());
        }
        if (request.description() != null) {
            project.setDescription(request.description());
        }
        if (request.status() != null) {
            project.setStatus(request.status());
        }
        return project;
    }

    /**
     * Everything on the host goes first, and only when that worked the rows go. A failure in between leaves the
     * project listed, so nothing can keep running without an owner who sees it; deleting again finishes the job.
     */
    public void delete(String projectId, UserEntity user) {
        AccessGuard.requireCanManage(user);
        List<ServiceEntity> services = access.project(projectId, user).getServices();
        services.forEach(ServiceManagementService::requireNotDeploying);
        Set<String> ids = idsOf(services);
        log.info("Deleting project {} with {} service(s), requested by {}", projectId, ids.size(), user.getId());

        locks.runExclusively(ids, () -> {
            ids.forEach(id -> recorder.cancelInFlight(id, "Cancelled by delete"));
            removeFromHost(ids, user);
            ProjectEntity removed = transactions.execute(tx -> deleteRows(projectId, ids));
            teardown.removeProjectLeftovers(removed.getOwnerId(), projectId);
        });
        janitor.requestPass();
        log.info("Project {} deleted", projectId);
    }

    private void removeFromHost(Set<String> serviceIds, UserEntity user) {
        List<ServiceEntity> loaded = serviceIds.stream().map(id -> access.service(id, user)).toList();
        try {
            Flux.fromIterable(loaded)
                    .flatMapDelayError(s -> Mono.fromRunnable(() -> teardown.removeService(s))
                            .subscribeOn(Schedulers.boundedElastic()), PARALLEL_TEARDOWNS, 1)
                    .then()
                    .block();
        } catch (ResponseStatusException e) {
            throw e;
        } catch (RuntimeException e) {
            log.error("Project teardown failed: {}", e.getMessage());
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                    "Some services could not be removed from the server, so the project was kept. Try again in a few minutes.");
        }
    }

    private ProjectEntity deleteRows(String projectId, Set<String> tornDown) {
        ProjectEntity project = access.lockedProject(projectId);
        if (!tornDown.containsAll(idsOf(project.getServices()))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "A service was added while the project was being deleted. Delete it again to remove everything.");
        }
        tornDown.forEach(id -> vanity.clearIfServiceDeleted(id, project.getOwnerId()));
        deployments.deleteByProjectId(projectId);
        projects.delete(project); // its services go with it
        return project;
    }

    private static Set<String> idsOf(List<ServiceEntity> services) {
        return services.stream().map(ServiceEntity::getId).collect(Collectors.toSet());
    }
}
