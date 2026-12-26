package com.cloudbase.service.admin;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

import static com.cloudbase.service.PlatformSettingsService.BASE_DOMAIN;
import static com.cloudbase.service.PlatformSettingsService.NPM_PASSWORD;
import static com.cloudbase.service.PlatformSettingsService.NPM_URL;
import static com.cloudbase.service.PlatformSettingsService.PORTAINER_API_KEY;
import static com.cloudbase.service.PlatformSettingsService.PORTAINER_URL;
import static com.cloudbase.service.PlatformSettingsService.PUBLIC_API_URL;
import static com.cloudbase.service.PlatformSettingsService.VOLUME_ROOT;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A stolen admin session cannot have the platform's credentials sent elsewhere, or tenant data written over the system. */
class HostingSettingsRulesTest {

    private static final Map<String, String> CURRENT = Map.of(
            PORTAINER_URL, "http://portainer:9000", PORTAINER_API_KEY, "key", NPM_URL, "http://npm:81", NPM_PASSWORD, "password");

    private static void check(Map<String, String> changes) {
        HostingSettingsRules.check(changes, key -> CURRENT.getOrDefault(key, ""));
    }

    private static String refusal(Map<String, String> changes) {
        return assertThrows(ResponseStatusException.class, () -> check(changes), changes.toString()).getReason();
    }

    @Test
    void aNewAddressNeedsItsCredentialAgain() {
        assertTrue(refusal(Map.of(PORTAINER_URL, "https://attacker.example.net")).contains("Portainer API key"));
        assertTrue(refusal(Map.of(NPM_URL, "https://attacker.example.net")).contains("NPM password"));
        assertDoesNotThrow(() -> check(Map.of(PORTAINER_URL, "https://manage.example.com", PORTAINER_API_KEY, "new")));
    }

    @Test
    void theSameAddressWrittenDifferentlyIsNotANewOne() {
        assertDoesNotThrow(() -> check(Map.of(PORTAINER_URL, "HTTP://portainer:9000/")));
    }

    @Test
    void tenantDataCannotBePointedAtSystemFolders() {
        for (String folder : List.of("/", "/etc", "/etc/cloudbase", "/var/lib/docker/volumes", "/var/run", "relative/path",
                "/data/../etc", "/data/..", "/data/./x", "/data with space", "/root/x")) {
            refusal(Map.of(VOLUME_ROOT, folder));
        }
        assertDoesNotThrow(() -> check(Map.of(VOLUME_ROOT, "/srv/cloudbase/users")));
    }

    @Test
    void addressesThePlatformHandsOutAreRealOnes() {
        refusal(Map.of(BASE_DOMAIN, "https://cloudbase.website"));
        refusal(Map.of(PUBLIC_API_URL, "http://api.example.com"));
        assertDoesNotThrow(() -> check(Map.of(BASE_DOMAIN, "cloudbase.website", PUBLIC_API_URL, "https://api.example.com/v1")));
    }
}
