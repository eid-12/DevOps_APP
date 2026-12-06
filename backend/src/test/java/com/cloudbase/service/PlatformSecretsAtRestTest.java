package com.cloudbase.service;

import com.cloudbase.dto.AdminDtos.HostingSettingsUpdateRequest;
import com.cloudbase.entity.PlatformSettingEntity;
import com.cloudbase.repository.PlatformSettingRepository;
import com.cloudbase.security.TokenCipher;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyIterable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Admin-saved credentials are stored encrypted; plain legacy rows keep working and are encrypted later. */
class PlatformSecretsAtRestTest {

    private final Map<String, PlatformSettingEntity> table = new LinkedHashMap<>();
    private final PlatformSettingRepository repo = mock(PlatformSettingRepository.class);
    private final TokenCipher cipher = new TokenCipher("test-secret-that-is-long-enough-for-hs512-signing-0123456789abcdef");

    PlatformSecretsAtRestTest() {
        when(repo.findAll()).thenAnswer(i -> new ArrayList<>(table.values()));
        when(repo.findAllById(anyIterable())).thenAnswer(i -> {
            List<PlatformSettingEntity> out = new ArrayList<>();
            for (Object k : (Iterable<?>) i.getArgument(0)) if (table.containsKey(k)) out.add(table.get(k));
            return out;
        });
        when(repo.save(any(PlatformSettingEntity.class))).thenAnswer(i -> {
            PlatformSettingEntity e = i.getArgument(0);
            table.put(e.getKey(), e);
            return e;
        });
    }

    private PlatformSettingsService service() {
        PlatformSettingsService s = new PlatformSettingsService(repo, cipher,
                "http://portainer:9000", "env-portainer-key", "3", "true", "http://npm:81", "ops@example.com", "env-npm-pass",
                "14", "false", "gh-id", "gh-secret", "https://x/cb", "repo", "hook-secret", "user", "hub-token", "ns",
                "cloudbase.website", "https://api.x", "cloudbase", "/var/lib/cloudbase/users", "", "");
        s.loadOverrides();
        return s;
    }

    private static HostingSettingsUpdateRequest update(String portainerKey, String portainerUrl) {
        return new HostingSettingsUpdateRequest(portainerUrl, portainerKey, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null, null);
    }

    private void row(String key, String value) {
        table.put(key, PlatformSettingEntity.builder().key(key).value(value).build());
    }

    @Test
    void secretsAreStoredEncryptedAndReadBackPlain() {
        PlatformSettingsService s = service();
        s.update(null, update("ptr_live_key_123", "https://manage.example.com"));
        String stored = table.get(PlatformSettingsService.PORTAINER_API_KEY).getValue();
        assertTrue(stored.startsWith(TokenCipher.PREFIX), stored);
        assertFalse(stored.contains("ptr_live_key_123"));
        assertEquals("ptr_live_key_123", s.get(PlatformSettingsService.PORTAINER_API_KEY));
        // Non-secret settings stay readable in the table.
        assertEquals("https://manage.example.com", table.get(PlatformSettingsService.PORTAINER_URL).getValue());
        // A restart reads the encrypted row back.
        assertEquals("ptr_live_key_123", service().get(PlatformSettingsService.PORTAINER_API_KEY));
    }

    @Test
    void plainLegacyRowsWorkAndAreEncryptedByTheDelayedPass() {
        row(PlatformSettingsService.NPM_PASSWORD, "legacy-npm-pass");
        row(PlatformSettingsService.NPM_URL, "http://npm.internal:81");
        PlatformSettingsService s = service();
        assertEquals("legacy-npm-pass", s.get(PlatformSettingsService.NPM_PASSWORD));
        s.encryptStoredSecrets();
        assertTrue(table.get(PlatformSettingsService.NPM_PASSWORD).getValue().startsWith(TokenCipher.PREFIX));
        assertEquals("http://npm.internal:81", table.get(PlatformSettingsService.NPM_URL).getValue());
        assertEquals("legacy-npm-pass", service().get(PlatformSettingsService.NPM_PASSWORD));
        s.encryptStoredSecrets(); // idempotent: already encrypted rows are left alone
        assertEquals("legacy-npm-pass", service().get(PlatformSettingsService.NPM_PASSWORD));
    }

    @Test
    void aValueSealedForOneSettingIsNotAcceptedInAnother() {
        PlatformSettingsService s = service();
        row(PlatformSettingsService.PORTAINER_API_KEY, s.toStored(PlatformSettingsService.NPM_PASSWORD, "npm-pass"));
        // Not readable as the Portainer key: the environment value is used instead.
        assertEquals("env-portainer-key", service().get(PlatformSettingsService.PORTAINER_API_KEY));
    }

    @Test
    void movingPortainerElsewhereNeedsTheKeyTypedAgain() {
        PlatformSettingsService s = service();
        org.springframework.web.server.ResponseStatusException refused = org.junit.jupiter.api.Assertions.assertThrows(
                org.springframework.web.server.ResponseStatusException.class,
                () -> s.update(null, update(null, "https://attacker.example.net")));
        assertTrue(refused.getReason().contains("Portainer API key"), refused.getReason());
        assertEquals("http://portainer:9000", s.get(PlatformSettingsService.PORTAINER_URL));
        // Saving the form unchanged (same URL, trailing slash or case aside) needs nothing extra.
        s.update(null, update(null, "HTTP://portainer:9000/"));
        // With the key re-entered, the move is allowed.
        s.update(null, update("ptr_new_key", "https://manage.example.com"));
        assertEquals("https://manage.example.com", s.get(PlatformSettingsService.PORTAINER_URL));
        assertEquals("ptr_new_key", s.get(PlatformSettingsService.PORTAINER_API_KEY));
    }

    @Test
    void movingNpmElsewhereNeedsThePasswordTypedAgain() {
        PlatformSettingsService s = service();
        HostingSettingsUpdateRequest moveNpm = new HostingSettingsUpdateRequest(null, null, null, null, "https://evil.example.net",
                null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
        org.junit.jupiter.api.Assertions.assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> s.update(null, moveNpm));
        assertEquals("http://npm:81", s.get(PlatformSettingsService.NPM_URL));
    }

    @Test
    void tenantDataCannotBePointedAtSystemFolders() {
        PlatformSettingsService s = service();
        for (String bad : List.of("/", "/etc", "/etc/cloudbase", "/var/lib/docker/volumes", "/var/run", "relative/path",
                "/data/../etc", "/data with space", "/root/x")) {
            HostingSettingsUpdateRequest r = new HostingSettingsUpdateRequest(null, null, null, null, null, null, null, null, null,
                    null, null, null, null, null, null, null, null, null, null, null, bad, null, null);
            org.junit.jupiter.api.Assertions.assertThrows(org.springframework.web.server.ResponseStatusException.class,
                    () -> s.update(null, r), bad);
        }
        HostingSettingsUpdateRequest ok = new HostingSettingsUpdateRequest(null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, "/srv/cloudbase/users/", null, null);
        s.update(null, ok);
        assertEquals("/srv/cloudbase/users", s.get(PlatformSettingsService.VOLUME_ROOT));
    }

    @Test
    void aRotatedJwtSecretFallsBackToTheEnvironmentValue() {
        TokenCipher old = new TokenCipher("an-older-secret-that-is-long-enough-for-hs512-signing-0123456789abcd");
        row(PlatformSettingsService.DOCKERHUB_TOKEN, old.encrypt("old-hub-token", "cloudbase/setting/" + PlatformSettingsService.DOCKERHUB_TOKEN));
        assertEquals("hub-token", service().get(PlatformSettingsService.DOCKERHUB_TOKEN));
    }
}
