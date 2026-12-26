package com.cloudbase.controller;

import com.cloudbase.dto.DeploymentResponse;
import com.cloudbase.dto.ProjectDtos.DeployServiceRequest;
import com.cloudbase.entity.UserEntity;
import com.cloudbase.security.DeployRateLimiter;
import com.cloudbase.service.deploy.DeploymentService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Deployments of a service. Starting one answers 202 at once with the queued deployment; its progress arrives over
 * the WebSocket and in this list.
 */
@RestController
@RequestMapping("/api/projects/services/{serviceId}")
public class DeploymentController {

    private final DeploymentService deployments;
    private final DeployRateLimiter rateLimiter;

    public DeploymentController(DeploymentService deployments, DeployRateLimiter rateLimiter) {
        this.deployments = deployments;
        this.rateLimiter = rateLimiter;
    }

    @GetMapping("/deployments")
    public List<DeploymentResponse> list(@AuthenticationPrincipal UserEntity user, @PathVariable String serviceId,
                                         @RequestParam(defaultValue = "0") int page,
                                         @RequestParam(defaultValue = "50") int size) {
        return deployments.list(serviceId, user, page, size).stream().map(DeploymentResponse::from).toList();
    }

    @PostMapping("/deploy")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public DeploymentResponse deploy(@AuthenticationPrincipal UserEntity user, @PathVariable String serviceId,
                                     @Valid @RequestBody(required = false) DeployServiceRequest request) {
        rateLimiter.acquire(user.getId());
        return DeploymentResponse.from(deployments.deploy(serviceId, user, request));
    }

    @PostMapping("/deployments/{deploymentId}/rollback")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public DeploymentResponse rollback(@AuthenticationPrincipal UserEntity user, @PathVariable String serviceId,
                                       @PathVariable String deploymentId) {
        rateLimiter.acquire(user.getId());
        return DeploymentResponse.from(deployments.rollback(serviceId, deploymentId, user));
    }

    @PostMapping("/deployments/{deploymentId}/cancel")
    public DeploymentResponse cancel(@AuthenticationPrincipal UserEntity user, @PathVariable String serviceId,
                                     @PathVariable String deploymentId) {
        return DeploymentResponse.from(deployments.cancel(serviceId, deploymentId, user));
    }
}
