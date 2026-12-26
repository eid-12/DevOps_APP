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

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Compose stacks: every deployed service is one. */
@Component
public class StackClient {

    private static final Logger log = LoggerFactory.getLogger(StackClient.class);
    private static final ParameterizedTypeReference<List<PortainerStack>> STACKS = new ParameterizedTypeReference<>() {
    };
    private static final int MAX_ERROR = 400;
    static final Duration REGISTRY_WAIT = Duration.ofSeconds(5);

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
     * Creates the stack, or updates it when it exists. {@code env} fills the {@code ${VAR}} placeholders of the
     * compose file and shows in Portainer's stack page.
     *
     * @param knownId the id it had at the last deploy, or null
     */
    public Mono<PortainerStack> upsert(String name, String compose, List<Map<String, String>> env, Integer knownId,
                                       boolean pullImage) {
        Mono<PortainerStack> byName = Mono.defer(() -> findByName(name)
                .flatMap(found -> update(found.id(), compose, env, pullImage))
                .switchIfEmpty(Mono.defer(() -> create(name, compose, env))));
        // A stack someone removed in Portainer is simply created again.
        Mono<PortainerStack> attempt = knownId == null ? byName : update(knownId, compose, env, pullImage)
                .onErrorResume(StackException.class, e -> e.status == 404 ? byName : Mono.error(e));
        return attempt.retryWhen(RegistryTrouble.retry(REGISTRY_WAIT));
    }

    private Mono<PortainerStack> create(String name, String compose, List<Map<String, String>> env) {
        Map<String, Object> body = new HashMap<>();
        body.put("name", name);
        body.put("stackFileContent", compose);
        body.put("endpointId", portainer.endpointId());
        if (env != null && !env.isEmpty()) {
            body.put("env", env);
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
            body.put("env", env);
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
