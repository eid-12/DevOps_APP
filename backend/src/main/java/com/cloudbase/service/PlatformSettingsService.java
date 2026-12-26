package com.cloudbase.service;

import com.cloudbase.entity.PlatformSettingEntity;
import com.cloudbase.repository.PlatformSettingRepository;
import com.cloudbase.security.TokenCipher;
import com.cloudbase.service.support.AfterCommit;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * How CloudBase reaches its host, GitHub and the registries. Values come from the environment and can be replaced in
 * Admin > Hosting without a restart; credentials saved there are stored encrypted.
 */
@Service
public class PlatformSettingsService {

    public static final String PORTAINER_URL = "portainer.url";
    public static final String PORTAINER_API_KEY = "portainer.api-key";
    public static final String PORTAINER_ENDPOINT_ID = "portainer.endpoint-id";

    public static final String NPM_ENABLED = "npm.enabled";
    public static final String NPM_URL = "npm.url";
    public static final String NPM_EMAIL = "npm.email";
    public static final String NPM_PASSWORD = "npm.password";
    public static final String NPM_CERTIFICATE_ID = "npm.certificate-id";
    public static final String NPM_SSL_FORCED = "npm.ssl-forced";

    public static final String GITHUB_CLIENT_ID = "github.oauth.client-id";
    public static final String GITHUB_CLIENT_SECRET = "github.oauth.client-secret";
    public static final String GITHUB_REDIRECT_URI = "github.oauth.redirect-uri";
    public static final String GITHUB_SCOPES = "github.oauth.scopes";
    public static final String GITHUB_WEBHOOK_SECRET = "github.webhook-secret";

    public static final String DOCKERHUB_USERNAME = "dockerhub.username";
    public static final String DOCKERHUB_TOKEN = "dockerhub.token";
    public static final String DOCKERHUB_NAMESPACE = "cloudbase.dockerhub.namespace";

    public static final String BASE_DOMAIN = "cloudbase.base-domain";
    public static final String PUBLIC_API_URL = "cloudbase.public-api-url";
    public static final String DOCKER_NETWORK = "cloudbase.docker.network";
    public static final String VOLUME_ROOT = "cloudbase.volume.root";

    /**
     * Cloudflare Access service token. When the admin hosts (Portainer, NPM) are behind Cloudflare Access, the API
     * sends it with every call to them; without it, putting them behind Access would cut the API off.
     */
    public static final String CF_ACCESS_CLIENT_ID = "cloudflare.access.client-id";
    public static final String CF_ACCESS_CLIENT_SECRET = "cloudflare.access.client-secret";

    /**
     * Settings whose stored DB value is encrypted (AES-GCM via {@link com.cloudbase.security.TokenCipher}, bound to
     * the key name), so a database dump or backup does not hand out the Portainer key or the other credentials.
     */
    static final Set<String> SECRET_KEYS = Set.of(
            PORTAINER_API_KEY, NPM_PASSWORD, GITHUB_CLIENT_SECRET, GITHUB_WEBHOOK_SECRET, DOCKERHUB_TOKEN,
            CF_ACCESS_CLIENT_SECRET);

    /** Every setting, with its value where neither the environment nor Admin > Hosting gives one. */
    private static final Map<String, String> FALLBACKS = Map.ofEntries(
            Map.entry(PORTAINER_URL, "http://localhost:9000"),
            Map.entry(PORTAINER_API_KEY, ""),
            Map.entry(PORTAINER_ENDPOINT_ID, "1"),
            Map.entry(NPM_ENABLED, "false"),
            Map.entry(NPM_URL, "http://localhost:81"),
            Map.entry(NPM_EMAIL, ""),
            Map.entry(NPM_PASSWORD, ""),
            Map.entry(NPM_CERTIFICATE_ID, "0"),
            Map.entry(NPM_SSL_FORCED, "false"),
            Map.entry(GITHUB_CLIENT_ID, ""),
            Map.entry(GITHUB_CLIENT_SECRET, ""),
            Map.entry(GITHUB_REDIRECT_URI, "http://localhost:4200/auth/github/callback"),
            // "workflow" is needed to write .github/workflows; GitHub answers 404 without it.
            Map.entry(GITHUB_SCOPES, "read:user repo user:email workflow read:packages"),
            Map.entry(GITHUB_WEBHOOK_SECRET, ""),
            Map.entry(DOCKERHUB_USERNAME, ""),
            Map.entry(DOCKERHUB_TOKEN, ""),
            Map.entry(DOCKERHUB_NAMESPACE, "cloudbase"),
            Map.entry(BASE_DOMAIN, "cloudbase.website"),
            Map.entry(PUBLIC_API_URL, ""),
            Map.entry(DOCKER_NETWORK, "cloudbase"),
            Map.entry(VOLUME_ROOT, "/var/lib/cloudbase/users"),
            Map.entry(CF_ACCESS_CLIENT_ID, ""),
            Map.entry(CF_ACCESS_CLIENT_SECRET, ""));

    private static final Logger log = LoggerFactory.getLogger(PlatformSettingsService.class);

    private final PlatformSettingRepository repository;
    private final TokenCipher cipher;
    private final Map<String, String> defaults;
    private final Map<String, String> overrides = new ConcurrentHashMap<>();
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();

    public PlatformSettingsService(PlatformSettingRepository repository, TokenCipher cipher, Environment environment) {
        this.repository = repository;
        this.cipher = cipher;
        this.defaults = FALLBACKS.entrySet().stream().collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, setting -> {
            String configured = environment.getProperty(setting.getKey());
            return StringUtils.hasText(configured) ? configured : setting.getValue();
        }));
    }

    @PostConstruct
    void loadOverrides() {
        for (PlatformSettingEntity row : repository.findAll()) {
            if (row.getKey() != null && row.getValue() != null) {
                String value = readStored(row.getKey(), row.getValue());
                if (value == null) {
                    // Sealed with another JWT_SECRET: fall back to the environment value instead of using garbage.
                    log.warn("Stored setting {} could not be decrypted (JWT_SECRET rotated?); using its environment value. "
                            + "Re-enter it in Admin > Hosting.", row.getKey());
                    continue;
                }
                overrides.put(row.getKey(), value);
            }
        }
        notifyListeners();
    }

    private static String label(String key) {
        return "cloudbase/setting/" + key;
    }

    /** Plaintext of a stored value; plain legacy values pass through. Null when it cannot be decrypted. */
    String readStored(String key, String stored) {
        return SECRET_KEYS.contains(key) ? cipher.decrypt(stored, label(key)) : stored;
    }

    String toStored(String key, String plain) {
        return SECRET_KEYS.contains(key) ? cipher.encrypt(plain, label(key)) : plain;
    }

    /**
     * Encrypts secrets still stored in plain text (saved before encryption existed). Deliberately not at startup: the
     * release script rolls back to the previous image when a new one fails its checks, and that image would read an
     * encrypted Portainer key as the key itself. Half an hour after start the release is long settled.
     */
    @Scheduled(
            initialDelayString = "${cloudbase.settings.encrypt-initial-ms:1800000}", fixedDelayString = "21600000")
    @Transactional
    public void encryptStoredSecrets() {
        int done = 0;
        for (PlatformSettingEntity row : repository.findAllById(SECRET_KEYS)) {
            String stored = row.getValue();
            if (stored == null || stored.isEmpty() || stored.startsWith(TokenCipher.PREFIX)) continue;
            row.setValue(toStored(row.getKey(), stored));
            repository.save(row);
            done++;
        }
        if (done > 0) {
            log.info("Encrypted {} stored platform secret(s) at rest", done);
        }
    }

    public void addChangeListener(Runnable listener) {
        listeners.add(listener);
    }

    private void notifyListeners() {
        for (Runnable listener : listeners) {
            try {
                listener.run();
            } catch (RuntimeException e) {
                log.error("A changed setting could not be applied everywhere", e); // the others still get it
            }
        }
    }

    public String get(String key) {
        String override = overrides.get(key);
        if (override != null) {
            return override;
        }
        return defaults.getOrDefault(key, "");
    }

    /** Cloudflare Access headers for calls to the admin hosts, or none when no service token is set. */
    public Map<String, String> cloudflareAccessHeaders() {
        String id = get(CF_ACCESS_CLIENT_ID).trim();
        String secret = get(CF_ACCESS_CLIENT_SECRET).trim();
        if (id.isEmpty() || secret.isEmpty()) {
            return Map.of();
        }
        return Map.of("CF-Access-Client-Id", id, "CF-Access-Client-Secret", secret);
    }

    public boolean getBoolean(String key) {
        return Boolean.parseBoolean(get(key));
    }

    public int getInt(String key, int fallback) {
        try {
            return Integer.parseInt(get(key).trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    /**
     * Stores new values. They take effect once the change is committed, so a failed save never leaves the API talking
     * to a server that was not saved.
     */
    @Transactional
    public void save(Map<String, String> changes, String changedBy) {
        changes.forEach((key, value) -> repository.save(PlatformSettingEntity.builder()
                .key(key)
                .value(toStored(key, value))
                .updatedBy(changedBy)
                .build()));
        AfterCommit.run(() -> {
            overrides.putAll(changes);
            notifyListeners();
        });
    }
}
