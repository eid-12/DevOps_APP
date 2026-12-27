package com.cloudbase.portainer;

import com.cloudbase.http.HttpTimeouts;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.ClientResponse;
import reactor.core.publisher.Mono;
import reactor.util.retry.Retry;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/** Compose stacks: every deployed service is one. */
@Component
public class StackClient {

    /** Reads the same in an env file with or without quotes. */
    private static final Pattern PLAIN_VALUE = Pattern.compile("[A-Za-z0-9_./:@%+,=-]*");
    private static final Logger log = LoggerFactory.getLogger(StackClient.class);
    private static final ParameterizedTypeReference<List<PortainerStack>> STACKS = new ParameterizedTypeReference<>() {
    };
    private static final int MAX_ERROR = 400;
    static final Duration REGISTRY_WAIT = Duration.ofSeconds(5);
    private static final Duration ASK_EVERY = Duration.ofSeconds(1);
    private static final int ASK_AGAIN = 5;
    private static final int NOT_FOUND = 404;
    /** Portainer is still busy with the deploy before this one. */
    private static final int CONFLICT = 409;

    private final PortainerConnection portainer;

    public StackClient(PortainerConnection portainer) {
        this.portainer = portainer;
    }

    /** Portainer's own explanation of a failed stack call; it says, for example, which image is missing. */
    private static final class StackException extends IllegalStateException {
        private final int status;

        StackException(String action, int status, String detail) {
            super("Portainer stack " + action + " failed (" + status + "): " + detail);
            this.status = status;
        }

        /** It was accepted and failed afterwards, so there is no HTTP status. */
        StackException(String action, String detail) {
            super("Portainer stack " + action + " failed: " + detail);
            this.status = 0;
        }
    }

    public Mono<List<PortainerStack>> list() {
        return portainer.http().get()
                .uri("/api/stacks")
                .retrieve()
                .bodyToMono(STACKS)
                .doOnError(e -> log.warn("Portainer list stacks failed: {}", e.getMessage()));
    }

    private Mono<PortainerStack> findByName(String name) {
        return list().mapNotNull(stacks -> stacks.stream()
                .filter(stack -> name.equalsIgnoreCase(stack.name()))
                .filter(stack -> Objects.equals(stack.endpointId(), portainer.endpointId()))
                .findFirst()
                .orElse(null));
    }

    /**
     * Creates the stack, or updates it when it exists, and completes when Portainer is done with it: newer
     * versions (seen with 2.45) answer at once and pull the images and replace the containers afterwards. {@code env} fills the {@code ${VAR}} placeholders of the
     * compose file and shows in Portainer's stack page.
     *
     * @param knownId the id it had at the last deploy, or null
     */
    public Mono<PortainerStack> upsert(String name, String compose, List<Map<String, String>> env, Integer knownId,
                                       boolean pullImage) {
        Mono<PortainerStack> byName = Mono.defer(() -> findByName(name)
                .flatMap(found -> updateAndWait(found.id(), compose, env, pullImage))
                .switchIfEmpty(Mono.defer(() -> create(name, compose, env).flatMap(stack -> whenDone("create", stack)))));
        // A stack someone removed in Portainer is simply created again.
        Mono<PortainerStack> attempt = knownId == null ? byName : updateAndWait(knownId, compose, env, pullImage)
                .onErrorResume(StackException.class, e -> e.status == NOT_FOUND ? byName : Mono.error(e));
        return attempt.retryWhen(RegistryTrouble.retry(REGISTRY_WAIT));
    }

    private Mono<PortainerStack> updateAndWait(int id, String compose, List<Map<String, String>> env, boolean pullImage) {
        Mono<PortainerStack> update = Mono.defer(() -> update(id, compose, env, pullImage));
        return update
                // A cancelled deploy, or one a restart of the API interrupted, goes on in Portainer: let it end first.
                .onErrorResume(StackException.class, e -> e.status == CONFLICT ? settled(id).then(update) : Mono.error(e))
                .flatMap(stack -> whenDone("update", stack));
    }

    private Mono<PortainerStack> whenDone(String action, PortainerStack accepted) {
        Mono<PortainerStack> done = accepted.isDeploying() ? settled(accepted.id()) : Mono.just(accepted);
        return done.flatMap(stack -> stack.failure() == null ? Mono.just(stack)
                : Mono.error(new StackException(action, shorten(stack.failure()))));
    }

    /** The stack once Portainer no longer works on it, whether that went well or not. The caller limits the wait. */
    private Mono<PortainerStack> settled(int id) {
        return find(id)
                .retryWhen(Retry.fixedDelay(ASK_AGAIN, ASK_EVERY).filter(e -> !(e instanceof StackException))
                        .onRetryExhaustedThrow((spec, signal) -> signal.failure()))
                .filter(stack -> !stack.isDeploying())
                .repeatWhenEmpty(asked -> asked.delayElements(ASK_EVERY));
    }

    private Mono<PortainerStack> find(int id) {
        return portainer.http().get()
                .uri("/api/stacks/{id}", id)
                .retrieve()
                .onStatus(HttpStatusCode::is4xxClientError, response -> failure("lookup", response))
                .bodyToMono(PortainerStack.class);
    }

    private Mono<PortainerStack> create(String name, String compose, List<Map<String, String>> env) {
        Map<String, Object> body = new HashMap<>();
        body.put("name", name);
        body.put("stackFileContent", compose);
        body.put("endpointId", portainer.endpointId());
        if (env != null && !env.isEmpty()) {
            body.put("env", asEnvFileValues(env));
        }
        return portainer.http().post()
                .uri(uri -> uri.path("/api/stacks/create/standalone/string")
                        .queryParam("endpointId", portainer.endpointId())
                        .build())
                .contentType(MediaType.APPLICATION_JSON)
                .httpRequest(HttpTimeouts.slow())
                .bodyValue(body)
                .retrieve()
                .onStatus(HttpStatusCode::isError, response -> failure("create", response))
                .bodyToMono(PortainerStack.class)
                .doOnSuccess(stack -> log.info("Created Portainer stack {}", name));
    }

    private Mono<PortainerStack> update(int id, String compose, List<Map<String, String>> env, boolean pullImage) {
        Map<String, Object> body = new HashMap<>();
        body.put("stackFileContent", compose);
        body.put("prune", true);
        body.put("pullImage", pullImage);
        if (env != null) {
            body.put("env", asEnvFileValues(env));
        }
        return portainer.http().put()
                .uri(uri -> uri.path("/api/stacks/{id}").queryParam("endpointId", portainer.endpointId()).build(id))
                .contentType(MediaType.APPLICATION_JSON)
                .httpRequest(HttpTimeouts.slow())
                .bodyValue(body)
                .retrieve()
                .onStatus(HttpStatusCode::isError, response -> failure("update", response))
                .bodyToMono(PortainerStack.class)
                .doOnSuccess(stack -> log.info("Updated Portainer stack id={}", id))
                .doOnError(e -> log.error("Stack update failed for id {}: {}", id, e.getMessage()));
    }

    /**
     * Portainer writes each value as it is into an env file, where Compose replaces {@code $NAME}, cuts the value at
     * {@code " #"} and ends it at a line break. A value with anything but plain characters is therefore quoted, so
     * the container gets exactly what the owner typed.
     */
    static List<Map<String, String>> asEnvFileValues(List<Map<String, String>> env) {
        return env.stream().map(e -> Map.of("name", e.get("name"), "value", envFileValue(e.get("value")))).toList();
    }

    private static String envFileValue(String value) {
        if (value == null || PLAIN_VALUE.matcher(value).matches()) {
            return value == null ? "" : value;
        }
        return '"' + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("$", "\\$")
                .replace("\n", "\\n").replace("\r", "\\r") + '"';
    }

    /** A stack that is already gone is fine; any other failure propagates, so a delete can stop. */
    public Mono<Void> remove(int id) {
        return portainer.http().delete()
                .uri(uri -> uri.path("/api/stacks/{id}").queryParam("endpointId", portainer.endpointId()).build(id))
                .exchangeToMono(response -> PortainerConnection.removed("stack", response))
                .doOnError(e -> log.error("Stack removal failed for id {}: {}", id, e.getMessage()));
    }

    /** Like {@link #remove}, for a stack whose id was never stored. */
    public Mono<Void> removeByName(String name) {
        return findByName(name).flatMap(stack -> remove(stack.id()));
    }

    private static Mono<Throwable> failure(String action, ClientResponse response) {
        return response.bodyToMono(String.class).defaultIfEmpty(response.statusCode().toString())
                .map(body -> new StackException(action, response.statusCode().value(), shorten(body)));
    }

    private static String shorten(String text) {
        String line = text.replaceAll("\\s+", " ").trim();
        return line.length() > MAX_ERROR ? line.substring(0, MAX_ERROR) + "…" : line;
    }
}
