package com.cloudbase.service.deploy;

import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.entity.UserEntity;
import com.cloudbase.model.ServiceSourceType;
import com.cloudbase.portainer.PortainerClient;
import com.cloudbase.repository.UserRepository;
import com.cloudbase.service.ComposeInputValidator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.reactive.function.client.WebClient;

import java.time.Duration;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/** Makes sure the image of a deploy exists and may be run by this owner, before anything on the host changes. */
@Component
class ImageGate {

    private static final Logger log = LoggerFactory.getLogger(ImageGate.class);
    private static final String GHCR = "ghcr.io";
    private static final Duration GHCR_PULL_TIMEOUT = Duration.ofMinutes(5);
    private static final Duration LOOKUP_TIMEOUT = Duration.ofSeconds(8);

    private final PortainerClient portainer;
    private final UserRepository users;
    private final WebClient http;

    ImageGate(PortainerClient portainer, UserRepository users, WebClient.Builder http) {
        this.portainer = portainer;
        this.users = users;
        this.http = http.build();
    }

    /**
     * @param progress receives lines for the owner's deploy log
     * @throws DeployRefusedException when the image cannot be used
     */
    void requireReady(ServiceEntity service, String imageTagOverride, Consumer<String> progress) {
        if (service.getSourceType() == ServiceSourceType.DOCKER) {
            requirePublicRegistry(service);
        } else if (service.getSourceType() == ServiceSourceType.GITHUB) {
            progress.accept("Checking that the image from GitHub is ready…");
            requireOwnImage(service);
            if (isGhcrImage(service)) {
                progress.accept("Pulling the image from GitHub Container Registry with the owner's GitHub access…");
                pullWithOwnersAccess(service, imageTagOverride);
                progress.accept("Image downloaded. Starting your service…");
            } else {
                requireDockerHubImage(service, imageTagOverride);
                progress.accept("Image found. Starting your service…");
            }
        }
    }

    /** GHCR images are pulled here with the owner's credential; an unauthenticated re-pull by the stack would fail. */
    static boolean stackShouldPull(ServiceEntity service) {
        return service.getSourceType() != ServiceSourceType.DATABASE && !isGhcrImage(service);
    }

    /**
     * The host pulls tenant images itself: the registry address is checked again now, since a name's DNS can change
     * after it was saved (checked on save too).
     */
    private static void requirePublicRegistry(ServiceEntity service) {
        String image = detail(service, "imageName", "");
        String problem = image.isBlank() ? null : ComposeInputValidator.privateRegistryProblem(image);
        if (problem != null) {
            throw new DeployRefusedException(problem);
        }
    }

    private static void requireOwnImage(ServiceEntity service) {
        if (service.getSourceDetails() == null) {
            throw new DeployRefusedException("GitHub source details missing - cannot deploy.");
        }
        if (detail(service, "imageName", "").toLowerCase(Locale.ROOT).contains("nginxdemos/hello")) {
            throw new DeployRefusedException("Deploy blocked: nginxdemos/hello is a test image, not your app. "
                    + "Use your built image (e.g. after GitHub Actions) then redeploy.");
        }
    }

    /**
     * Pull a tenant's private GHCR image with the service owner's own GitHub token (sent once to the Docker
     * engine, never stored there). The pull is also the access check: if the owner cannot read the package, the
     * deploy stops, so nobody can run an image they could not pull themselves.
     */
    void pullWithOwnersAccess(ServiceEntity service, String imageTagOverride) {
        String ownerId = service.getProject() == null ? null : service.getProject().getOwnerId();
        UserEntity owner = ownerId == null ? null : users.findById(ownerId).orElse(null);
        if (owner == null || !StringUtils.hasText(owner.getGithubAccessToken())
                || !StringUtils.hasText(owner.getGithubUsername())) {
            throw new DeployRefusedException("Connect GitHub on Account so CloudBase can pull your private image, then redeploy.");
        }
        if (owner.getGithubScopes() == null
                || Arrays.stream(owner.getGithubScopes().split("[,\\s]+")).noneMatch("read:packages"::equals)) {
            throw new DeployRefusedException("Reconnect GitHub on Account to grant package read access (read:packages), then redeploy.");
        }
        requireNoSharedCredential();
        String image = detail(service, "imageName", "");
        String tag = imageTag(service, imageTagOverride);
        try {
            portainer.pullImageWithAuth(image, tag, owner.getGithubUsername(), owner.getGithubAccessToken(), GHCR)
                    .block(GHCR_PULL_TIMEOUT);
        } catch (RuntimeException e) {
            log.warn("GHCR pull of {}:{} failed: {}", image, tag, e.getMessage());
            throw new DeployRefusedException("Could not pull " + image + ":" + tag + " from GitHub Container Registry ("
                    + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage())
                    + "). Check that the repository's CloudBase workflow finished and that your GitHub account can read the package.");
        }
    }

    private void requireNoSharedCredential() {
        Boolean shared;
        try {
            shared = portainer.hasRegistryFor(GHCR).block(Duration.ofSeconds(30));
        } catch (RuntimeException e) {
            log.warn("GHCR registry credential check failed: {}", e.getMessage());
            shared = null;
        }
        if (shared == null) {
            throw new DeployRefusedException("Deploy refused: could not verify GHCR registry credential isolation. "
                    + "Try again in a few minutes.");
        }
        if (shared) {
            throw new DeployRefusedException("Deploy refused: Portainer has a shared ghcr.io registry credential, which "
                    + "would bypass each owner's own access. Remove it in Portainer → Registries.");
        }
    }

    private void requireDockerHubImage(ServiceEntity service, String imageTagOverride) {
        String image = detail(service, "imageName", "");
        if (!image.contains("/")) {
            throw new DeployRefusedException("No Docker image configured for this GitHub service.");
        }
        int colon = image.indexOf(':');
        String repository = colon < 0 ? image : image.substring(0, colon);
        String tag = colon < 0 ? imageTag(service, imageTagOverride) : image.substring(colon + 1);
        if (!existsOnDockerHub(repository.toLowerCase(Locale.ROOT), tag)) {
            throw new DeployRefusedException("Docker image not found: " + repository + ":" + tag
                    + ". Build it with GitHub Actions (reconnect GitHub with the workflow scope), then Redeploy.");
        }
    }

    private boolean existsOnDockerHub(String repository, String tag) {
        if (repository.startsWith("library/")) {
            return true; // official image: the pull itself decides
        }
        String[] parts = repository.split("/", 2);
        Integer status = http.get()
                .uri("https://hub.docker.com/v2/repositories/{owner}/{name}/tags/{tag}", parts[0], parts[1], tag)
                .exchangeToMono(res -> res.releaseBody().thenReturn(res.statusCode().value()))
                .timeout(LOOKUP_TIMEOUT)
                .onErrorReturn(0)
                .block();
        return status != null && status >= 200 && status < 300;
    }

    private static boolean isGhcrImage(ServiceEntity service) {
        return service.getSourceType() == ServiceSourceType.GITHUB
                && detail(service, "imageName", "").toLowerCase(Locale.ROOT).startsWith(GHCR + "/");
    }

    private static String imageTag(ServiceEntity service, String override) {
        return StringUtils.hasText(override) ? override.trim() : detail(service, "imageTag", "latest");
    }

    private static String detail(ServiceEntity service, String key, String fallback) {
        Map<String, Object> details = service.getSourceDetails();
        String value = details == null || details.get(key) == null ? "" : String.valueOf(details.get(key)).trim();
        return value.isEmpty() || "null".equalsIgnoreCase(value) ? fallback : value;
    }
}
