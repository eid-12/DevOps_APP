package com.cloudbase.service;

import com.cloudbase.dto.AdminDtos.HostingSettingsResponse;
import com.cloudbase.dto.AdminDtos.HostingSettingsUpdateRequest;
import com.cloudbase.entity.PlatformSettingEntity;
import com.cloudbase.entity.UserEntity;
import com.cloudbase.repository.PlatformSettingRepository;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Runtime platform/hosting config: env defaults + DB overrides.
 * Secrets are never returned in clear text; blank update fields keep the current value.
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
    static final java.util.Set<String> SECRET_KEYS = java.util.Set.of(
            PORTAINER_API_KEY, NPM_PASSWORD, GITHUB_CLIENT_SECRET, GITHUB_WEBHOOK_SECRET, DOCKERHUB_TOKEN,
            CF_ACCESS_CLIENT_SECRET);

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(PlatformSettingsService.class);

    private final PlatformSettingRepository repository;
    private final com.cloudbase.security.TokenCipher cipher;
    private final Map<String, String> defaults = new ConcurrentHashMap<>();
    private final Map<String, String> overrides = new ConcurrentHashMap<>();
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();

    public PlatformSettingsService(
            PlatformSettingRepository repository,
            com.cloudbase.security.TokenCipher cipher,
            @Value("${portainer.url:http://localhost:9000}") String portainerUrl,
            @Value("${portainer.api-key:}") String portainerApiKey,
            @Value("${portainer.endpoint-id:1}") String portainerEndpointId,
            @Value("${npm.enabled:false}") String npmEnabled,
            @Value("${npm.url:http://localhost:81}") String npmUrl,
            @Value("${npm.email:}") String npmEmail,
            @Value("${npm.password:}") String npmPassword,
            @Value("${npm.certificate-id:0}") String npmCertificateId,
            @Value("${npm.ssl-forced:false}") String npmSslForced,
            @Value("${github.oauth.client-id:}") String githubClientId,
            @Value("${github.oauth.client-secret:}") String githubClientSecret,
            @Value("${github.oauth.redirect-uri:http://localhost:4200/auth/github/callback}") String githubRedirectUri,
            @Value("${github.oauth.scopes:read:user repo user:email workflow read:packages}") String githubScopes,
            @Value("${github.webhook-secret:}") String githubWebhookSecret,
            @Value("${dockerhub.username:}") String dockerHubUsername,
            @Value("${dockerhub.token:}") String dockerHubToken,
            @Value("${cloudbase.dockerhub.namespace:cloudbase}") String dockerHubNamespace,
            @Value("${cloudbase.base-domain:cloudbase.website}") String baseDomain,
            @Value("${cloudbase.public-api-url:}") String publicApiUrl,
            @Value("${cloudbase.docker.network:cloudbase}") String dockerNetwork,
            @Value("${cloudbase.volume.root:/var/lib/cloudbase/users}") String volumeRoot,
            @Value("${cloudflare.access.client-id:}") String cfAccessClientId,
            @Value("${cloudflare.access.client-secret:}") String cfAccessClientSecret
    ) {
        this.repository = repository;
        this.cipher = cipher;
        putDefault(PORTAINER_URL, portainerUrl);
        putDefault(PORTAINER_API_KEY, portainerApiKey);
        putDefault(PORTAINER_ENDPOINT_ID, portainerEndpointId);
        putDefault(NPM_ENABLED, npmEnabled);
        putDefault(NPM_URL, npmUrl);
        putDefault(NPM_EMAIL, npmEmail);
        putDefault(NPM_PASSWORD, npmPassword);
        putDefault(NPM_CERTIFICATE_ID, npmCertificateId);
        putDefault(NPM_SSL_FORCED, npmSslForced);
        putDefault(GITHUB_CLIENT_ID, githubClientId);
        putDefault(GITHUB_CLIENT_SECRET, githubClientSecret);
        putDefault(GITHUB_REDIRECT_URI, githubRedirectUri);
        putDefault(GITHUB_SCOPES, githubScopes);
        putDefault(GITHUB_WEBHOOK_SECRET, githubWebhookSecret);
        putDefault(DOCKERHUB_USERNAME, dockerHubUsername);
        putDefault(DOCKERHUB_TOKEN, dockerHubToken);
        putDefault(DOCKERHUB_NAMESPACE, dockerHubNamespace);
        putDefault(BASE_DOMAIN, baseDomain);
        putDefault(PUBLIC_API_URL, publicApiUrl);
        putDefault(DOCKER_NETWORK, dockerNetwork);
        putDefault(VOLUME_ROOT, volumeRoot);
        putDefault(CF_ACCESS_CLIENT_ID, cfAccessClientId);
        putDefault(CF_ACCESS_CLIENT_SECRET, cfAccessClientSecret);
    }

    @PostConstruct
    void loadOverrides() {
        for (PlatformSettingEntity row : repository.findAll()) {
            if (row.getKey() != null && row.getValue() != null) {
                String value = readStored(row.getKey(), row.getValue());
                if (value == null) {
                    // Sealed with another JWT_SECRET: fall back to the environment value instead of using garbage.
                    log.warn("Stored setting {} could not be decrypted (JWT_SECRET rotated?); using its environment value. Re-enter it in Admin > Hosting.", row.getKey());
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
    @org.springframework.scheduling.annotation.Scheduled(
            initialDelayString = "${cloudbase.settings.encrypt-initial-ms:1800000}", fixedDelayString = "21600000")
    @Transactional
    public void encryptStoredSecrets() {
        int done = 0;
        for (PlatformSettingEntity row : repository.findAllById(SECRET_KEYS)) {
            String stored = row.getValue();
            if (stored == null || stored.isEmpty() || stored.startsWith(com.cloudbase.security.TokenCipher.PREFIX)) continue;
            row.setValue(toStored(row.getKey(), stored));
            repository.save(row);
            done++;
        }
        if (done > 0) {
            log.info("Encrypted {} stored platform secret(s) at rest", done);
        }
    }

    public void addChangeListener(Runnable listener) {
        if (listener != null) {
            listeners.add(listener);
        }
    }

    private void notifyListeners() {
        for (Runnable listener : listeners) {
            try {
                listener.run();
            } catch (Exception ignored) {
                // keep applying remaining listeners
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

    /** True when a DB override row exists for this key (even if empty). */
    public boolean hasOverride(String key) {
        return overrides.containsKey(key);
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
        } catch (Exception e) {
            return fallback;
        }
    }

    public HostingSettingsResponse view() {
        return new HostingSettingsResponse(
                get(PORTAINER_URL),
                configured(PORTAINER_API_KEY),
                hint(PORTAINER_API_KEY),
                get(PORTAINER_ENDPOINT_ID),
                getBoolean(NPM_ENABLED),
                get(NPM_URL),
                get(NPM_EMAIL),
                configured(NPM_PASSWORD),
                hint(NPM_PASSWORD),
                get(NPM_CERTIFICATE_ID),
                getBoolean(NPM_SSL_FORCED),
                get(GITHUB_CLIENT_ID),
                configured(GITHUB_CLIENT_SECRET),
                hint(GITHUB_CLIENT_SECRET),
                get(GITHUB_REDIRECT_URI),
                get(GITHUB_SCOPES),
                configured(GITHUB_WEBHOOK_SECRET),
                hint(GITHUB_WEBHOOK_SECRET),
                get(DOCKERHUB_USERNAME),
                configured(DOCKERHUB_TOKEN),
                hint(DOCKERHUB_TOKEN),
                get(DOCKERHUB_NAMESPACE),
                get(BASE_DOMAIN),
                get(PUBLIC_API_URL),
                get(DOCKER_NETWORK),
                get(VOLUME_ROOT),
                get(CF_ACCESS_CLIENT_ID),
                configured(CF_ACCESS_CLIENT_SECRET),
                hint(CF_ACCESS_CLIENT_SECRET)
        );
    }

    @Transactional
    public HostingSettingsResponse update(UserEntity actor, HostingSettingsUpdateRequest req) {
        Map<String, String> next = new LinkedHashMap<>();
        putIfPresent(next, PORTAINER_URL, req.portainerUrl());
        putSecretIfPresent(next, PORTAINER_API_KEY, req.portainerApiKey());
        putIfPresent(next, PORTAINER_ENDPOINT_ID, req.portainerEndpointId());

        if (req.npmEnabled() != null) {
            next.put(NPM_ENABLED, String.valueOf(req.npmEnabled()));
        }
        putIfPresent(next, NPM_URL, req.npmUrl());
        putIfPresent(next, NPM_EMAIL, req.npmEmail());
        putSecretIfPresent(next, NPM_PASSWORD, req.npmPassword());
        putIfPresent(next, NPM_CERTIFICATE_ID, req.npmCertificateId());
        if (req.npmSslForced() != null) {
            next.put(NPM_SSL_FORCED, String.valueOf(req.npmSslForced()));
        }

        putIfPresent(next, GITHUB_CLIENT_ID, req.githubClientId());
        putSecretIfPresent(next, GITHUB_CLIENT_SECRET, req.githubClientSecret());
        putIfPresent(next, GITHUB_REDIRECT_URI, req.githubRedirectUri());
        putIfPresent(next, GITHUB_SCOPES, req.githubScopes());
        putSecretIfPresent(next, GITHUB_WEBHOOK_SECRET, req.githubWebhookSecret());

        putIfPresent(next, DOCKERHUB_USERNAME, req.dockerHubUsername());
        putSecretIfPresent(next, DOCKERHUB_TOKEN, req.dockerHubToken());
        putIfPresent(next, DOCKERHUB_NAMESPACE, req.dockerHubNamespace());

        putIfPresent(next, BASE_DOMAIN, req.baseDomain());
        putIfPresent(next, PUBLIC_API_URL, req.publicApiUrl());
        putIfPresent(next, DOCKER_NETWORK, req.dockerNetwork());
        putIfPresent(next, VOLUME_ROOT, req.volumeRoot());
        putIfPresent(next, CF_ACCESS_CLIENT_ID, req.cfAccessClientId());
        putSecretIfPresent(next, CF_ACCESS_CLIENT_SECRET, req.cfAccessClientSecret());

        requireCredentialsFollowDestination(next);

        String actorLabel = actor != null ? actor.getEmail() : "admin";
        if (next.isEmpty()) {
            return view();
        }
        for (Map.Entry<String, String> e : next.entrySet()) {
            overrides.put(e.getKey(), e.getValue());
            repository.save(PlatformSettingEntity.builder()
                    .key(e.getKey())
                    .value(toStored(e.getKey(), e.getValue()))
                    .updatedBy(actorLabel)
                    .build());
        }

        notifyListeners();
        return view();
    }

    /**
     * The API sends the Portainer key (and NPM login, and the Cloudflare Access secret) to whatever URL is configured.
     * Pointing a URL elsewhere therefore needs those credentials typed again in the same save: someone holding only a
     * hijacked admin session cannot redirect secrets they do not know to a server of their own.
     */
    private static final java.util.regex.Pattern SAFE_ROOT = java.util.regex.Pattern.compile("^(/[A-Za-z0-9._-]+)+$");
    private static final List<String> SYSTEM_ROOTS = List.of("/bin", "/boot", "/dev", "/etc", "/lib", "/lib64", "/proc",
            "/root", "/run", "/sbin", "/sys", "/usr", "/var/run", "/var/lib/docker", "/var/lib/containerd", "/home");
    private static final java.util.regex.Pattern HOSTNAME = java.util.regex.Pattern.compile(
            "^([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,63}$");

    /** Settings that decide where tenant data is written and which names and URLs the platform hands out. */
    private static void requireSafeValues(Map<String, String> next) {
        String root = next.get(VOLUME_ROOT);
        if (root != null) {
            String r = root.endsWith("/") ? root.substring(0, root.length() - 1) : root;
            if (!SAFE_ROOT.matcher(r).matches() || r.contains("/../") || r.endsWith("/..") || r.contains("/./")
                    || SYSTEM_ROOTS.stream().anyMatch(s -> r.equals(s) || r.startsWith(s + "/"))) {
                throw credentialsRequired("Volume root must be a dedicated absolute folder such as /var/lib/cloudbase/users, not a system path.");
            }
            next.put(VOLUME_ROOT, r);
        }
        String base = next.get(BASE_DOMAIN);
        if (base != null && !HOSTNAME.matcher(base.toLowerCase(java.util.Locale.ROOT)).matches()) {
            throw credentialsRequired("Base domain must be a hostname such as cloudbase.website.");
        }
        String api = next.get(PUBLIC_API_URL);
        if (api != null && !api.matches("^https://[A-Za-z0-9.-]+(:[0-9]{1,5})?(/[A-Za-z0-9._~/-]*)?$")
                && !api.matches("^http://(localhost|127\\.0\\.0\\.1)(:[0-9]{1,5})?(/.*)?$")) {
            throw credentialsRequired("Public API URL must be an https:// address.");
        }
    }

    private void requireCredentialsFollowDestination(Map<String, String> next) {
        requireSafeValues(next);
        boolean portainerMoved = moved(next, PORTAINER_URL);
        boolean npmMoved = moved(next, NPM_URL);
        if (portainerMoved && configured(PORTAINER_API_KEY) && !next.containsKey(PORTAINER_API_KEY)) {
            throw credentialsRequired("Re-enter the Portainer API key when you change the Portainer URL.");
        }
        if (npmMoved && configured(NPM_PASSWORD) && !next.containsKey(NPM_PASSWORD)) {
            throw credentialsRequired("Re-enter the NPM password when you change the NPM URL.");
        }
        if ((portainerMoved || npmMoved) && configured(CF_ACCESS_CLIENT_SECRET) && !next.containsKey(CF_ACCESS_CLIENT_SECRET)) {
            throw credentialsRequired("Re-enter the Cloudflare Access client secret when you change the Portainer or NPM URL.");
        }
    }

    private boolean moved(Map<String, String> next, String urlKey) {
        String to = next.get(urlKey);
        return to != null && !normalizeUrl(to).equals(normalizeUrl(get(urlKey)));
    }

    private static String normalizeUrl(String url) {
        String u = url == null ? "" : url.trim().toLowerCase(java.util.Locale.ROOT);
        return u.endsWith("/") ? u.substring(0, u.length() - 1) : u;
    }

    private static org.springframework.web.server.ResponseStatusException credentialsRequired(String message) {
        return new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST, message);
    }

    private void putDefault(String key, String value) {
        defaults.put(key, value == null ? "" : value);
    }

    private boolean configured(String key) {
        return StringUtils.hasText(get(key));
    }

    private String hint(String key) {
        String value = get(key);
        if (!StringUtils.hasText(value)) {
            return "";
        }
        String trimmed = value.trim();
        if (trimmed.length() <= 4) {
            return "••••";
        }
        return "…" + trimmed.substring(trimmed.length() - 4);
    }

    private static void putIfPresent(Map<String, String> target, String key, String value) {
        // Blank means "keep current" (same as secrets) — never wipe env/DB defaults by accident.
        if (!StringUtils.hasText(value)) {
            return;
        }
        target.put(key, value.trim());
    }

    private static void putSecretIfPresent(Map<String, String> target, String key, String value) {
        if (!StringUtils.hasText(value)) {
            return;
        }
        target.put(key, value.trim());
    }
}
