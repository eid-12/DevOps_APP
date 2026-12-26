package com.cloudbase.controller;

import com.cloudbase.dto.ProjectDtos.CreatePreviewRequest;
import com.cloudbase.dto.ProjectDtos.CreateServiceRequest;
import com.cloudbase.dto.ProjectDtos.UpdateEnvVarsRequest;
import com.cloudbase.dto.ProjectDtos.UpdateServiceRequest;
import com.cloudbase.dto.DeploymentResponse;
import com.cloudbase.dto.ServiceResponse;
import com.cloudbase.entity.UserEntity;
import com.cloudbase.security.DeployRateLimiter;
import com.cloudbase.service.app.PreviewService;
import com.cloudbase.service.app.ServiceManagementService;
import com.cloudbase.service.app.ServiceProvisioningService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The services of a project: create, settings, lifecycle. */
@RestController
@RequestMapping("/api/projects")
public class ServiceController {

    private final ServiceProvisioningService provisioning;
    private final ServiceManagementService services;
    private final PreviewService previews;
    private final DeployRateLimiter rateLimiter;

    public ServiceController(ServiceProvisioningService provisioning, ServiceManagementService services,
                             PreviewService previews, DeployRateLimiter rateLimiter) {
        this.provisioning = provisioning;
        this.services = services;
        this.previews = previews;
        this.rateLimiter = rateLimiter;
    }

    @PostMapping("/{projectId}/services")
    @ResponseStatus(HttpStatus.CREATED)
    public ServiceResponse create(@AuthenticationPrincipal UserEntity user,
                                  @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
                                  @PathVariable String projectId, @Valid @RequestBody CreateServiceRequest request) {
        return ServiceResponse.from(provisioning.create(projectId, user, request, idempotencyKey));
    }

    @GetMapping("/services/{serviceId}")
    public ServiceResponse get(@AuthenticationPrincipal UserEntity user, @PathVariable String serviceId) {
        return ServiceResponse.from(services.get(serviceId, user));
    }

    @PutMapping("/services/{serviceId}")
    public ServiceResponse update(@AuthenticationPrincipal UserEntity user, @PathVariable String serviceId,
                                  @Valid @RequestBody UpdateServiceRequest request) {
        return ServiceResponse.from(services.update(serviceId, user, request));
    }

    @PutMapping("/services/{serviceId}/env")
    public ServiceResponse updateEnv(@AuthenticationPrincipal UserEntity user, @PathVariable String serviceId,
                                     @Valid @RequestBody UpdateEnvVarsRequest request) {
        return ServiceResponse.from(services.updateEnv(serviceId, user, request));
    }

    @PostMapping("/services/{serviceId}/github/sync-ci")
    public ServiceResponse syncGitHubCi(@AuthenticationPrincipal UserEntity user, @PathVariable String serviceId) {
        return ServiceResponse.from(services.syncGitHubCi(serviceId, user));
    }

    @PostMapping("/services/{serviceId}/stop")
    public ServiceResponse stop(@AuthenticationPrincipal UserEntity user, @PathVariable String serviceId) {
        return ServiceResponse.from(services.stop(serviceId, user));
    }

    @PostMapping("/services/{serviceId}/restart")
    public ServiceResponse restart(@AuthenticationPrincipal UserEntity user, @PathVariable String serviceId) {
        rateLimiter.acquire(user.getId());
        return ServiceResponse.from(services.restart(serviceId, user));
    }

    @PostMapping("/services/{serviceId}/previews")
    @ResponseStatus(HttpStatus.CREATED)
    public ServiceResponse createPreview(@AuthenticationPrincipal UserEntity user,
                                         @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
                                         @PathVariable String serviceId, @Valid @RequestBody CreatePreviewRequest request) {
        rateLimiter.acquire(user.getId());
        return ServiceResponse.from(previews.create(serviceId, user, request.branch(), idempotencyKey));
    }

    /** Called on the preview; answers the deployment it started on the service the preview belongs to. */
    @PostMapping("/services/{serviceId}/publish")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public DeploymentResponse publishPreview(@AuthenticationPrincipal UserEntity user, @PathVariable String serviceId) {
        rateLimiter.acquire(user.getId());
        return DeploymentResponse.from(previews.publish(serviceId, user));
    }

    @DeleteMapping("/services/{serviceId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal UserEntity user, @PathVariable String serviceId) {
        services.delete(serviceId, user);
    }
}
