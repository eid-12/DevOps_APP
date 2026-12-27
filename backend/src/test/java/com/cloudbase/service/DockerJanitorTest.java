package com.cloudbase.service;

import com.cloudbase.portainer.PortainerStack;
import com.cloudbase.portainer.DockerImage;
import com.cloudbase.portainer.DockerContainer;
import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.portainer.StackClient;
import com.cloudbase.portainer.ContainerClient;
import com.cloudbase.portainer.ImageClient;
import com.cloudbase.portainer.VolumeClient;
import com.cloudbase.repository.DeploymentRepository;
import com.cloudbase.repository.ServiceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The cleanup removes only what CloudBase left behind, and never anything still in use or not its own. */
class DockerJanitorTest {

    private static final Instant NOW = Instant.parse("2026-11-08T12:00:00Z");
    private static final long HOUR_AGO = NOW.minusSeconds(3600).getEpochSecond();
    private static final long JUST_NOW = NOW.minusSeconds(60).getEpochSecond();

    private final StackClient stacks = mock(StackClient.class);
    private final ContainerClient containers = mock(ContainerClient.class);
    private final ImageClient images = mock(ImageClient.class);
    private final VolumeClient volumes = mock(VolumeClient.class);
    private final ServiceRepository services = mock(ServiceRepository.class);
    private final DeploymentRepository deployments = mock(DeploymentRepository.class);
    private final PlatformSettingsService settings = mock(PlatformSettingsService.class);
    private final DockerJanitor janitor = new DockerJanitor(stacks, containers, images, volumes, services, deployments, settings,
            Clock.fixed(NOW, ZoneOffset.UTC));

    private static DockerContainer container(String id, String name, String imageId, String state, long created,
                                             Map<String, String> labels) {
        return new DockerContainer(id, List.of("/" + name), imageId, state, created, labels);
    }

    /** A pulled image: it has a registry digest, so removing it is always recoverable by pulling again. */
    private static DockerImage image(String id, String... tags) {
        return new DockerImage(id, List.of(tags), List.of(tags[0].split(":")[0] + "@sha256:" + "0".repeat(64)));
    }

    @BeforeEach
    void defaults() {
        when(containers.remove(anyString())).thenReturn(Mono.empty());
        when(images.removeIfUnused(anyString())).thenReturn(Mono.just(true));
        when(stacks.remove(anyInt())).thenReturn(Mono.empty());
        when(images.pruneDangling()).thenReturn(Mono.empty());
        when(volumes.pruneAnonymous()).thenReturn(Mono.empty());
        when(stacks.list()).thenReturn(Mono.just(List.of()));
        when(settings.get(PlatformSettingsService.DOCKERHUB_NAMESPACE)).thenReturn("minipcer");
        when(services.findAll()).thenReturn(List.of(ServiceEntity.builder().id("svc-live")
                .sourceDetails(Map.of("imageName", "nginxdemos/hello")).build()));
        when(services.existsById("svc-live")).thenReturn(true);
    }

    @Test
    void removesContainersOfDeletedServicesButNotLiveOrBrandNewOnes() {
        when(containers.list()).thenReturn(Mono.just(List.of(
                container("c1", "cb-svc-gone1", "sha256:a", "running", HOUR_AGO, Map.of()),
                container("c2", "cb-wt-svc-gone1", "sha256:w", "running", HOUR_AGO, Map.of()),
                container("c3", "cb-svc-live", "sha256:b", "running", HOUR_AGO, Map.of()),
                container("c4", "cb-svc-new1", "sha256:c", "running", JUST_NOW, Map.of()),
                container("c5", "forms-db", "sha256:d", "exited", HOUR_AGO, Map.of()))));
        when(images.list()).thenReturn(Mono.just(List.of()));

        janitor.runPass();

        verify(containers).remove("c1");
        verify(containers).remove("c2");
        verify(containers, never()).remove("c3");
        verify(containers, never()).remove("c4");
        verify(containers, never()).remove("c5");
    }

    @Test
    void removesFinishedHelperContainersOnly() {
        when(containers.list()).thenReturn(Mono.just(List.of(
                container("w1", "cb-wipe-1", "sha256:x", "exited", HOUR_AGO, Map.of("cloudbase.temp", "volume-wipe")),
                container("p1", "cb-probe-1", "sha256:x", "running", HOUR_AGO, Map.of("cloudbase.role", "isolation-probe")),
                container("p2", "cb-probe-2", "sha256:x", "exited", JUST_NOW, Map.of("cloudbase.role", "isolation-probe")))));
        when(images.list()).thenReturn(Mono.just(List.of()));

        janitor.runPass();

        verify(containers).remove("w1");
        verify(containers, never()).remove("p1");
        verify(containers, never()).remove("p2");
    }

    @Test
    void removesOnlyUnusedImagesThatCloudBasePulled() {
        when(containers.list()).thenReturn(Mono.just(List.of(
                container("c1", "cb-svc-live", "sha256:used", "running", HOUR_AGO, Map.of()))));
        when(images.list()).thenReturn(Mono.just(List.of(
                image("sha256:used", "postgres:16-alpine"),
                image("sha256:pg-old", "postgres:15-alpine"),
                image("sha256:app-old", "ghcr.io/tenant/app:abc1234"),
                image("sha256:tenant-old", "nginxdemos/hello:0.3"),
                image("sha256:wt-old", "nickfedor/watchtower:1.20.0"),
                image("sha256:platform", "minipcer/cloudbase-backend:1111111111111111111111111111111111111111"),
                image("sha256:foreign", "grafana/grafana:11"))));

        janitor.runPass();

        verify(images).removeIfUnused("sha256:pg-old");
        verify(images).removeIfUnused("sha256:app-old");
        verify(images).removeIfUnused("sha256:tenant-old");
        verify(images).removeIfUnused("sha256:wt-old");
        verify(images, never()).removeIfUnused("sha256:used");
        verify(images, never()).removeIfUnused("sha256:platform");
        verify(images, never()).removeIfUnused("sha256:foreign");
        verify(images).pruneDangling();
    }

    @Test
    void neverRemovesALocallyBuiltImageEvenIfATenantNamesItsRepository() {
        when(services.findAll()).thenReturn(List.of(ServiceEntity.builder().id("svc-live")
                .sourceDetails(Map.of("imageName", "cloudbase-egress-guard")).build()));
        when(containers.list()).thenReturn(Mono.just(List.of()));
        when(images.list()).thenReturn(Mono.just(List.of(
                new DockerImage("sha256:local", List.of("cloudbase-egress-guard:latest"), List.of()))));

        janitor.runPass();

        verify(images, never()).removeIfUnused("sha256:local");
    }

    @Test
    void leavesImagesAloneWhileADeployIsRunning() {
        when(deployments.existsByStatusInAndFinishedAtIsNull(any())).thenReturn(true);
        when(containers.list()).thenReturn(Mono.just(List.of()));
        when(images.list()).thenReturn(Mono.just(List.of(image("sha256:fresh", "ghcr.io/tenant/app:new"))));

        janitor.runPass();

        verify(images, never()).removeIfUnused(anyString());
        verify(images, never()).pruneDangling();
    }

    @Test
    void removesStacksOfDeletedServices() {
        when(containers.list()).thenReturn(Mono.just(List.of()));
        when(images.list()).thenReturn(Mono.just(List.of()));
        when(stacks.list()).thenReturn(Mono.just(List.of(
                new PortainerStack(7, "cb-proj-1a2b-svc-gone1", 1, HOUR_AGO, null, null),
                new PortainerStack(8, "cb-proj-1a2b-svc-live", 1, HOUR_AGO, null, null),
                new PortainerStack(9, "cloudbase-platform", 1, HOUR_AGO, null, null))));

        janitor.runPass();

        verify(stacks).remove(7);
        verify(stacks, never()).remove(8);
        verify(stacks, never()).remove(9);
    }

    @Test
    void oneThatCannotBeRemovedDoesNotStopTheRest() {
        when(containers.list()).thenReturn(Mono.just(List.of(
                container("c1", "cb-svc-gone1", "sha256:a", "running", HOUR_AGO, Map.of()),
                container("c2", "cb-svc-gone2", "sha256:b", "running", HOUR_AGO, Map.of()))));
        when(containers.remove("c1")).thenReturn(Mono.error(new IllegalStateException("busy")));
        when(images.list()).thenReturn(Mono.just(List.of(image("sha256:a", "postgres:15"), image("sha256:b", "postgres:14"))));

        janitor.runPass();

        verify(containers).remove("c2");
        verify(images, never()).removeIfUnused("sha256:a");
        verify(images).removeIfUnused("sha256:b");
    }

    @Test
    void imageOwnershipRules() {
        Set<String> tenants = Set.of("node");
        assertTrue(DockerJanitor.isCloudBaseImage(List.of("docker.io/library/mysql:8.0"), tenants, "minipcer"));
        assertTrue(DockerJanitor.isCloudBaseImage(List.of("minipcer/web-app:abc"), tenants, "minipcer"));
        assertTrue(DockerJanitor.isCloudBaseImage(List.of("node:20"), tenants, "minipcer"));
        assertFalse(DockerJanitor.isCloudBaseImage(List.of("minipcer/cloudbase-frontend:x"), tenants, "minipcer"));
        assertFalse(DockerJanitor.isCloudBaseImage(List.of("portainer/portainer-ce:2.21.5"), tenants, "minipcer"));
        assertFalse(DockerJanitor.isCloudBaseImage(List.of(), tenants, "minipcer"));
        assertEquals("registry.local:5000/app", DockerJanitor.repoOf("registry.local:5000/app:1"));
        assertEquals("nginx", DockerJanitor.repoOf("nginx@sha256:abc"));
    }
}
