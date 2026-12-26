package com.cloudbase.service.deploy;

import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.model.ServiceStatus;
import com.cloudbase.npm.NpmClient;
import com.cloudbase.portainer.ComposeGenerator;
import com.cloudbase.portainer.EdgeRouter;
import com.cloudbase.portainer.HostClient;
import com.cloudbase.portainer.StackClient;
import com.cloudbase.portainer.ContainerClient;
import com.cloudbase.portainer.ContainerDetails;
import com.cloudbase.portainer.ImageClient;
import com.cloudbase.portainer.NetworkClient;
import com.cloudbase.portainer.VolumeClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Removes what a service or project has on the host. Slow, so never call it inside a transaction. Only touches
 * infrastructure; the caller decides about database rows.
 */
@Component
public class InfrastructureTeardown {

    private static final Logger log = LoggerFactory.getLogger(InfrastructureTeardown.class);
    private static final Duration STEP = Duration.ofSeconds(60);
    private static final Duration SHORT_STEP = Duration.ofSeconds(20);
    private static final Pattern ANONYMOUS_VOLUME = Pattern.compile("^[0-9a-f]{64}$");

    private final HostClient host;
    private final StackClient stacks;
    private final ContainerClient containers;
    private final ImageClient images;
    private final NetworkClient networks;
    private final VolumeClient volumes;
    private final NpmClient npm;
    private final ComposeGenerator compose;
    private final EdgeRouter edge;

    public InfrastructureTeardown(HostClient host, StackClient stacks, ContainerClient containers, ImageClient images,
                                  NetworkClient networks, VolumeClient volumes, NpmClient npm,
                                  ComposeGenerator compose, EdgeRouter edge) {
        this.host = host;
        this.stacks = stacks;
        this.containers = containers;
        this.images = images;
        this.networks = networks;
        this.volumes = volumes;
        this.npm = npm;
        this.compose = compose;
        this.edge = edge;
    }

    /** What a container leaves behind once removed: its image and unnamed volumes. */
    private record Leftovers(String imageId, List<String> volumes) {
        static final Leftovers NONE = new Leftovers(null, List.of());
    }

    /**
     * Removes the stack, containers, data, image and proxy host of a service.
     *
     * @throws ResponseStatusException when the stack or containers of a deployed service could not be removed.
     *                                 The caller must then keep the database rows, or they would run untracked.
     */
    public void removeService(ServiceEntity service) {
        String id = service.getId();
        String container = compose.resolveContainerName(service);
        boolean deployed = mayHaveContainers(service);
        log.info("Removing infrastructure of service={} container={} deployed={}", id, container, deployed);

        if (deployed) {
            required(id, "reach the container host", () -> host.ping().block(Duration.ofSeconds(12)));
        }
        // Read before the container is gone: removing a stack does not delete unnamed volumes.
        Leftovers leftovers = leftoversOf(container);

        step(deployed, id, "remove the stack", () -> removeStack(service));
        step(deployed, id, "remove the containers", () -> removeContainers(service));
        bestEffort(id, "wipe the data", () ->
                volumes.wipeFolder(compose.resolveVolumeHostPath(service.getProject().getOwnerId(), service)).block(STEP));
        bestEffort(id, "wipe the backups", () -> volumes.wipeFolder(compose.resolveBackupHostPath(service)).block(STEP));
        for (String volume : leftovers.volumes()) {
            bestEffort(id, "remove a volume", () -> volumes.removeIfUnused(volume).block(SHORT_STEP));
        }
        if (leftovers.imageId() != null) {
            // Never forced: an image another service still runs stays.
            bestEffort(id, "remove the image", () -> images.removeIfUnused(leftovers.imageId()).block(SHORT_STEP));
        }
        bestEffort(id, "remove the proxy host", () -> removeProxyHost(service));
        log.info("Infrastructure of service={} removed", id);
    }

    /**
     * Takes a service off the host but keeps its data, so it can be deployed again later.
     *
     * @return whether its containers are really gone
     */
    public boolean removeRuntimeKeepData(ServiceEntity service) {
        String id = service.getId();
        boolean stackGone = bestEffort(id, "remove the stack", () -> removeStack(service));
        boolean containersGone = bestEffort(id, "remove the containers", () -> removeContainers(service));
        bestEffort(id, "remove the proxy host", () -> removeProxyHost(service));
        return stackGone && containersGone;
    }

    /** After all services of a project are gone: its data folder and network. */
    public void removeProjectLeftovers(String ownerId, String projectId) {
        bestEffort(projectId, "wipe the project data", () ->
                volumes.wipeFolder(compose.resolveProjectVolumeHostPath(ownerId, projectId)).block(STEP));
        bestEffort(projectId, "remove the project network", () ->
                networks.remove(compose.projectNetworkName(projectId), edge.edgeName()).block(STEP));
    }

    private void removeStack(ServiceEntity service) {
        if (service.getPortainerStackId() != null) {
            stacks.remove(service.getPortainerStackId()).block(STEP);
        }
        stacks.removeByName(StackNames.of(service)).block(STEP);
    }

    private void removeContainers(ServiceEntity service) {
        Mono.whenDelayError(
                containers.remove(compose.resolveContainerName(service)),
                containers.remove(compose.standInName(service)),
                containers.remove(compose.resolveWatchtowerContainerName(service))
        ).block(STEP);
    }

    private void removeProxyHost(ServiceEntity service) {
        if (service.getNpmProxyHostId() != null) {
            npm.deleteProxyHost(service.getNpmProxyHostId()).block(SHORT_STEP);
        }
    }

    private Leftovers leftoversOf(String container) {
        try {
            return containers.find(container).map(InfrastructureTeardown::leftoversIn)
                    .defaultIfEmpty(Leftovers.NONE).block(SHORT_STEP);
        } catch (RuntimeException e) {
            log.debug("Could not read leftovers of {}: {}", container, e.getMessage());
            return Leftovers.NONE;
        }
    }

    private static Leftovers leftoversIn(ContainerDetails container) {
        return new Leftovers(container.imageId(), container.mounts().stream()
                .filter(mount -> "volume".equals(mount.type()) && mount.name() != null)
                .map(ContainerDetails.Mount::name)
                .filter(name -> ANONYMOUS_VOLUME.matcher(name).matches())
                .toList());
    }

    private static boolean mayHaveContainers(ServiceEntity service) {
        return service.getPortainerStackId() != null || service.getStatus() != ServiceStatus.PENDING;
    }

    private static void step(boolean required, String id, String what, Runnable action) {
        if (required) {
            required(id, what, action);
        } else {
            bestEffort(id, what, action);
        }
    }

    private static void required(String id, String what, Runnable action) {
        try {
            action.run();
        } catch (RuntimeException e) {
            log.error("Teardown of {} stopped, could not {}: {}", id, what, e.getMessage());
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                    "Could not remove the running service from the server, so nothing was deleted from your account. "
                            + "Try again in a few minutes.");
        }
    }

    private static boolean bestEffort(String id, String what, Runnable action) {
        try {
            action.run();
            return true;
        } catch (RuntimeException e) {
            log.warn("Teardown of {}: could not {}: {}", id, what, e.getMessage());
            return false;
        }
    }
}
