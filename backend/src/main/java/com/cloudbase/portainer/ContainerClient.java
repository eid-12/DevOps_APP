package com.cloudbase.portainer;

import com.cloudbase.http.HttpTimeouts;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriBuilder;
import reactor.core.publisher.Mono;
import reactor.util.retry.Retry;

import java.io.InputStream;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;

/** Containers on the Docker host: finding them, reading them and running them. */
@Component
public class ContainerClient {

    private static final Logger log = LoggerFactory.getLogger(ContainerClient.class);
    private static final ParameterizedTypeReference<List<DockerContainer>> CONTAINERS = new ParameterizedTypeReference<>() {
    };
    private static final Pattern SAFE_NAME = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9_.-]{0,127}$");
    private static final int MAX_LOG_LINES = 2000;
    /** States a container passes through on its way to running. */
    private static final int ARCHIVE_BUFFERS = 8;
    private static final Set<String> NOT_YET = Set.of("created", "starting", "restarting");

    private final PortainerConnection portainer;
    private final ImageClient images;

    public ContainerClient(PortainerConnection portainer, ImageClient images) {
        this.portainer = portainer;
        this.images = images;
    }

    private static final class NotRunningYet extends IllegalStateException {
        NotRunningYet(String message) {
            super(message);
        }
    }

    /** Every container on the host, running or not. */
    public Mono<List<DockerContainer>> list() {
        return list(uri -> uri.queryParam("all", "true").build(portainer.endpointId()));
    }

    private Mono<List<DockerContainer>> listNamed(String name) {
        // Docker reads the name filter as a regular expression, so it is anchored and its dots are escaped. The four
        // characters "\\\\" are two in the JSON and one in the expression.
        String filters = "{\"name\":[\"^/" + name.replace(".", "\\\\.") + "$\"]}";
        return list(uri -> uri.queryParam("all", "true").queryParam("filters", "{filters}")
                .build(portainer.endpointId(), filters));
    }

    private Mono<List<DockerContainer>> list(Function<UriBuilder, URI> query) {
        return portainer.http().get()
                .uri(uri -> query.apply(uri.path("/api/endpoints/{eid}/docker/containers/json")))
                .retrieve()
                .bodyToMono(CONTAINERS)
                .doOnError(e -> log.warn("Container list failed: {}", e.getMessage()));
    }

    /**
     * The id of the container with exactly this name; empty when there is none. Asks Docker for that one name instead
     * of listing every tenant's containers on each page load, and still compares it here, so an engine that filters
     * loosely can never hand back another tenant's container.
     */
    public Mono<String> findId(String name) {
        String wanted = DockerContainer.withoutSlash(name);
        Mono<List<DockerContainer>> candidates = SAFE_NAME.matcher(wanted).matches() ? listNamed(wanted) : list();
        return candidates.mapNotNull(found -> found.stream()
                .filter(container -> container.isNamed(wanted))
                .map(DockerContainer::id)
                .findFirst()
                .orElse(null));
    }

    /** By name or id; empty when it does not exist. */
    public Mono<ContainerDetails> find(String nameOrId) {
        return portainer.http().get()
                .uri("/api/endpoints/{eid}/docker/containers/{cid}/json", portainer.endpointId(), nameOrId)
                .exchangeToMono(response -> PortainerConnection.found("container", response, ContainerDetails.class));
    }

    /** A file inside the container, wrapped in a tar archive. Read as it arrives, never held in memory. */
    InputStream archive(String nameOrId, String path) {
        return DataBufferUtils.subscriberInputStream(portainer.http().get()
                .uri(uri -> uri.path("/api/endpoints/{eid}/docker/containers/{cid}/archive")
                        .queryParam("path", "{path}")
                        .build(portainer.endpointId(), nameOrId, path))
                .httpRequest(HttpTimeouts.slow())
                .retrieve()
                .bodyToFlux(DataBuffer.class), ARCHIVE_BUFFERS);
    }

    /** Its last lines, each behind the time Docker received it. */
    public Mono<String> logs(String id, int tail) {
        return portainer.http().get()
                .uri(uri -> uri.path("/api/endpoints/{eid}/docker/containers/{cid}/logs")
                        .queryParam("stdout", "true")
                        .queryParam("stderr", "true")
                        .queryParam("timestamps", "true")
                        .queryParam("tail", Math.max(1, Math.min(tail, MAX_LOG_LINES)))
                        .build(portainer.endpointId(), id))
                .retrieve()
                .bodyToMono(byte[].class)
                .map(DockerStream::decode)
                .doOnError(e -> log.warn("Container logs failed id={}: {}", id, e.getMessage()));
    }

    public Mono<ContainerStats> stats(String id) {
        return portainer.http().get()
                .uri(uri -> uri.path("/api/endpoints/{eid}/docker/containers/{cid}/stats")
                        .queryParam("stream", "false")
                        .build(portainer.endpointId(), id))
                .retrieve()
                .bodyToMono(ContainerStats.class)
                .doOnError(e -> log.warn("Container stats failed id={}: {}", id, e.getMessage()));
    }

    /** Runs one shell command in a running container and returns all it printed. */
    public Mono<String> exec(String id, String command) {
        return find(id)
                .switchIfEmpty(Mono.error(new IllegalStateException("Container is gone")))
                .flatMap(details -> "running".equalsIgnoreCase(details.status()) ? createExec(id, command)
                        : Mono.error(new IllegalStateException("Container is " + details.status()
                                + "; commands only run while it is running")))
                .flatMap(this::startExec)
                .doOnError(e -> log.warn("Container exec failed id={}: {}", id, e.getMessage()));
    }

    private Mono<String> createExec(String id, String command) {
        return portainer.http().post()
                .uri("/api/endpoints/{eid}/docker/containers/{cid}/exec", portainer.endpointId(), id)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("AttachStdin", false, "AttachStdout", true, "AttachStderr", true, "Tty", false,
                        "Cmd", List.of("sh", "-c", command)))
                .retrieve()
                .onStatus(status -> status.value() == 409, response -> Mono.error(new IllegalStateException(
                        "Container refused exec (409). It may be paused or still starting - wait and retry.")))
                .bodyToMono(Created.class)
                .map(Created::id);
    }

    private Mono<String> startExec(String execId) {
        return portainer.http().post()
                .uri("/api/endpoints/{eid}/docker/exec/{execId}/start", portainer.endpointId(), execId)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("Detach", false, "Tty", false))
                .retrieve()
                .bodyToMono(byte[].class)
                .defaultIfEmpty(new byte[0])
                .map(DockerStream::decode);
    }

    /**
     * Creates the container and starts it, pulling its public image only when the host does not have it: platform
     * probes run often and must not wait for the registry.
     */
    public Mono<Void> createAndStart(String name, String image, String tag, Map<String, Object> body) {
        return create(name, image, tag, body).then(Mono.defer(() -> start(name)));
    }

    /** {@link #createAndStart} without the start. */
    Mono<Void> create(String name, String image, String tag, Map<String, Object> body) {
        Mono<Integer> create = Mono.defer(() -> portainer.http().post()
                .uri(uri -> uri.path("/api/endpoints/{eid}/docker/containers/create")
                        .queryParam("name", name)
                        .build(portainer.endpointId()))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchangeToMono(response -> response.releaseBody().thenReturn(response.statusCode().value())));
        return create.flatMap(status -> status == 404 ? images.pull(image, tag).then(create) : Mono.just(status))
                .flatMap(status -> status >= 200 && status < 300 ? Mono.<Void>empty()
                        : Mono.error(new IllegalStateException("Container create " + name + " HTTP " + status)));
    }

    /**
     * Creates and starts a tenant container.
     *
     * @param refresh pull its image first, for a tag that may have moved since the host last saw it
     */
    public Mono<Void> createFresh(String name, Map<String, Object> body, boolean refresh) {
        ImageName image = ImageName.parse(String.valueOf(body.get("Image")));
        return (refresh ? images.pull(image.name(), image.tag()) : Mono.<Void>empty())
                .then(createAndStart(name, image.name(), image.tag(), body));
    }

    /** An image reference in the two parts Docker's pull takes; a digest goes where the tag would. */
    record ImageName(String name, String tag) {
        static ImageName parse(String reference) {
            int digest = reference.indexOf('@');
            String named = digest < 0 ? reference : reference.substring(0, digest);
            int colon = named.lastIndexOf(':');
            boolean tagged = colon > named.lastIndexOf('/');
            String name = tagged ? named.substring(0, colon) : named;
            if (digest >= 0) {
                return new ImageName(name, reference.substring(digest + 1));
            }
            return new ImageName(name, tagged ? named.substring(colon + 1) : "latest");
        }
    }

    /**
     * Completes when the container runs. A stack is created successfully even when its container ends at once (a bad
     * image, a crash), so this keeps looking while it is still starting and fails with the reason when it is not.
     */
    public Mono<Void> waitUntilRunning(String name, int attempts, long delayMs) {
        return Mono.defer(() -> findId(name).flatMap(this::find)
                        .switchIfEmpty(Mono.error(new NotRunningYet(
                                "Container '" + name + "' was not created after stack deploy")))
                        .flatMap(ContainerClient::requireRunning))
                .retryWhen(Retry.fixedDelay(Math.max(0, attempts - 1), Duration.ofMillis(delayMs))
                        .filter(NotRunningYet.class::isInstance)
                        .onRetryExhaustedThrow((spec, signal) -> signal.failure()));
    }

    private static Mono<Void> requireRunning(ContainerDetails details) {
        String status = details.status();
        if ("running".equalsIgnoreCase(status)) {
            return Mono.empty();
        }
        String why = details.exitDetail();
        String message = "Container is " + status + (why.isEmpty() ? "" : " (" + why + ")");
        return Mono.error(NOT_YET.contains(status) ? new NotRunningYet(message) : new IllegalStateException(message));
    }

    public Mono<Void> start(String nameOrId) {
        return command("start", nameOrId);
    }

    public Mono<Void> stop(String nameOrId) {
        return command("stop", nameOrId);
    }

    public Mono<Void> restart(String nameOrId) {
        return command("restart", nameOrId);
    }

    private Mono<Void> command(String action, String nameOrId) {
        return portainer.http().post()
                .uri("/api/endpoints/{eid}/docker/containers/{cid}/{action}", portainer.endpointId(), nameOrId, action)
                .contentType(MediaType.APPLICATION_JSON)
                // An explicit body: without one the request goes out chunked, which Docker rejects (400, "non-empty request body").
                .bodyValue("{}")
                .retrieve()
                .toBodilessEntity()
                .then()
                .doOnError(e -> log.warn("Container {} failed id={}: {}", action, nameOrId, e.getMessage()));
    }

    /**
     * Removes it, running or not, with its unnamed volumes. One that is already gone is fine; any other failure
     * propagates, so a delete can stop.
     */
    public Mono<Void> remove(String nameOrId) {
        return portainer.http().delete()
                .uri(uri -> uri.path("/api/endpoints/{eid}/docker/containers/{cid}")
                        .queryParam("force", "true")
                        .queryParam("v", "true")
                        .build(portainer.endpointId(), nameOrId))
                .exchangeToMono(response -> PortainerConnection.removed("container", response))
                .doOnError(e -> log.warn("Container remove failed id={}: {}", nameOrId, e.getMessage()));
    }
}
