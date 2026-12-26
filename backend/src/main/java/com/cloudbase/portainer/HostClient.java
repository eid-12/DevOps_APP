package com.cloudbase.portainer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

/** The Docker host as a whole. */
@Component
public class HostClient {

    private static final Logger log = LoggerFactory.getLogger(HostClient.class);

    private final PortainerConnection portainer;

    public HostClient(PortainerConnection portainer) {
        this.portainer = portainer;
    }

    /** Completes when Portainer answers, fails when it does not. */
    public Mono<Void> ping() {
        return portainer.http().get()
                .uri("/api/status")
                .retrieve()
                .toBodilessEntity()
                .then()
                .doOnError(e -> log.warn("Portainer status check failed: {}", e.getMessage()));
    }

    public Mono<HostSnapshot> snapshot() {
        return portainer.http().get()
                .uri("/api/endpoints/{id}", portainer.endpointId())
                .retrieve()
                .bodyToMono(HostSnapshot.class)
                .doOnError(e -> log.warn("Portainer endpoint fetch failed: {}", e.getMessage()));
    }
}
