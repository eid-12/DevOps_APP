package com.cloudbase.service;

import com.cloudbase.model.DeploymentStatus;
import com.cloudbase.portainer.ContainerClient;
import com.cloudbase.portainer.DockerContainer;
import com.cloudbase.portainer.DockerImage;
import com.cloudbase.portainer.ImageClient;
import com.cloudbase.portainer.PortainerStack;
import com.cloudbase.portainer.StackClient;
import com.cloudbase.portainer.TaskRunner;
import com.cloudbase.portainer.VolumeClient;
import com.cloudbase.repository.DeploymentRepository;
import com.cloudbase.repository.ServiceRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Keeps the Docker host from filling up with what CloudBase leaves behind:
 * <ul>
 *   <li>containers and stacks of services that no longer exist (e.g. deleted while Portainer was half-down);</li>
 *   <li>exited helper containers (volume wipes, isolation probes) whose removal failed;</li>
 *   <li>images CloudBase pulled that no container uses any more: database engines, GitHub-built app images,
 *       tenant Docker images, older Watchtower versions, and untagged images left by re-pulling a moving tag;</li>
 *   <li>anonymous volumes no container uses (named volumes are never touched).</li>
 * </ul>
 * Safety rules: images are removed without force, so Docker refuses while any container (running or stopped) uses
 * one; the image pass is skipped while a deploy is in flight (a just-pulled image is briefly unused); the platform's
 * own images (cloudbase-backend/frontend, kept for rollback) are never candidates; and a container or stack counts
 * as orphaned only when its service id is gone from the database and it is older than {@link #ORPHAN_MIN_AGE}.
 */
@Component
public class DockerJanitor {

    private static final Logger log = LoggerFactory.getLogger(DockerJanitor.class);

    static final Duration FULL_PASS_EVERY = Duration.ofHours(6);
    static final Duration ORPHAN_MIN_AGE = Duration.ofMinutes(30);
    static final Duration HELPER_MIN_AGE = Duration.ofMinutes(10);
    static final Duration DOWNLOAD_MAX_AGE = Duration.ofHours(6);
    private static final Duration CALL = Duration.ofSeconds(30);
    private static final Duration SLOW_CALL = Duration.ofSeconds(60);
    private static final Duration PRUNE = Duration.ofMinutes(2);
    private static final List<DeploymentStatus> IN_FLIGHT =
            List.of(DeploymentStatus.QUEUED, DeploymentStatus.BUILDING, DeploymentStatus.DEPLOYING);

    /** cb-svc-xxxx (app) and cb-wt-svc-xxxx (Watchtower) → svc-xxxx. */
    static final Pattern SERVICE_CONTAINER = Pattern.compile("^/?cb-(?:wt-)?(svc-[a-z0-9]+)$");
    /** cb-proj-xxxx-svc-yyyy → svc-yyyy (see StackNames). */
    static final Pattern SERVICE_STACK = Pattern.compile("^cb-proj-[a-z0-9]+-(svc-[a-z0-9]+)$");
    /** Role label of the container that serves an app during an update (see ComposeGenerator.standIn). */
    static final String STAND_IN = "stand-in";
    /** Images CloudBase itself pulls for database services. */
    static final Set<String> DATABASE_REPOS = Set.of("postgres", "mysql", "redis", "mongo");

    private final StackClient stacks;
    private final ContainerClient containers;
    private final ImageClient images;
    private final VolumeClient volumes;
    private final ServiceRepository services;
    private final DeploymentRepository deployments;
    private final PlatformSettingsService settings;
    private final Clock clock;
    private final AtomicBoolean requested = new AtomicBoolean(true); // first pass soon after start
    private volatile Instant lastFullPass = Instant.EPOCH;

    @Autowired
    public DockerJanitor(StackClient stacks, ContainerClient containers, ImageClient images, VolumeClient volumes,
                         ServiceRepository services, DeploymentRepository deployments,
                         PlatformSettingsService settings) {
        this(stacks, containers, images, volumes, services, deployments, settings, Clock.systemUTC());
    }

    DockerJanitor(StackClient stacks, ContainerClient containers, ImageClient images, VolumeClient volumes,
                  ServiceRepository services, DeploymentRepository deployments,
                  PlatformSettingsService settings, Clock clock) {
        this.stacks = stacks;
        this.containers = containers;
        this.images = images;
        this.volumes = volumes;
        this.services = services;
        this.deployments = deployments;
        this.settings = settings;
        this.clock = clock;
    }

    /** Ask for a pass soon (after a deploy replaced an image, or a delete). Cheap; runs on the next tick. */
    public void requestPass() {
        requested.set(true);
    }

    @Scheduled(fixedDelayString = "${cloudbase.janitor.tick-ms:300000}", initialDelayString = "${cloudbase.janitor.initial-ms:600000}")
    public void tick() {
        Instant now = clock.instant();
        if (!requested.getAndSet(false) && Duration.between(lastFullPass, now).compareTo(FULL_PASS_EVERY) < 0) {
            return;
        }
        try {
            runPass();
            lastFullPass = now;
        } catch (Exception e) {
            log.warn("Docker cleanup pass skipped: {}", e.getMessage());
        }
    }

    /** One full pass. Something that cannot be removed now is only left for the next pass. */
    void runPass() {
        List<DockerContainer> present = containers.list().blockOptional(CALL).orElse(List.of());
        List<DockerContainer> removed = present.stream().filter(this::isAbandoned).filter(this::remove).toList();
        int stacksRemoved = removeOrphanStacks();
        int imagesRemoved = 0;
        if (deployments.existsByStatusInAndFinishedAtIsNull(IN_FLIGHT)) {
            log.info("Docker cleanup: a deploy is in progress, images are left for the next pass");
        } else {
            Set<String> inUse = present.stream().filter(c -> !removed.contains(c))
                    .map(DockerContainer::imageId).filter(Objects::nonNull).collect(Collectors.toSet());
            imagesRemoved = removeUnusedImages(inUse);
            attempt("prune untagged images", images.pruneDangling().timeout(PRUNE));
        }
        attempt("prune unnamed volumes", volumes.pruneAnonymous().timeout(PRUNE));

        if (removed.size() + stacksRemoved + imagesRemoved > 0) {
            log.info("Docker cleanup: removed {} container(s), {} stack(s), {} image(s)",
                    removed.size(), stacksRemoved, imagesRemoved);
        }
    }

    /** Belongs to a service that no longer exists, or is a helper that has finished. */
    private boolean isAbandoned(DockerContainer container) {
        Matcher service = SERVICE_CONTAINER.matcher(container.name());
        if (service.matches()) {
            return olderThan(container.created(), ORPHAN_MIN_AGE) && !services.existsById(service.group(1));
        }
        if (STAND_IN.equals(container.labels().get("cloudbase.role"))) {
            return olderThan(container.created(), ORPHAN_MIN_AGE); // no deploy lasts that long
        }
        String role = container.labels().get("cloudbase.role");
        if (TaskRunner.FILE_ROLE.equals(role)) {
            return olderThan(container.created(), DOWNLOAD_MAX_AGE);
        }
        boolean helper = "volume-wipe".equals(container.labels().get("cloudbase.temp"))
                || "isolation-probe".equals(role) || TaskRunner.ROLE.equals(role);
        return helper && !container.isRunning() && olderThan(container.created(), HELPER_MIN_AGE);
    }

    private boolean remove(DockerContainer container) {
        boolean done = attempt("remove container " + container.name(), containers.remove(container.id()).timeout(CALL));
        if (done) {
            log.info("Removed abandoned container {}", container.name());
        }
        return done;
    }

    private int removeOrphanStacks() {
        int removed = 0;
        for (PortainerStack stack : stacks.list().blockOptional(CALL).orElse(List.of())) {
            Matcher service = SERVICE_STACK.matcher(String.valueOf(stack.name()));
            if (service.matches() && olderThan(stack.created(), ORPHAN_MIN_AGE) && !services.existsById(service.group(1))
                    && attempt("remove stack " + stack.name(), stacks.remove(stack.id()).timeout(SLOW_CALL))) {
                removed++;
                log.info("Removed orphaned stack {} (service {} no longer exists)", stack.name(), service.group(1));
            }
        }
        return removed;
    }

    /** One whose age is unknown counts as new. */
    private boolean olderThan(Instant created, Duration age) {
        return created != null && Duration.between(created, clock.instant()).compareTo(age) > 0;
    }

    private int removeUnusedImages(Set<String> inUse) {
        Set<String> tenantRepos = tenantImageRepos();
        String namespace = namespace();
        int removed = 0;
        for (DockerImage image : images.list().blockOptional(CALL).orElse(List.of())) {
            // Only images pulled from a registry (they carry a digest), so anything removed can be pulled again.
            // A locally built image never qualifies, whatever a tenant names its own image.
            boolean candidate = !inUse.contains(image.id()) && !image.digests().isEmpty()
                    && isCloudBaseImage(image.references(), tenantRepos, namespace);
            if (candidate && Boolean.TRUE.equals(images.removeIfUnused(image.id()).timeout(SLOW_CALL)
                    .onErrorResume(e -> {
                        log.debug("Docker cleanup: could not remove image {}: {}", image.id(), e.getMessage());
                        return Mono.just(false);
                    }).block())) {
                removed++;
            }
        }
        return removed;
    }

    private static boolean attempt(String what, Mono<Void> action) {
        try {
            action.block();
            return true;
        } catch (RuntimeException e) {
            log.warn("Docker cleanup: could not {}: {}", what, e.getMessage());
            return false;
        }
    }

    /** True for images CloudBase pulled for tenants; false for anything else on the host, and for its own images. */
    static boolean isCloudBaseImage(List<String> refs, Set<String> tenantRepos, String namespace) {
        if (refs.isEmpty()) return false; // untagged images are handled by the dangling prune
        for (String ref : refs) {
            String repo = repoOf(ref);
            if (repo.contains("cloudbase-backend") || repo.contains("cloudbase-frontend")) return false; // platform, rollback
        }
        for (String ref : refs) {
            String repo = repoOf(ref);
            String bare = repo.startsWith("docker.io/library/") ? repo.substring("docker.io/library/".length()) : repo;
            if (DATABASE_REPOS.contains(bare)) return true;
            if (bare.equals("nickfedor/watchtower")) return true;
            if (bare.startsWith("ghcr.io/")) return true;
            if (namespace != null && !namespace.isBlank() && bare.startsWith(namespace + "/")) return true;
            if (tenantRepos.contains(bare)) return true;
        }
        return false;
    }

    /** Repository part of "repo:tag" or "repo@sha256:…" (a registry port's colon is kept). */
    static String repoOf(String ref) {
        String r = ref.toLowerCase(Locale.ROOT);
        int at = r.indexOf('@');
        if (at >= 0) r = r.substring(0, at);
        int colon = r.lastIndexOf(':');
        if (colon > r.lastIndexOf('/')) r = r.substring(0, colon);
        return r;
    }

    /** Repositories of the Docker images current services run (tenant images, e.g. nginx or node). */
    private Set<String> tenantImageRepos() {
        Set<String> repos = new HashSet<>();
        services.findAll().forEach(s -> {
            Object name = s.getSourceDetails() == null ? null : s.getSourceDetails().get("imageName");
            if (name != null && !String.valueOf(name).isBlank()) repos.add(repoOf(String.valueOf(name).trim()));
        });
        return repos;
    }

    private String namespace() {
        String ns = settings.get(PlatformSettingsService.DOCKERHUB_NAMESPACE);
        return ns == null ? null : ns.trim().toLowerCase(Locale.ROOT);
    }
}
