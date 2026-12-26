package com.cloudbase.portainer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import reactor.util.retry.Retry;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Stored data on the Docker host: volumes, and the folders services keep their files in. */
@Component
public class VolumeClient {

    private static final Logger log = LoggerFactory.getLogger(VolumeClient.class);

    // Pinned by digest (alpine 3.20): it mounts tenant data, so its image must never change silently.
    static final String WIPE_IMAGE = "alpine";
    static final String WIPE_DIGEST = "sha256:d9e853e87e55526f6b2917df91a2115c36dd7c696a35be12163d44e6e2a4b6bc";
    /** Fails unless the folder is really empty afterwards. */
    private static final String WIPE_SCRIPT = "rm -rf /data/* /data/.[!.]* /data/..?*; test -z \"$(ls -A /data)\"";
    private static final Duration WIPE_CHECK_EVERY = Duration.ofMillis(500);
    private static final int WIPE_CHECKS = 80;

    private final PortainerConnection portainer;
    private final ContainerClient containers;

    public VolumeClient(PortainerConnection portainer, ContainerClient containers) {
        this.portainer = portainer;
        this.containers = containers;
    }

    private static final class StillWiping extends IllegalStateException {
        StillWiping(String path) {
            super("Still deleting " + path + "; it goes on by itself");
        }
    }

    /**
     * Deletes everything in a folder on the host, with a short-lived container, and completes only once the folder is
     * empty. A folder too large to finish in time is reported as an error but keeps being deleted: its container is
     * left to end by itself, and the clean-up job removes it.
     */
    public Mono<Void> wipeFolder(String hostPath) {
        String helper = "cb-wipe-" + UUID.randomUUID().toString().substring(0, 12);
        Map<String, Object> body = Map.of(
                "Image", WIPE_IMAGE + "@" + WIPE_DIGEST,
                "Cmd", List.of("sh", "-c", WIPE_SCRIPT),
                "HostConfig", Map.of("Binds", List.of(hostPath + ":/data")),
                "Labels", Map.of("cloudbase.temp", "volume-wipe"));
        return containers.createAndStart(helper, WIPE_IMAGE, WIPE_DIGEST, body)
                .then(finished(helper, hostPath))
                .flatMap(ended -> containers.remove(helper).onErrorResume(e -> Mono.empty())
                        .then(Integer.valueOf(0).equals(exitCode(ended)) ? Mono.<Void>empty() : Mono.error(
                                new IllegalStateException("Could not empty " + hostPath + " (" + ended.exitDetail() + ")"))))
                .doOnSuccess(done -> log.info("Emptied {}", hostPath))
                .doOnError(e -> log.warn("Emptying {} did not finish: {}", hostPath, e.getMessage()));
    }

    private Mono<ContainerDetails> finished(String helper, String hostPath) {
        return Mono.defer(() -> containers.find(helper))
                .switchIfEmpty(Mono.error(new IllegalStateException("The clean-up container disappeared")))
                .flatMap(details -> details.isRunning() ? Mono.error(new StillWiping(hostPath)) : Mono.just(details))
                .retryWhen(Retry.fixedDelay(WIPE_CHECKS, WIPE_CHECK_EVERY)
                        .filter(StillWiping.class::isInstance)
                        .onRetryExhaustedThrow((spec, signal) -> signal.failure()));
    }

    private static Integer exitCode(ContainerDetails details) {
        return details.state() == null ? null : details.state().exitCode();
    }

    /**
     * Docker refuses while a container uses the volume.
     *
     * @return whether it was removed
     */
    public Mono<Boolean> removeIfUnused(String name) {
        return portainer.http().delete()
                .uri("/api/endpoints/{eid}/docker/volumes/{name}", portainer.endpointId(), name)
                .exchangeToMono(response -> response.releaseBody().thenReturn(response.statusCode().is2xxSuccessful()));
    }

    /** Removes unnamed volumes no container uses; named ones are never touched. */
    public Mono<Void> pruneAnonymous() {
        return portainer.http().post()
                .uri(uri -> uri.path("/api/endpoints/{eid}/docker/volumes/prune")
                        .queryParam("filters", "{filters}")
                        .build(portainer.endpointId(), "{\"all\":[\"false\"]}"))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{}")
                .retrieve()
                .toBodilessEntity()
                .then()
                .doOnError(e -> log.warn("Volume prune failed: {}", e.getMessage()));
    }
}
