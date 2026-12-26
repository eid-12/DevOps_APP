package com.cloudbase.portainer;

import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.service.PlatformSettingsService;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.mock;

/** The container that serves during an update must be exactly as restricted as the one it stands in for. */
class StandInContainerTest {

    private final ComposeGenerator compose = new ComposeGenerator(mock(PlatformSettingsService.class), false);

    @Test
    @SuppressWarnings("unchecked")
    void itMatchesTheComposeFile() {
        ServiceEntity app = ComposeFixtures.all().get("docker");
        Map<String, Object> standIn = compose.standIn(app, "2.0", List.of(
                Map.of("name", "API_URL", "value", "https://example.test"),
                Map.of("name", "SECRET_TOKEN", "value", "a$b=c"),
                Map.of("name", "NOT_ITS_OWN", "value", "x")));
        Map<String, Object> host = (Map<String, Object>) standIn.get("HostConfig");
        Map<String, Map<String, Object>> services = (Map<String, Map<String, Object>>)
                ((Map<String, Object>) new Yaml().load(compose.generateCompose(app, ComposeFixtures.OWNER, "2.0"))).get("services");
        Map<String, Object> own = services.get("web-app");

        assertEquals(own.get("image"), standIn.get("Image"));
        assertEquals(own.get("command"), standIn.get("Cmd"));
        assertEquals(own.get("volumes"), host.get("Binds"));
        assertEquals(own.get("security_opt"), host.get("SecurityOpt"));
        assertEquals(own.get("cap_drop"), host.get("CapDrop"));
        assertEquals(own.get("networks"), List.of(host.get("NetworkMode")));
        assertEquals(Map.of("Name", own.get("restart")), host.get("RestartPolicy"));
        assertEquals(256L * 1024 * 1024, host.get("Memory"));
        assertEquals(250_000_000L, host.get("NanoCpus"));
        assertEquals(512L, host.get("PidsLimit"));
        assertEquals(List.of("API_URL=https://example.test", "SECRET_TOKEN=a$b=c"), standIn.get("Env"));
        assertFalse(standIn.containsKey("ExposedPorts"));
    }

    @Test
    void imageReferencesSplitTheWayDockerPullsThem() {
        assertEquals(new ContainerClient.ImageName("nginx", "alpine"), ContainerClient.ImageName.parse("nginx:alpine"));
        assertEquals(new ContainerClient.ImageName("nginx", "latest"), ContainerClient.ImageName.parse("nginx"));
        assertEquals(new ContainerClient.ImageName("reg.example:5000/a/b", "latest"), ContainerClient.ImageName.parse("reg.example:5000/a/b"));
        assertEquals(new ContainerClient.ImageName("a/b", "sha256:12"), ContainerClient.ImageName.parse("a/b:1@sha256:12"));
    }

    @Test
    void onlyAnHttpStatusCountsAsAnAnswer() {
        assertEquals(200, EdgeRouter.statusIn("200\n"));
        assertEquals(EdgeRouter.NO_ANSWER, EdgeRouter.statusIn("000"));
        assertEquals(EdgeRouter.NO_ANSWER, EdgeRouter.statusIn("sh: curl: not found"));
    }
}
