package com.cloudbase.portainer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/** Docker networks. Each project has its own, holding nothing but its own containers and the edge. */
@Component
public class NetworkClient {

    private static final Logger log = LoggerFactory.getLogger(NetworkClient.class);
    /** A stalled Portainer fails the deploy visibly instead of leaving it running. */
    private static final Duration PREPARE_TIMEOUT = Duration.ofSeconds(30);
    private static final String TENANT_CONTAINER = "cb-";
    /** Linux allows 15 characters for an interface name; "cbp-" takes four. */
    private static final int MAX_BRIDGE_ID = 11;

    private final PortainerConnection portainer;
    Duration prepareTimeout = PREPARE_TIMEOUT;

    public NetworkClient(PortainerConnection portainer) {
        this.portainer = portainer;
    }

    private Mono<DockerNetwork> find(String name) {
        return portainer.http().get()
                .uri("/api/endpoints/{eid}/docker/networks/{name}", portainer.endpointId(), name)
                .exchangeToMono(response -> PortainerConnection.found("network", response, DockerNetwork.class));
    }

    /** The network, created first when it is missing. */
    public Mono<DockerNetwork> ensure(String name, Map<String, String> labels) {
        return ensure(name, labels, Map.of());
    }

    private Mono<DockerNetwork> ensure(String name, Map<String, String> labels, Map<String, String> options) {
        return find(name).switchIfEmpty(Mono.defer(() -> portainer.http().post()
                .uri("/api/endpoints/{eid}/docker/networks/create", portainer.endpointId())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("Name", name, "Driver", "bridge", "CheckDuplicate", true,
                        "Labels", labels, "Options", options))
                .retrieve()
                .toBodilessEntity()
                .then()
                // Another deploy of this project created it between the look and the create: that is the one we want.
                .onErrorResume(WebClientResponseException.Conflict.class, e -> Mono.empty())
                .then(Mono.defer(() -> find(name)))));
    }

    /**
     * Joins a container to the network unless it is on it already. Never as its gateway network, so its published
     * ports and default route stay on the network it was started on.
     */
    public Mono<Void> connectIfMissing(DockerNetwork network, String container) {
        if (network.members().contains(container)) {
            return Mono.empty();
        }
        return connect(network.name(), container,
                Map.of("Container", container, "EndpointConfig", Map.of("GwPriority", -100)));
    }

    /** Fine when another deploy connected the same container a moment earlier. */
    private Mono<Void> connect(String network, String container, Map<String, Object> body) {
        return portainer.http().post()
                .uri("/api/endpoints/{eid}/docker/networks/{name}/connect", portainer.endpointId(), network)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .retrieve()
                .toBodilessEntity()
                .then()
                .onErrorResume(WebClientResponseException.class, e -> find(network)
                        .filter(now -> now.members().contains(container))
                        .switchIfEmpty(Mono.error(e))
                        .then());
    }

    /**
     * Makes sure a project's network exists, that the edge is on it, and that nothing is on it except the edge and
     * tenant containers: other projects, the platform's database, its API and Portainer never are. Any other member
     * is refused, and so is a host that does not answer in time.
     */
    public Mono<Void> ensureProjectNetwork(String name, String edge) {
        // A fixed prefix for the host's interface lets its firewall (deploy/egress-guard) match every tenant network.
        return ensure(name, Map.of("cloudbase.role", "project-network"),
                Map.of("com.docker.network.bridge.name", bridgeName(name)))
                .flatMap(network -> {
                    List<String> foreign = network.members().stream()
                            .filter(member -> !member.equals(edge) && !member.startsWith(TENANT_CONTAINER))
                            .toList();
                    if (!foreign.isEmpty()) {
                        return Mono.error(new IllegalStateException("Project network " + name
                                + " also holds non-tenant containers " + foreign + "; refusing to deploy into it"));
                    }
                    return network.members().contains(edge) ? Mono.<Void>empty()
                            : connect(name, edge, Map.of("Container", edge));
                })
                .timeout(prepareTimeout, Mono.error(new IllegalStateException(
                        "Timed out preparing project network " + name + "; nothing was deployed")))
                .doOnSuccess(done -> log.debug("Project network {} ready", name))
                .doOnError(e -> log.warn("Project network {} not ready: {}", name, e.getMessage()));
    }

    static String bridgeName(String network) {
        String id = network.replaceFirst("^project-", "").replaceFirst("^proj-", "").replaceAll("[^a-zA-Z0-9]", "");
        return "cbp-" + (id.length() > MAX_BRIDGE_ID ? id.substring(id.length() - MAX_BRIDGE_ID) : id);
    }

    /** Detaches the edge first, since Docker keeps a network that is in use. One that is already gone is fine. */
    public Mono<Void> remove(String name, String edge) {
        return find(name)
                .flatMap(network -> disconnect(name, edge).then(portainer.http().delete()
                        .uri("/api/endpoints/{eid}/docker/networks/{name}", portainer.endpointId(), name)
                        .exchangeToMono(response -> PortainerConnection.removed("network", response))))
                .doOnSuccess(done -> log.info("Removed Docker network {}", name))
                .doOnError(e -> log.warn("Remove network {} failed: {}", name, e.getMessage()));
    }

    /** Whatever the answer: a container that is not on it is fine, and the removal reports a real failure. */
    private Mono<Void> disconnect(String network, String container) {
        return portainer.http().post()
                .uri("/api/endpoints/{eid}/docker/networks/{name}/disconnect", portainer.endpointId(), network)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("Container", container, "Force", true))
                .exchangeToMono(response -> response.releaseBody());
    }
}
