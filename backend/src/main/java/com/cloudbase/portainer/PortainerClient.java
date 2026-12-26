package com.cloudbase.portainer;

import com.cloudbase.http.HttpTimeouts;
import com.cloudbase.service.PlatformSettingsService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Portainer HTTP API client - stack create / update / remove for CloudBase deploys.
 */
@Component
public class PortainerClient {

    private static final Logger log = LoggerFactory.getLogger(PortainerClient.class);
    private static final ParameterizedTypeReference<Map<String, Object>> MAP_TYPE =
            new ParameterizedTypeReference<>() {};
    private static final ParameterizedTypeReference<List<Map<String, Object>>> LIST_MAP_TYPE =
            new ParameterizedTypeReference<>() {};

    private final WebClient.Builder webClientBuilder;
    private final PlatformSettingsService settings;
    private volatile WebClient webClient;
    private volatile int endpointId;

    public PortainerClient(
            PlatformSettingsService settings,
            WebClient.Builder webClientBuilder
    ) {
        this.settings = settings;
        this.webClientBuilder = webClientBuilder;
        reloadFromSettings();
        settings.addChangeListener(this::reloadFromSettings);
    }

    public void reloadFromSettings() {
        String url = settings.get(PlatformSettingsService.PORTAINER_URL);
        String apiKey = settings.get(PlatformSettingsService.PORTAINER_API_KEY);
        this.endpointId = settings.getInt(PlatformSettingsService.PORTAINER_ENDPOINT_ID, 1);
        // Clone so repeated reloads do not accumulate defaultHeader on the shared builder.
        this.webClient = webClientBuilder.clone()
                .baseUrl(url == null || url.isBlank() ? "http://localhost:9000" : url)
                .defaultHeader("X-API-Key", apiKey == null ? "" : apiKey)
                .defaultHeaders(h -> settings.cloudflareAccessHeaders().forEach(h::set))
                .build();
        log.info("Portainer client reloaded (endpointId={})", this.endpointId);
    }

    public int getEndpointId() {
        return endpointId;
    }

    public Mono<Map<String, Object>> getStatus() {
        return webClient.get()
                .uri("/api/status")
                .retrieve()
                .bodyToMono(MAP_TYPE)
                .doOnError(e -> log.warn("Portainer status check failed: {}", e.getMessage()));
    }

    /** Endpoint details including Snapshots (CPU / RAM / container counts). */
    public Mono<Map<String, Object>> getEndpoint() {
        return webClient.get()
                .uri("/api/endpoints/{id}", endpointId)
                .retrieve()
                .bodyToMono(MAP_TYPE)
                .doOnError(e -> log.warn("Portainer endpoint fetch failed: {}", e.getMessage()));
    }

    public Mono<List<Map<String, Object>>> listStacks() {
        return webClient.get()
                .uri("/api/stacks")
                .retrieve()
                .bodyToMono(LIST_MAP_TYPE)
                .doOnError(e -> log.warn("Portainer list stacks failed: {}", e.getMessage()));
    }

    public Mono<Map<String, Object>> findStackByName(String stackName) {
        return listStacks()
                .mapNotNull(stacks -> stacks.stream()
                        .filter(s -> stackName.equalsIgnoreCase(String.valueOf(s.get("Name"))))
                        .filter(s -> Objects.equals(asInt(s.get("EndpointId")), endpointId))
                        .findFirst()
                        .orElse(null));
    }

    /**
     * Create or update a standalone Compose stack, applying Portainer-level env vars
     * (injected into compose ${VAR} placeholders and visible in the Stack env UI).
     */
    public Mono<Map<String, Object>> upsertStack(
            String stackName,
            String composeContent,
            List<Map<String, String>> env,
            Integer existingStackId,
            boolean pullImage
    ) {
        Mono<Map<String, Object>> byName = Mono.defer(() -> upsertStackByName(stackName, composeContent, env, pullImage));
        if (existingStackId == null) {
            return byName;
        }
        // A stack someone removed in Portainer is simply created again.
        return updateStack(existingStackId, composeContent, env, pullImage)
                .onErrorResume(StackException.class, e -> e.status == 404 ? byName : Mono.error(e));
    }

    /** Portainer's own explanation of a failed stack call; it says, for example, which image is missing. */
    private static final class StackException extends IllegalStateException {
        private final int status;

        StackException(String action, int status, String detail) {
            super("Portainer stack " + action + " failed (" + status + "): " + detail);
            this.status = status;
        }
    }

    private static Mono<Throwable> stackError(String action, ClientResponse response) {
        return response.bodyToMono(String.class).defaultIfEmpty(response.statusCode().toString())
                .map(body -> new StackException(action, response.statusCode().value(), truncate(body)));
    }

    private Mono<Map<String, Object>> upsertStackByName(String stackName, String composeContent,
                                                        List<Map<String, String>> env, boolean pullImage) {
        return findStackByName(stackName)
                .flatMap(found -> {
                    if (found != null && found.get("Id") != null) {
                        return updateStack(asInt(found.get("Id")), composeContent, env, pullImage);
                    }
                    return createStack(stackName, composeContent, env);
                })
                .switchIfEmpty(Mono.defer(() -> createStack(stackName, composeContent, env)));
    }

    public Mono<Map<String, Object>> createStack(
            String stackName,
            String composeContent,
            List<Map<String, String>> env
    ) {
        Map<String, Object> body = new HashMap<>();
        body.put("name", stackName);
        body.put("stackFileContent", composeContent);
        body.put("endpointId", endpointId);
        if (env != null && !env.isEmpty()) {
            body.put("env", env);
        }

        return webClient.post()
                .uri(uriBuilder -> uriBuilder
                        .path("/api/stacks/create/standalone/string")
                        .queryParam("endpointId", endpointId)
                        .build())
                .contentType(MediaType.APPLICATION_JSON)
                .httpRequest(HttpTimeouts.slow())
                .bodyValue(body)
                .retrieve()
                .onStatus(s -> s.isError(), resp -> stackError("create", resp))
                .bodyToMono(MAP_TYPE)
                .doOnSuccess(r -> log.info("Created Portainer stack {}", stackName));
    }

    private static String truncate(String s) {
        if (s == null) return "";
        String t = s.replaceAll("\\s+", " ").trim();
        return t.length() > 400 ? t.substring(0, 400) + "…" : t;
    }

    public Mono<Map<String, Object>> updateStack(
            int stackId,
            String composeContent,
            List<Map<String, String>> env,
            boolean pullImage
    ) {
        Map<String, Object> body = new HashMap<>();
        body.put("stackFileContent", composeContent);
        body.put("prune", true);
        body.put("pullImage", pullImage);
        if (env != null) {
            body.put("env", env);
        }

        return webClient.put()
                .uri(uriBuilder -> uriBuilder
                        .path("/api/stacks/{id}")
                        .queryParam("endpointId", endpointId)
                        .build(stackId))
                .contentType(MediaType.APPLICATION_JSON)
                .httpRequest(HttpTimeouts.slow())
                .bodyValue(body)
                .retrieve()
                .onStatus(s -> s.isError(), resp -> stackError("update", resp))
                .bodyToMono(MAP_TYPE)
                .doOnSuccess(r -> log.info("Updated Portainer stack id={}", stackId))
                .doOnError(e -> log.error("Stack update failed for id {}: {}", stackId, e.getMessage()));
    }

    public Mono<Void> removeStack(int stackId) {
        return webClient.delete()
                .uri(uriBuilder -> uriBuilder
                        .path("/api/stacks/{id}")
                        .queryParam("endpointId", endpointId)
                        .build(stackId))
                .exchangeToMono(resp -> {
                    int code = resp.statusCode().value();
                    if (code == 404 || resp.statusCode().is2xxSuccessful()) {
                        return resp.releaseBody().then();
                    }
                    return resp.bodyToMono(String.class).defaultIfEmpty("").flatMap(body ->
                            Mono.error(new IllegalStateException(
                                    "Portainer stack remove HTTP " + code + ": " + body)));
                })
                .doOnError(e -> log.error("Stack removal failed for id {}: {}", stackId, e.getMessage()));
    }

    /**
     * Remove stack by name. Empty if no stack exists.
     * Propagates Portainer/API failures (does not swallow) so delete can abort.
     */
    public Mono<Void> removeStackByName(String stackName) {
        if (stackName == null || stackName.isBlank()) {
            return Mono.empty();
        }
        return findStackByName(stackName)
                .flatMap(found -> {
                    Integer id = asInt(found.get("Id"));
                    if (id == null) {
                        return Mono.empty();
                    }
                    return removeStack(id);
                });
    }

    // ── Housekeeping: images and volumes CloudBase pulled or created ─────────────────────────────────────

    /** Images on the endpoint (Docker /images/json). */
    public Mono<List<Map<String, Object>>> listImages() {
        return webClient.get()
                .uri("/api/endpoints/{eid}/docker/images/json", endpointId)
                .retrieve()
                .bodyToMono(LIST_MAP_TYPE)
                .doOnError(e -> log.warn("Image list failed: {}", e.getMessage()));
    }

    /**
     * Remove an image only if nothing uses it: never forced, so Docker itself refuses (409) while any container,
     * running or stopped, still references it. Returns true when removed; in-use or already-gone images are false.
     */
    public Mono<Boolean> removeImageIfUnused(String imageIdOrRef) {
        if (imageIdOrRef == null || imageIdOrRef.isBlank()) {
            return Mono.just(false);
        }
        return webClient.delete()
                .uri(b -> b.path("/api/endpoints/{eid}/docker/images/{name}")
                        .queryParam("force", "false")
                        .build(endpointId, imageIdOrRef))
                .exchangeToMono(resp -> resp.releaseBody().thenReturn(resp.statusCode().is2xxSuccessful()))
                .onErrorResume(e -> {
                    log.debug("Image remove skipped {}: {}", imageIdOrRef, e.getMessage());
                    return Mono.just(false);
                });
    }

    /** Remove untagged (dangling) images no container uses, e.g. what re-pulling a moving tag leaves behind. */
    public Mono<Void> pruneDanglingImages() {
        return webClient.post()
                .uri(b -> b.path("/api/endpoints/{eid}/docker/images/prune")
                        .queryParam("filters", "{filters}")
                        .build(endpointId, "{\"dangling\":[\"true\"]}"))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{}")
                .retrieve()
                .bodyToMono(byte[].class)
                .then()
                .doOnError(e -> log.warn("Dangling image prune failed: {}", e.getMessage()));
    }

    /** Remove anonymous volumes no container uses (named volumes are never touched: all=false). */
    public Mono<Void> pruneAnonymousVolumes() {
        return webClient.post()
                .uri(b -> b.path("/api/endpoints/{eid}/docker/volumes/prune")
                        .queryParam("filters", "{filters}")
                        .build(endpointId, "{\"all\":[\"false\"]}"))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{}")
                .retrieve()
                .bodyToMono(byte[].class)
                .then()
                .doOnError(e -> log.warn("Volume prune failed: {}", e.getMessage()));
    }

    /** Remove one volume if unused (Docker refuses while a container uses it). */
    public Mono<Boolean> removeVolumeIfUnused(String name) {
        if (name == null || name.isBlank()) {
            return Mono.just(false);
        }
        return webClient.delete()
                .uri("/api/endpoints/{eid}/docker/volumes/{name}", endpointId, name)
                .exchangeToMono(resp -> resp.releaseBody().thenReturn(resp.statusCode().is2xxSuccessful()))
                .onErrorResume(e -> Mono.just(false));
    }

    /** Force-remove a container (running or stopped). 404 = already gone. */
    public Mono<Void> forceRemoveContainer(String containerId) {
        if (containerId == null || containerId.isBlank()) {
            return Mono.empty();
        }
        return webClient.delete()
                .uri(uriBuilder -> uriBuilder
                        .path("/api/endpoints/{eid}/docker/containers/{cid}")
                        .queryParam("force", "true")
                        .queryParam("v", "true")
                        .build(endpointId, containerId))
                .exchangeToMono(resp -> {
                    int code = resp.statusCode().value();
                    if (code == 404 || resp.statusCode().is2xxSuccessful()) {
                        return resp.releaseBody().then();
                    }
                    return resp.bodyToMono(String.class).defaultIfEmpty("").flatMap(body ->
                            Mono.error(new IllegalStateException(
                                    "Portainer container remove HTTP " + code + ": " + body)));
                })
                .doOnError(e -> log.warn("Force remove container {} failed: {}", containerId, e.getMessage()));
    }

    /**
     * Force-remove by name. Missing container is OK.
     * List/API failures propagate so callers can refuse delete.
     */
    public Mono<Void> forceRemoveContainerByName(String containerName) {
        if (containerName == null || containerName.isBlank()) {
            return Mono.empty();
        }
        return findContainerIdByName(containerName)
                .flatMap(this::forceRemoveContainer);
    }

    /** @deprecated prefer {@link #removeStack(int)} */
    public Mono<Void> removeStack(int stackId, int ignoredEndpointId) {
        return removeStack(stackId);
    }

    public Mono<Object[]> getContainers() {
        return webClient.get()
                .uri("/api/endpoints/{id}/docker/containers/json?all=true", endpointId)
                .retrieve()
                .bodyToMono(Object[].class)
                .doOnError(e -> log.warn("Container list failed: {}", e.getMessage()));
    }

    private static final java.util.regex.Pattern SAFE_CONTAINER_NAME = java.util.regex.Pattern.compile("^[A-Za-z0-9][A-Za-z0-9_.-]{0,127}$");

    /** Containers whose name is exactly {@code name} (Docker's name filter is a regex; it is anchored here). */
    Mono<Object[]> getContainersNamed(String name) {
        // JSON-in-Java: "\\\\." is the two characters \\ in JSON, i.e. the regex \. (a literal dot).
        String filters = "{\"name\":[\"^/" + name.replace(".", "\\\\.") + "$\"]}";
        return webClient.get()
                .uri(b -> b.path("/api/endpoints/{eid}/docker/containers/json")
                        .queryParam("all", "true")
                        .queryParam("filters", "{filters}")
                        .build(endpointId, filters))
                .retrieve()
                .bodyToMono(Object[].class)
                .doOnError(e -> log.warn("Container lookup failed name={}: {}", name, e.getMessage()));
    }

    /** @deprecated prefer {@link #getContainers()} */
    public Mono<Object[]> getContainers(int ignoredEndpointId) {
        return getContainers();
    }

    /**
     * Resolve Docker container id by exact container name (with or without leading slash).
     */
    @SuppressWarnings("unchecked")
    public Mono<String> findContainerIdByName(String containerName) {
        if (containerName == null || containerName.isBlank()) {
            return Mono.empty();
        }
        String want = containerName.startsWith("/") ? containerName.substring(1) : containerName;
        // Ask Docker for this one name instead of listing every tenant's containers on each page load or poll.
        // The exact-name loop below still decides, so a looser filter on the engine side can never pick another.
        Mono<Object[]> candidates = SAFE_CONTAINER_NAME.matcher(want).matches()
                ? getContainersNamed(want)
                : getContainers();
        return candidates.flatMap(arr -> {
            if (arr == null) return Mono.empty();
            for (Object o : arr) {
                if (!(o instanceof Map<?, ?> m)) continue;
                Object namesObj = m.get("Names");
                boolean match = false;
                if (namesObj instanceof List<?> names) {
                    for (Object n : names) {
                        String name = String.valueOf(n);
                        if (name.startsWith("/")) name = name.substring(1);
                        if (want.equalsIgnoreCase(name)) {
                            match = true;
                            break;
                        }
                    }
                } else if (namesObj != null) {
                    String name = String.valueOf(namesObj);
                    if (name.startsWith("/")) name = name.substring(1);
                    match = want.equalsIgnoreCase(name);
                }
                if (match && m.get("Id") != null) {
                    return Mono.just(String.valueOf(m.get("Id")));
                }
            }
            return Mono.empty();
        });
    }

    public Mono<String> getContainerLogs(String containerId, int tail) {
        int t = Math.max(1, Math.min(tail, 2000));
        return webClient.get()
                .uri(uriBuilder -> uriBuilder
                        .path("/api/endpoints/{eid}/docker/containers/{cid}/logs")
                        .queryParam("stdout", "true")
                        .queryParam("stderr", "true")
                        .queryParam("timestamps", "true")
                        .queryParam("tail", t)
                        .build(endpointId, containerId))
                .retrieve()
                .bodyToMono(byte[].class)
                .map(this::decodeDockerLogStream)
                .doOnError(e -> log.warn("Container logs failed id={}: {}", containerId, e.getMessage()));
    }

    /**
     * Pull {@code image:tag} onto the endpoint with a one-off registry credential passed in the
     * {@code X-Registry-Auth} header (never stored in Portainer). Docker reports pull failures inside the
     * 200 response stream, so the stream is checked for an error line.
     */
    public Mono<Void> pullImageWithAuth(String image, String tag, String username, String token, String serverAddress) {
        String auth = Base64.getUrlEncoder().encodeToString(
                ("{\"username\":" + jsonString(username) + ",\"password\":" + jsonString(token)
                        + ",\"serveraddress\":" + jsonString(serverAddress) + "}").getBytes(StandardCharsets.UTF_8));
        return webClient.post()
                .uri(b -> b.path("/api/endpoints/{eid}/docker/images/create")
                        .queryParam("fromImage", image)
                        .queryParam("tag", tag)
                        .build(endpointId))
                .header("X-Registry-Auth", auth)
                .httpRequest(HttpTimeouts.slow())
                .retrieve()
                .bodyToMono(String.class)
                .defaultIfEmpty("")
                .flatMap(body -> {
                    String error = pullStreamError(body);
                    return error == null ? Mono.<Void>empty() : Mono.error(new IllegalStateException(error));
                });
    }

    /** First error message in a Docker image-pull JSON stream, or null when the pull succeeded. */
    static String pullStreamError(String body) {
        boolean completed = false;
        for (String line : body.split("\n")) {
            if (line.isBlank()) {
                continue;
            }
            try {
                var node = PULL_STREAM_JSON.readTree(line);
                if (node.hasNonNull("error")) {
                    return node.get("error").asText();
                }
                if (node.path("errorDetail").hasNonNull("message")) {
                    return node.path("errorDetail").path("message").asText();
                }
                String status = node.path("status").asText("");
                completed |= status.startsWith("Status: Downloaded newer image for ")
                        || status.startsWith("Status: Image is up to date for ");
            } catch (Exception notJson) {
                return "image pull failed (unreadable response)";
            }
        }
        return completed ? null : "image pull failed (completion not confirmed)";
    }

    private static final com.fasterxml.jackson.databind.ObjectMapper PULL_STREAM_JSON =
            new com.fasterxml.jackson.databind.ObjectMapper();

    /** True when Portainer holds a registry credential for this host (it could be used for other tenants' pulls). */
    public Mono<Boolean> hasRegistryFor(String host) {
        return webClient.get()
                .uri("/api/registries")
                .retrieve()
                .bodyToMono(LIST_MAP_TYPE)
                .map(list -> list.stream().anyMatch(r -> String.valueOf(r.get("URL")).toLowerCase(Locale.ROOT).contains(host)));
    }

    private static String jsonString(String value) {
        StringBuilder sb = new StringBuilder("\"");
        for (char c : (value == null ? "" : value).toCharArray()) {
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.append('"').toString();
    }

    /**
     * One-shot non-TTY exec. Returns combined stdout/stderr text.
     */
    public Mono<String> exec(String containerId, String command) {
        String cmd = command == null ? "" : command.trim();
        if (cmd.isBlank()) {
            return Mono.just("");
        }

        return inspectContainer(containerId).flatMap(inspect -> {
            String state = containerState(inspect);
            if (!"running".equalsIgnoreCase(state)) {
                return Mono.error(new IllegalStateException(
                        "Container is " + state + " - Console only works while the container is running. "
                                + "Check Logs / Redeploy if it is restarting."));
            }

            Map<String, Object> createBody = new HashMap<>();
            createBody.put("AttachStdin", false);
            createBody.put("AttachStdout", true);
            createBody.put("AttachStderr", true);
            createBody.put("Tty", false);
            createBody.put("Cmd", List.of("sh", "-c", cmd));

            return webClient.post()
                    .uri("/api/endpoints/{eid}/docker/containers/{cid}/exec", endpointId, containerId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(createBody)
                    .retrieve()
                    .onStatus(status -> status.value() == 409, resp -> Mono.error(new IllegalStateException(
                            "Container refused exec (409). It may be paused or still starting - wait and retry.")))
                    .bodyToMono(MAP_TYPE)
                    .flatMap(created -> {
                        Object id = created.get("Id");
                        if (id == null) {
                            return Mono.error(new IllegalStateException("Exec create returned no Id"));
                        }
                        Map<String, Object> startBody = Map.of("Detach", false, "Tty", false);
                        return webClient.post()
                                .uri("/api/endpoints/{eid}/docker/exec/{execId}/start", endpointId, String.valueOf(id))
                                .contentType(MediaType.APPLICATION_JSON)
                                .bodyValue(startBody)
                                .retrieve()
                                .bodyToMono(byte[].class)
                                .defaultIfEmpty(new byte[0])
                                .map(this::decodeDockerLogStream);
                    });
        }).doOnError(e -> log.warn("Container exec failed id={}: {}", containerId, e.getMessage()));
    }

    @SuppressWarnings("unchecked")
    public Mono<Map<String, Object>> inspectContainer(String containerId) {
        return webClient.get()
                .uri("/api/endpoints/{eid}/docker/containers/{cid}/json", endpointId, containerId)
                .retrieve()
                .bodyToMono(MAP_TYPE)
                .doOnError(e -> log.warn("Container inspect failed id={}: {}", containerId, e.getMessage()));
    }

    /**
     * Poll until the named container is running, or error with a clear reason.
     * Stack create can succeed while the container exits immediately (bad image/port/crash).
     */
    public Mono<Map<String, Object>> waitUntilRunning(String containerName, int attempts, long delayMs) {
        int max = Math.max(1, attempts);
        long delay = Math.max(200, delayMs);
        return Mono.defer(() -> findContainerIdByName(containerName)
                        .switchIfEmpty(Mono.error(new IllegalStateException(
                                "Container '" + containerName + "' was not created after stack deploy")))
                        .flatMap(this::inspectContainer)
                        .flatMap(inspect -> {
                            String state = containerState(inspect);
                            if ("running".equalsIgnoreCase(state)) {
                                return Mono.just(inspect);
                            }
                            String detail = exitDetail(inspect);
                            return Mono.error(new IllegalStateException(
                                    "Container is " + state + (detail.isBlank() ? "" : " (" + detail + ")")));
                        }))
                .retryWhen(reactor.util.retry.Retry.fixedDelay(max - 1L, java.time.Duration.ofMillis(delay))
                        .filter(err -> {
                            String msg = err.getMessage() == null ? "" : err.getMessage();
                            // Keep retrying while Docker is still creating / starting
                            return msg.contains("was not created")
                                    || msg.contains("is created")
                                    || msg.contains("is starting")
                                    || msg.contains("is restarting");
                        })
                        .onRetryExhaustedThrow((spec, signal) -> signal.failure()));
    }

    @SuppressWarnings("unchecked")
    private static String exitDetail(Map<String, Object> inspect) {
        if (inspect == null) return "";
        Object stateObj = inspect.get("State");
        if (!(stateObj instanceof Map<?, ?> state)) return "";
        Object exit = state.get("ExitCode");
        Object err = state.get("Error");
        StringBuilder sb = new StringBuilder();
        if (exit != null) sb.append("exit=").append(exit);
        if (err != null && !String.valueOf(err).isBlank()) {
            if (!sb.isEmpty()) sb.append(", ");
            sb.append(err);
        }
        return sb.toString();
    }

    @SuppressWarnings("unchecked")
    public static String containerState(Map<String, Object> inspect) {
        if (inspect == null) return "unknown";
        Object stateObj = inspect.get("State");
        if (stateObj instanceof Map<?, ?> state) {
            Object status = state.get("Status");
            if (status != null) return String.valueOf(status);
        }
        return "unknown";
    }

    static final String WIPE_IMAGE = "alpine";
    static final String WIPE_DIGEST = "sha256:d9e853e87e55526f6b2917df91a2115c36dd7c696a35be12163d44e6e2a4b6bc";

    /**
     * Wipe bind-mount data for a path on the Docker host (used to recover crash-looping DBs).
     */
    public Mono<Void> wipeBindMount(String hostPath) {
        if (hostPath == null || hostPath.isBlank()) {
            return Mono.empty();
        }
        Map<String, Object> body = new HashMap<>();
        // Pinned by digest (alpine 3.20): this helper mounts tenant data on the host, so its image must not change silently.
        body.put("Image", WIPE_IMAGE + "@" + WIPE_DIGEST);
        body.put("Cmd", List.of("sh", "-c", "rm -rf /data/* /data/.[!.]* /data/..?* ; ls -la /data || true"));
        body.put("HostConfig", Map.of("Binds", List.of(hostPath + ":/data")));
        body.put("Labels", Map.of("cloudbase.temp", "volume-wipe"));

        // Pull first (a no-op when present): a digest-pinned image is not satisfied by an older local alpine:3.20.
        Mono<Void> pull = webClient.post()
                .uri(b -> b.path("/api/endpoints/{eid}/docker/images/create")
                        .queryParam("fromImage", WIPE_IMAGE).queryParam("tag", WIPE_DIGEST).build(endpointId))
                .httpRequest(HttpTimeouts.slow())
                .retrieve()
                .bodyToMono(byte[].class)
                .then()
                .onErrorResume(e -> {
                    log.warn("Pulling the volume-wipe image failed: {}", e.getMessage());
                    return Mono.empty();
                });
        return pull.then(webClient.post()
                .uri(uriBuilder -> uriBuilder
                        .path("/api/endpoints/{eid}/docker/containers/create")
                        .queryParam("name", "cb-wipe-" + System.currentTimeMillis())
                        .build(endpointId))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .retrieve()
                .bodyToMono(MAP_TYPE)
                .flatMap(created -> {
                    String id = String.valueOf(created.get("Id"));
                    return webClient.post()
                            .uri("/api/endpoints/{eid}/docker/containers/{cid}/start", endpointId, id)
                            .contentType(MediaType.APPLICATION_JSON)
                            // Explicit body: a bodiless POST goes out chunked, which Docker rejects ("non-empty request body", 400).
                            .bodyValue("{}")
                            .retrieve()
                            .bodyToMono(Void.class)
                            .then(Mono.delay(java.time.Duration.ofSeconds(2)))
                            .then(webClient.delete()
                                    .uri(uriBuilder -> uriBuilder
                                            .path("/api/endpoints/{eid}/docker/containers/{cid}")
                                            .queryParam("force", "true")
                                            .build(endpointId, id))
                                    .retrieve()
                                    .bodyToMono(Void.class)
                                    .onErrorResume(e -> Mono.empty()));
                })
                .doOnSuccess(v -> log.info("Wiped bind mount {}", hostPath))
                .doOnError(e -> log.warn("Wipe bind mount {} failed: {}", hostPath, e.getMessage()))
                .then());
    }

    /** Network inspect by name; empty when it does not exist. */
    public Mono<Map<String, Object>> findNetwork(String networkName) {
        return webClient.get()
                .uri("/api/endpoints/{eid}/docker/networks/{name}", endpointId, networkName)
                .exchangeToMono(resp -> resp.statusCode().value() == 404
                        ? resp.releaseBody().then(Mono.<Map<String, Object>>empty())
                        : resp.statusCode().is2xxSuccessful()
                        ? resp.bodyToMono(MAP_TYPE)
                        : resp.releaseBody().then(Mono.error(new IllegalStateException(
                                "Portainer network inspect HTTP " + resp.statusCode().value()))));
    }

    /** Create a bridge network if missing, then return its inspect document. */
    public Mono<Map<String, Object>> ensureNetwork(String networkName, Map<String, String> labels) {
        return findNetwork(networkName).switchIfEmpty(webClient.post()
                .uri("/api/endpoints/{eid}/docker/networks/create", endpointId)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("Name", networkName, "Driver", "bridge", "CheckDuplicate", true, "Labels", labels))
                .retrieve()
                .bodyToMono(MAP_TYPE)
                .then(Mono.defer(() -> findNetwork(networkName))));
    }

    /**
     * Join {@code container} to the network unless it is already a member, never as its gateway network (so a
     * container's published ports and default route stay on the network it was started on).
     */
    public Mono<Void> connectIfMissing(String networkName, Map<String, Object> network, String container) {
        if (networkMembers(network).contains(container)) {
            return Mono.empty();
        }
        return webClient.post()
                .uri("/api/endpoints/{eid}/docker/networks/{name}/connect", endpointId, networkName)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("Container", container, "EndpointConfig", Map.of("GwPriority", -100)))
                .retrieve()
                .toBodilessEntity()
                .then();
    }

    /** Container inspect by name; empty when it does not exist. */
    public Mono<Map<String, Object>> findContainer(String name) {
        return webClient.get()
                .uri("/api/endpoints/{eid}/docker/containers/{cid}/json", endpointId, name)
                .exchangeToMono(resp -> resp.statusCode().value() == 404
                        ? resp.releaseBody().then(Mono.<Map<String, Object>>empty())
                        : resp.statusCode().is2xxSuccessful()
                        ? resp.bodyToMono(MAP_TYPE)
                        : resp.releaseBody().then(Mono.error(new IllegalStateException(
                                "Portainer container inspect HTTP " + resp.statusCode().value()))));
    }

    /**
     * Create the named container from {@code body} and start it, pulling the public image (no credentials) only when
     * the engine does not have it: platform probes run often and must not wait on the registry.
     */
    public Mono<Void> createAndStart(String name, String image, String tag, Map<String, Object> body) {
        Mono<Integer> create = Mono.defer(() -> webClient.post()
                .uri(b -> b.path("/api/endpoints/{eid}/docker/containers/create").queryParam("name", name).build(endpointId))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchangeToMono(resp -> resp.releaseBody().thenReturn(resp.statusCode().value())));
        Mono<Void> pull = webClient.post()
                .uri(b -> b.path("/api/endpoints/{eid}/docker/images/create")
                        .queryParam("fromImage", image).queryParam("tag", tag).build(endpointId))
                .httpRequest(HttpTimeouts.slow())
                .retrieve()
                .bodyToMono(byte[].class)
                .then();
        return create.flatMap(code -> code == 404 ? pull.then(create) : Mono.just(code))
                .flatMap(code -> code >= 200 && code < 300 ? Mono.<Void>empty()
                        : Mono.error(new IllegalStateException("Container create " + name + " HTTP " + code)))
                .then(Mono.defer(() -> startContainer(name)));
    }

    public Mono<Void> removeContainer(String name) {
        return webClient.delete()
                .uri(b -> b.path("/api/endpoints/{eid}/docker/containers/{cid}").queryParam("force", "true").build(endpointId, name))
                .exchangeToMono(resp -> resp.releaseBody());
    }

    /** Upper bound for preparing a project network, so a stalled Portainer call fails the deploy visibly. */
    static final java.time.Duration NETWORK_PREPARE_TIMEOUT = java.time.Duration.ofSeconds(30);
    java.time.Duration networkPrepareTimeout = NETWORK_PREPARE_TIMEOUT;

    /**
     * Make sure a project's network exists and holds nothing except that project's tenant containers
     * ({@code cb-*}) and the reverse proxy. Apps and databases of one project share it; other projects, the
     * platform database, the API and Portainer are never on it. With {@code connectProxy}, the proxy is joined so
     * it can route to the project's apps. Fails closed on any other member and within a bounded time.
     */
    public Mono<Void> ensureProjectNetwork(String networkName, String ingressContainer, boolean connectProxy) {
        if (networkName == null || networkName.isBlank() || ingressContainer == null || ingressContainer.isBlank()) {
            return Mono.error(new IllegalStateException("Project network is not configured"));
        }
        Mono<Map<String, Object>> inspect = webClient.get()
                .uri("/api/endpoints/{eid}/docker/networks/{name}", endpointId, networkName)
                .exchangeToMono(resp -> resp.statusCode().value() == 404
                        ? resp.releaseBody().then(Mono.<Map<String, Object>>empty())
                        : resp.statusCode().is2xxSuccessful()
                        ? resp.bodyToMono(MAP_TYPE)
                        : resp.releaseBody().then(Mono.error(new IllegalStateException(
                                "Portainer network inspect HTTP " + resp.statusCode().value()))));
        Mono<Map<String, Object>> create = webClient.post()
                .uri("/api/endpoints/{eid}/docker/networks/create", endpointId)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("Name", networkName, "Driver", "bridge", "CheckDuplicate", true,
                        "Labels", Map.of("cloudbase.role", "project-network"),
                        // A fixed host interface prefix lets the host firewall (deploy/egress-guard) match all tenant bridges.
                        "Options", Map.of("com.docker.network.bridge.name", tenantBridgeName(networkName))))
                .retrieve()
                .bodyToMono(MAP_TYPE)
                .then(inspect);
        return inspect.switchIfEmpty(create)
                .flatMap(network -> {
                    List<String> members = networkMembers(network);
                    List<String> foreign = members.stream()
                            .filter(m -> !m.equals(ingressContainer) && !m.startsWith("cb-"))
                            .toList();
                    if (!foreign.isEmpty()) {
                        return Mono.error(new IllegalStateException("Project network " + networkName
                                + " also holds non-tenant containers " + foreign + "; refusing to deploy into it"));
                    }
                    if (!connectProxy || members.contains(ingressContainer)) {
                        return Mono.empty();
                    }
                    return webClient.post()
                            .uri("/api/endpoints/{eid}/docker/networks/{name}/connect", endpointId, networkName)
                            .contentType(MediaType.APPLICATION_JSON)
                            .bodyValue(Map.of("Container", ingressContainer))
                            .retrieve()
                            .toBodilessEntity()
                            .then();
                })
                .timeout(networkPrepareTimeout, Mono.error(new IllegalStateException(
                        "Timed out preparing project network " + networkName + "; nothing was deployed")))
                .doOnSuccess(v -> log.info("Project network {} ready", networkName))
                .doOnError(e -> log.warn("Project network {} not ready: {}", networkName, e.getMessage()));
    }

    /** Host bridge interface for a project network: {@code cbp-} plus up to 11 id characters (Linux limit 15). */
    static String tenantBridgeName(String networkName) {
        String id = networkName.replaceFirst("^project-", "").replaceFirst("^proj-", "").replaceAll("[^a-zA-Z0-9]", "");
        return "cbp-" + (id.length() > 11 ? id.substring(id.length() - 11) : id);
    }

    @SuppressWarnings("unchecked")
    static List<String> networkMembers(Map<String, Object> network) {
        if (!(network.get("Containers") instanceof Map<?, ?> containers)) {
            return List.of();
        }
        return containers.values().stream()
                .filter(c -> c instanceof Map<?, ?>)
                .map(c -> String.valueOf(((Map<String, Object>) c).get("Name")))
                .toList();
    }

    /**
     * Remove a Docker network by name (e.g. project-{projectId}), first detaching {@code detachContainer}
     * (the reverse proxy) since Docker refuses to remove a network with endpoints.
     * Missing network is OK; API failures propagate.
     */
    public Mono<Void> removeNetworkByName(String networkName, String detachContainer) {
        if (networkName == null || networkName.isBlank()) {
            return Mono.empty();
        }
        return webClient.get()
                .uri("/api/endpoints/{eid}/docker/networks", endpointId)
                .retrieve()
                .bodyToMono(LIST_MAP_TYPE)
                .flatMap(networks -> {
                    if (networks == null) {
                        return Mono.empty();
                    }
                    String id = networks.stream()
                            .filter(n -> networkName.equalsIgnoreCase(String.valueOf(n.get("Name"))))
                            .map(n -> n.get("Id") != null ? String.valueOf(n.get("Id")) : null)
                            .filter(nid -> nid != null && !nid.isBlank())
                            .findFirst()
                            .orElse(null);
                    if (id == null) {
                        return Mono.empty();
                    }
                    Mono<Void> detach = detachContainer == null || detachContainer.isBlank() ? Mono.empty()
                            : webClient.post()
                                    .uri("/api/endpoints/{eid}/docker/networks/{nid}/disconnect", endpointId, id)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .bodyValue(Map.of("Container", detachContainer, "Force", true))
                                    // Not attached (or already gone) is fine; the removal reports real failures.
                                    .exchangeToMono(resp -> resp.releaseBody());
                    return detach.then(webClient.delete()
                            .uri("/api/endpoints/{eid}/docker/networks/{nid}", endpointId, id)
                            .exchangeToMono(resp -> {
                                int code = resp.statusCode().value();
                                if (code == 404 || resp.statusCode().is2xxSuccessful()) {
                                    return resp.releaseBody().then();
                                }
                                return resp.bodyToMono(String.class).defaultIfEmpty("").flatMap(body ->
                                        Mono.error(new IllegalStateException(
                                                "Portainer network remove HTTP " + code + ": " + body)));
                            }));
                })
                .doOnSuccess(v -> log.info("Removed Docker network {}", networkName))
                .doOnError(e -> log.warn("Remove network {} failed: {}", networkName, e.getMessage()));
    }

    public Mono<Map<String, Object>> getContainerStats(String containerId) {
        return webClient.get()
                .uri(uriBuilder -> uriBuilder
                        .path("/api/endpoints/{eid}/docker/containers/{cid}/stats")
                        .queryParam("stream", "false")
                        .build(endpointId, containerId))
                .retrieve()
                .bodyToMono(MAP_TYPE)
                .doOnError(e -> log.warn("Container stats failed id={}: {}", containerId, e.getMessage()));
    }

    public Mono<Void> stopContainer(String containerId) {
        return webClient.post()
                .uri("/api/endpoints/{eid}/docker/containers/{cid}/stop", endpointId, containerId)
                .contentType(MediaType.APPLICATION_JSON)
                // Explicit body: a bodiless POST goes out chunked, which Docker rejects ("non-empty request body", 400).
                .bodyValue("{}")
                .retrieve()
                .bodyToMono(Void.class)
                .doOnError(e -> log.warn("Container stop failed id={}: {}", containerId, e.getMessage()));
    }

    public Mono<Void> startContainer(String containerId) {
        return webClient.post()
                .uri("/api/endpoints/{eid}/docker/containers/{cid}/start", endpointId, containerId)
                .contentType(MediaType.APPLICATION_JSON)
                // Explicit body: a bodiless POST goes out chunked, which Docker rejects ("non-empty request body", 400).
                .bodyValue("{}")
                .retrieve()
                .bodyToMono(Void.class)
                .doOnError(e -> log.warn("Container start failed id={}: {}", containerId, e.getMessage()));
    }

    public Mono<Void> restartContainer(String containerId) {
        return webClient.post()
                .uri("/api/endpoints/{eid}/docker/containers/{cid}/restart", endpointId, containerId)
                .contentType(MediaType.APPLICATION_JSON)
                // Explicit body: a bodiless POST goes out chunked, which Docker rejects ("non-empty request body", 400).
                .bodyValue("{}")
                .retrieve()
                .bodyToMono(Void.class)
                .doOnError(e -> log.warn("Container restart failed id={}: {}", containerId, e.getMessage()));
    }

    /**
     * Docker multiplexed log/exec streams use 8-byte headers when TTY=false.
     * Also accept plain UTF-8 text from some Portainer versions.
     */
    private String decodeDockerLogStream(byte[] raw) {
        if (raw == null || raw.length == 0) return "";
        boolean multiplexed = raw.length >= 8
                && (raw[0] == 0 || raw[0] == 1 || raw[0] == 2)
                && raw[1] == 0 && raw[2] == 0 && raw[3] == 0;
        if (!multiplexed) {
            return new String(raw, java.nio.charset.StandardCharsets.UTF_8).replace("\u0000", "");
        }
        StringBuilder out = new StringBuilder();
        int i = 0;
        while (i + 8 <= raw.length) {
            int size = ((raw[i + 4] & 0xff) << 24)
                    | ((raw[i + 5] & 0xff) << 16)
                    | ((raw[i + 6] & 0xff) << 8)
                    | (raw[i + 7] & 0xff);
            i += 8;
            if (size < 0 || i + size > raw.length) break;
            out.append(new String(raw, i, size, java.nio.charset.StandardCharsets.UTF_8));
            i += size;
        }
        if (out.length() == 0) {
            return new String(raw, java.nio.charset.StandardCharsets.UTF_8).replace("\u0000", "");
        }
        return out.toString();
    }

    private static Integer asInt(Object value) {
        if (value == null) return null;
        if (value instanceof Number n) return n.intValue();
        try {
            return Integer.parseInt(String.valueOf(value));
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
