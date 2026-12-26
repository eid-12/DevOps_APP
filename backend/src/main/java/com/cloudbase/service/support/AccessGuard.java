package com.cloudbase.service.support;

import com.cloudbase.entity.ProjectEntity;
import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.entity.UserEntity;
import com.cloudbase.model.AccountStatus;
import com.cloudbase.model.UserRole;
import com.cloudbase.repository.ProjectRepository;
import com.cloudbase.repository.ServiceRepository;
import com.cloudbase.repository.UserRepository;
import jakarta.persistence.EntityManager;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * The one place that decides who may see or change a project or service. Every service class loads tenant rows
 * through it, so an ownership check cannot be forgotten in one of them.
 */
@Component
public class AccessGuard {

    private final ProjectRepository projects;
    private final ServiceRepository services;
    private final UserRepository users;
    private final EntityManager entityManager;

    public AccessGuard(ProjectRepository projects, ServiceRepository services, UserRepository users,
                       EntityManager entityManager) {
        this.projects = projects;
        this.services = services;
        this.users = users;
        this.entityManager = entityManager;
    }

    /** The project with its services loaded, if this user owns it or is an admin. */
    public ProjectEntity project(String projectId, UserEntity user) {
        ProjectEntity project = projects.findWithServicesById(projectId)
                .orElseThrow(() -> notFound("Project not found"));
        requireOwnerOrAdmin(project.getOwnerId(), user);
        return project;
    }

    /** The service with its project loaded, if this user owns it or is an admin. */
    public ServiceEntity service(String serviceId, UserEntity user) {
        ServiceEntity service = services.findByIdWithProject(serviceId)
                .orElseThrow(() -> notFound("Service not found"));
        requireOwnerOrAdmin(service.getProject().getOwnerId(), user);
        return service;
    }

    /**
     * The service, re-read under its owner's lock: concurrent changes to one account's services take turns, and
     * the caller sees what the previous one committed. Does not check access; call {@link #service} first.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public ServiceEntity lockedService(String serviceId) {
        ServiceEntity service = services.findByIdWithProject(serviceId)
                .orElseThrow(() -> notFound("Service not found"));
        lockOwner(service.getProject().getOwnerId());
        entityManager.refresh(service);
        return service;
    }

    /** The project, re-read under its owner's lock. Does not check access; call {@link #project} first. */
    @Transactional(propagation = Propagation.MANDATORY)
    public ProjectEntity lockedProject(String projectId) {
        ProjectEntity project = projects.findWithServicesById(projectId)
                .orElseThrow(() -> notFound("Project not found"));
        lockOwner(project.getOwnerId());
        entityManager.refresh(project);
        return project;
    }

    /** Row lock that serializes one account's changes until the caller's transaction ends. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockOwner(String ownerId) {
        users.lockById(ownerId).orElseThrow(() -> notFound("Owner not found"));
    }

    public UserEntity ownerOf(ProjectEntity project) {
        return users.findById(project.getOwnerId()).orElseThrow(() -> notFound("Service owner not found"));
    }

    /**
     * Gate for everything that changes or deploys something. Admins are exempt; everyone else must be active with
     * deployment access.
     */
    public static void requireCanManage(UserEntity user) {
        if (user.getRole() == UserRole.ADMIN) {
            return;
        }
        if (user.getAccountStatus() != AccountStatus.ACTIVE) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Account is suspended. Deploy and manage actions are blocked.");
        }
        if (!user.isDeploymentEnabled()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Deployment access is disabled. An admin must enable Deploy before you can manage projects or services.");
        }
    }

    private static void requireOwnerOrAdmin(String ownerId, UserEntity user) {
        if (user.getRole() != UserRole.ADMIN && !ownerId.equals(user.getId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied");
        }
    }

    private static ResponseStatusException notFound(String message) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, message);
    }
}
