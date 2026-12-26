package com.cloudbase.service;

import com.cloudbase.entity.PlatformSettingEntity;
import com.cloudbase.repository.PlatformSettingRepository;
import com.cloudbase.security.TokenCipher;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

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
        PlatformSettingsService s = new PlatformSettingsService(repo, cipher, new MockEnvironment()
                .withProperty(PlatformSettingsService.PORTAINER_API_KEY, "env-portainer-key")
                .withProperty(PlatformSettingsService.NPM_PASSWORD, "env-npm-pass")
                .withProperty(PlatformSettingsService.DOCKERHUB_TOKEN, "hub-token")
                .withProperty(PlatformSettingsService.GITHUB_SCOPES, " "));
        s.loadOverrides();
        return s;
    }

    @Test
    void anEmptyEnvironmentValueCountsAsNotSet() {
        assertTrue(service().get(PlatformSettingsService.GITHUB_SCOPES).contains("workflow"));
        assertEquals("cloudbase", service().get(PlatformSettingsService.DOCKERHUB_NAMESPACE));
    }

    private void row(String key, String value) {
        table.put(key, PlatformSettingEntity.builder().key(key).value(value).build());
    }

    @Test
    void secretsAreStoredEncryptedAndReadBackPlain() {
        PlatformSettingsService s = service();
        s.save(Map.of(PlatformSettingsService.PORTAINER_API_KEY, "ptr_live_key_123",
                PlatformSettingsService.PORTAINER_URL, "https://manage.example.com"), "admin@cloudbase.test");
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
    void aRotatedJwtSecretFallsBackToTheEnvironmentValue() {
        TokenCipher old = new TokenCipher("an-older-secret-that-is-long-enough-for-hs512-signing-0123456789abcd");
        row(PlatformSettingsService.DOCKERHUB_TOKEN, old.encrypt("old-hub-token", "cloudbase/setting/" + PlatformSettingsService.DOCKERHUB_TOKEN));
        assertEquals("hub-token", service().get(PlatformSettingsService.DOCKERHUB_TOKEN));
    }
}
