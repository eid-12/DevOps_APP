package com.cloudbase.service.app;

import com.cloudbase.dto.ProjectDtos.CreateServiceRequest;
import com.cloudbase.entity.DeploymentEntity;
import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.entity.UserEntity;
import com.cloudbase.model.EnvironmentVariable;
import com.cloudbase.model.ResourceQuota;
import com.cloudbase.model.ServiceSourceType;
import com.cloudbase.repository.ServiceRepository;
import com.cloudbase.service.ci.CiBootstrapService;
import com.cloudbase.service.deploy.DeploymentService;
import com.cloudbase.service.support.AccessGuard;
import com.cloudbase.service.support.EnvVars;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Tries a branch before it goes live: a second service with the same settings and an address of its own, built from
 * that branch. Publishing one runs exactly the image that was tried, on the original service.
 */
@Service
public class PreviewService {

    static final int MAX_PER_SERVICE = 3;
    /** Counted from the last deploy, so a preview someone works on stays. */
    static final Duration KEEP = Duration.ofDays(7);

    private static final Logger log = LoggerFactory.getLogger(PreviewService.class);
    private static final Pattern BRANCH = Pattern.compile("[A-Za-z0-9_](?:[A-Za-z0-9._/-]{0,98}[A-Za-z0-9_-])?");
    private static final int MAX_NAME = 60;

    private final AccessGuard access;
    private final ServiceRepository services;
    private final ServiceProvisioningService provisioning;
    private final ServiceManagementService management;
    private final DeploymentService deployments;
    private final CiBootstrapService ci;

    public PreviewService(AccessGuard access, ServiceRepository services, ServiceProvisioningService provisioning,
                          ServiceManagementService management, DeploymentService deployments, CiBootstrapService ci) {
        this.access = access;
        this.services = services;
        this.provisioning = provisioning;
        this.management = management;
        this.deployments = deployments;
        this.ci = ci;
    }

    /** The preview deploys by itself as soon as GitHub has built the branch. */
    public ServiceEntity create(String serviceId, UserEntity user, String requestedBranch, String idempotencyKey) {
        AccessGuard.requireCanManage(user);
        ServiceEntity original = access.service(serviceId, user);
        String branch = requireBranch(requestedBranch);
        if (original.getSourceType() != ServiceSourceType.GITHUB) {
            throw refused("Previews are for services built from a GitHub repository.");
        }
        if (original.getPreviewOf() != null) {
            throw refused("This service is a preview itself.");
        }
        Map<String, Object> source = SourceDetails.of(original);
        if (branch.equalsIgnoreCase(String.valueOf(source.getOrDefault("branch", "main")))) {
            throw refused("\"" + branch + "\" is the branch this service already runs. Pick another one.");
        }
        if (!ci.branchExists(access.ownerOf(original.getProject()), SourceDetails.repositoryOf(original), branch)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "The repository has no branch \"" + branch + "\". Push it first.");
        }
        return provisioning.createPreview(original, user, requestFor(original, branch), idempotencyKey);
    }

    /** Everything but the volume: a branch that is only being tried must not touch the files of the live version. */
    private static CreateServiceRequest requestFor(ServiceEntity original, String branch) {
        Map<String, Object> source = new HashMap<>(SourceDetails.of(original));
        source.keySet().removeIf(key -> key.startsWith("ci") || key.equals("imageName") || key.equals("imageTag"));
        source.put("branch", branch);
        source.put("autoDeploy", true);
        List<EnvironmentVariable> variables = original.getEnvVars() == null ? List.of()
                : original.getEnvVars().entrySet().stream()
                .map(e -> new EnvironmentVariable(e.getKey(), EnvVars.plainValue(e.getValue()), EnvVars.isSecret(e.getValue())))
                .toList();
        return new CreateServiceRequest(nameFor(original.getName(), branch), ServiceSourceType.GITHUB, source, variables, null,
                new ResourceQuota(original.getQuotaMemoryMb(), original.getQuotaCpuMilli(), 0));
    }

    private static String nameFor(String original, String branch) {
        String name = original + "-" + branch.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-");
        return name.length() <= MAX_NAME ? name : name.substring(0, MAX_NAME).replaceAll("-+$", "");
    }

    /** Puts the version the preview runs now on the original service. */
    public DeploymentEntity publish(String previewId, UserEntity user) {
        AccessGuard.requireCanManage(user);
        ServiceEntity preview = access.service(previewId, user);
        if (preview.getPreviewOf() == null) {
            throw refused("This service is not a preview.");
        }
        ServiceEntity original = access.service(preview.getPreviewOf(), user);
        if (!SourceDetails.repositoryOf(preview).equalsIgnoreCase(SourceDetails.repositoryOf(original))) {
            throw refused("The two services no longer use the same repository.");
        }
        return deployments.publish(preview, original.getId(), user);
    }

    @Scheduled(fixedDelayString = "${cloudbase.preview.cleanup-ms:3600000}",
            initialDelayString = "${cloudbase.preview.cleanup-initial-ms:600000}")
    void removeForgotten() {
        for (String id : services.findPreviewsUnusedSince(Instant.now().minus(KEEP))) {
            try {
                management.removeForgottenPreview(id);
                log.info("Preview {} removed: not deployed for {} days", id, KEEP.toDays());
            } catch (RuntimeException e) {
                log.warn("Forgotten preview {} not removed: {}", id, e.getMessage());
            }
        }
    }

    /** Only what is safe in an address of the GitHub API; Git allows more, such as spaces. */
    private static String requireBranch(String requested) {
        String branch = requested == null ? "" : requested.trim();
        if (!BRANCH.matcher(branch).matches() || branch.contains("..") || branch.contains("//")) {
            throw refused("Enter the name of a branch, such as feature/login.");
        }
        return branch;
    }

    private static ResponseStatusException refused(String why) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, why);
    }
}
