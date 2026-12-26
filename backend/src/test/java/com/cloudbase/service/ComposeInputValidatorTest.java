package com.cloudbase.service;

import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ComposeInputValidatorTest {

    @Test
    void acceptsRealImageReferences() {
        for (String image : List.of("nginx", "nginx:1.27-alpine", "nginxdemos/hello", "minipcer/cloudbase-web:a1b2c3d",
                "ghcr.io/org/app:v1.2.3", "registry.example.com:5000/team/app", "library/postgres:16-alpine",
                "org/app@sha256:" + "a".repeat(64), "my_org/my-app__x:latest")) {
            assertDoesNotThrow(() -> ComposeInputValidator.requireImage(image), image);
        }
        assertDoesNotThrow(() -> ComposeInputValidator.requireImageTag("a1b2c3d"));
        assertDoesNotThrow(() -> ComposeInputValidator.requireEnvKey("DATABASE_URL"));
        assertDoesNotThrow(() -> ComposeInputValidator.requireEnvKey("_private1"));
    }

    @Test
    void imagesFromLocalOrPrivateRegistriesAreRefused() {
        // Docker pulls from the host: these reach host-only services (Portainer :9000, NPM :81) or the LAN.
        for (String image : List.of("localhost/app", "localhost:5000/app", "127.0.0.1:9000/x", "127.1:9000/x",
                "0x7f.1/x", "2130706433:9000/x", "10.0.0.5/app", "172.17.0.1:2375/x", "192.168.1.1:81/x",
                "169.254.169.254/latest", "100.64.0.1/x", "0.0.0.0:9000/x", "portainer:9000/x", "npm:81/x",
                "registry.local/app", "box.internal:5000/app", "nas.lan/app", "db.home.arpa/x", "a.test/x",
                "010.0.0.1/x", "1.2.3.4.5/x")) {
            assertThrows(IllegalArgumentException.class, () -> ComposeInputValidator.requireImage(image), image);
        }
        // Docker Hub names whose first part merely looks like a host are not registries.
        for (String image : List.of("portainer/portainer-ce", "library/nginx", "minipcer/app", "8.8.8.8:5000/app",
                "registry-1.docker.io/library/nginx", "quay.io/org/app", "public.ecr.aws/nginx/nginx")) {
            assertDoesNotThrow(() -> ComposeInputValidator.requireImage(image), image);
        }
    }

    @Test
    void publicNamesThatResolveInsideAreRefused() throws Exception {
        InetAddress loopback = InetAddress.getByName("127.0.0.1");
        InetAddress lan = InetAddress.getByName("192.168.0.10");
        InetAddress ula = InetAddress.getByName("fd00::1");
        InetAddress pub = InetAddress.getByName("140.82.112.33");
        InetAddress pub6 = InetAddress.getByName("2606:4700::1");

        assertNotNull(ComposeInputValidator.privateRegistryProblem("127.0.0.1.nip.io:9000/x", h -> new InetAddress[]{loopback}));
        assertNotNull(ComposeInputValidator.privateRegistryProblem("evil.example.com/x", h -> new InetAddress[]{pub, lan}));
        assertNotNull(ComposeInputValidator.privateRegistryProblem("evil.example.com/x", h -> new InetAddress[]{ula}));
        assertNull(ComposeInputValidator.privateRegistryProblem("ghcr.io/org/app:v1", h -> new InetAddress[]{pub, pub6}));
        // Docker Hub and unresolvable names need no lookup verdict here.
        assertNull(ComposeInputValidator.privateRegistryProblem("nginx:1.27", h -> { throw new AssertionError("no lookup"); }));
        assertNull(ComposeInputValidator.privateRegistryProblem("gone.example.org/x", h -> { throw new UnknownHostException(h); }));
        // Malformed references come back as problems, never as a lookup.
        assertNotNull(ComposeInputValidator.privateRegistryProblem("nginx\nprivileged: true", h -> { throw new AssertionError("no lookup"); }));
    }

    @Test
    void containerPortsMustBeRealPorts() {
        for (Object ok : List.of(1, 80, 8080, 65535, 3000.0)) {
            assertDoesNotThrow(() -> ComposeInputValidator.requireContainerPort(ok), String.valueOf(ok));
        }
        for (Object bad : List.of(0, -1, 65536, 99_999, 80.5, "8080", true)) {
            assertThrows(IllegalArgumentException.class, () -> ComposeInputValidator.requireContainerPort(bad), String.valueOf(bad));
        }
    }

    @Test
    void resourceLimitsMustBeRealBoundedValues() {
        assertDoesNotThrow(() -> ComposeInputValidator.requireResourceLimits(128, 100, 0));
        assertDoesNotThrow(() -> ComposeInputValidator.requireResourceLimits(4096, 2000, 5));
        // 0 or negative would be emitted as an "unlimited" Docker limit.
        for (int[] bad : new int[][]{{0, 500, 1}, {-1, 500, 1}, {512, 0, 1}, {512, -250, 1}, {512, 500, -1},
                {999_999, 500, 1}, {512, 999_999, 1}}) {
            assertThrows(IllegalArgumentException.class,
                    () -> ComposeInputValidator.requireResourceLimits(bad[0], bad[1], bad[2]),
                    bad[0] + "/" + bad[1] + "/" + bad[2]);
        }
    }

    @Test
    void rejectsValuesThatCouldBreakOutOfAYamlScalar() {
        for (String image : List.of("nginx\nprivileged: true", "nginx latest", "nginx:latest\"", "Nginx", "nginx#x",
                "nginx:", "/nginx", "nginx//app", "")) {
            assertThrows(IllegalArgumentException.class, () -> ComposeInputValidator.requireImage(image), image);
        }
        for (String tag : List.of("latest\nx: y", "-latest", "a b", "a:b", "x".repeat(129))) {
            assertThrows(IllegalArgumentException.class, () -> ComposeInputValidator.requireImageTag(tag), tag);
        }
        for (String key : List.of("A B", "A:B", "1ABC", "A\nB", "A-B", "")) {
            assertThrows(IllegalArgumentException.class, () -> ComposeInputValidator.requireEnvKey(key), key);
        }
    }
}
