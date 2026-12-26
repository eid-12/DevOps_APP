package com.cloudbase.portainer;

import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Several customers may deploy at the very moment the edge has to be created. */
class EdgeCreationTest {

    private final ContainerClient containers = mock(ContainerClient.class);
    private final NetworkClient networks = mock(NetworkClient.class);
    private final AtomicInteger created = new AtomicInteger();

    @Test
    void deploysAtTheSameTimeCreateItOnce() {
        DockerNetwork network = mock(DockerNetwork.class);
        when(network.subnet()).thenReturn("10.0.0.0/24");
        when(networks.ensure(any(), any())).thenReturn(Mono.just(network));
        when(networks.connectIfMissing(any(), any())).thenReturn(Mono.empty());
        when(containers.find("edge")).thenReturn(Mono.empty());
        when(containers.createAndStart(any(), any(), any(), any())).thenReturn(
                Mono.delay(Duration.ofMillis(50)).doOnSubscribe(s -> created.incrementAndGet()).then());
        EdgeRouter edge = new EdgeRouter(containers, networks, "edge", "edge-net", "proxy");

        Flux.merge(List.of(edge.ensureEdge(), edge.ensureEdge(), edge.ensureEdge())).blockLast(Duration.ofSeconds(5));
        assertEquals(1, created.get());

        edge.ensureEdge().block(Duration.ofSeconds(5));
        assertEquals(2, created.get(), "a later check looks again");
    }
}
