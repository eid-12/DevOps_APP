package com.cloudbase.portainer;

import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** An edge built from an older pinned image is replaced once; a current one, or none at all, is left alone. */
class EdgeUpgradeTest {

    private final ContainerClient containers = mock(ContainerClient.class);
    private final EdgeRouter edge = new EdgeRouter(containers, mock(NetworkClient.class), "cloudbase-edge", "cloudbase-edge", "nginx-proxy");

    private static ContainerDetails container(Map<String, String> labels) {
        return new ContainerDetails(null, null, new ContainerDetails.Config(labels), null, null);
    }

    @Test
    void anEdgeFromAnOlderImageIsRetired() {
        when(containers.find("cloudbase-edge")).thenReturn(Mono.just(container(Map.of("cloudbase.role", "edge"))));
        when(containers.remove("cloudbase-edge")).thenReturn(Mono.empty());
        assertTrue(edge.retireIfOutdated().block());
        verify(containers).remove("cloudbase-edge");
    }

    @Test
    void anEdgeOnTheCurrentImageIsKept() {
        when(containers.find("cloudbase-edge")).thenReturn(Mono.just(container(
                Map.of("cloudbase.role", "edge", EdgeRouter.IMAGE_LABEL, EdgeRouter.imageRef()))));
        assertFalse(edge.retireIfOutdated().block());
        verify(containers, never()).remove("cloudbase-edge");
    }

    @Test
    void noEdgeMeansNothingToRetire() {
        when(containers.find("cloudbase-edge")).thenReturn(Mono.empty());
        assertFalse(edge.retireIfOutdated().block());
    }
}
