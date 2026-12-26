package com.cloudbase.service.admin;

import com.cloudbase.dto.AdminDtos.HostingSettingsResponse;
import com.cloudbase.dto.AdminDtos.HostingSettingsUpdateRequest;
import com.cloudbase.entity.UserEntity;
import com.cloudbase.model.AuditAction;
import com.cloudbase.model.UserRole;
import com.cloudbase.repository.UserRepository;
import com.cloudbase.security.SecurityAlerts;
import com.cloudbase.service.AuditService;
import com.cloudbase.service.PlatformSettingsService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.Map;
import java.util.TreeMap;
import java.util.function.UnaryOperator;

import static com.cloudbase.service.PlatformSettingsService.BASE_DOMAIN;
import static com.cloudbase.service.PlatformSettingsService.CF_ACCESS_CLIENT_ID;
import static com.cloudbase.service.PlatformSettingsService.CF_ACCESS_CLIENT_SECRET;
import static com.cloudbase.service.PlatformSettingsService.DOCKERHUB_NAMESPACE;
import static com.cloudbase.service.PlatformSettingsService.DOCKERHUB_TOKEN;
import static com.cloudbase.service.PlatformSettingsService.DOCKERHUB_USERNAME;
import static com.cloudbase.service.PlatformSettingsService.DOCKER_NETWORK;
import static com.cloudbase.service.PlatformSettingsService.GITHUB_CLIENT_ID;
import static com.cloudbase.service.PlatformSettingsService.GITHUB_CLIENT_SECRET;
import static com.cloudbase.service.PlatformSettingsService.GITHUB_REDIRECT_URI;
import static com.cloudbase.service.PlatformSettingsService.GITHUB_SCOPES;
import static com.cloudbase.service.PlatformSettingsService.GITHUB_WEBHOOK_SECRET;
import static com.cloudbase.service.PlatformSettingsService.NPM_CERTIFICATE_ID;
import static com.cloudbase.service.PlatformSettingsService.NPM_EMAIL;
import static com.cloudbase.service.PlatformSettingsService.NPM_ENABLED;
import static com.cloudbase.service.PlatformSettingsService.NPM_PASSWORD;
import static com.cloudbase.service.PlatformSettingsService.NPM_SSL_FORCED;
import static com.cloudbase.service.PlatformSettingsService.NPM_URL;
import static com.cloudbase.service.PlatformSettingsService.PORTAINER_API_KEY;
import static com.cloudbase.service.PlatformSettingsService.PORTAINER_ENDPOINT_ID;
import static com.cloudbase.service.PlatformSettingsService.PORTAINER_URL;
import static com.cloudbase.service.PlatformSettingsService.PUBLIC_API_URL;
import static com.cloudbase.service.PlatformSettingsService.VOLUME_ROOT;

/**
 * Admin > Hosting. A change is written to the audit trail and every administrator is told. Credentials are never shown
 * again, only their last characters; a field left empty keeps its value.
 */
@Service
@Transactional
public class HostingSettingsService {

    private static final int HINT_LENGTH = 4;

    private final PlatformSettingsService settings;
    private final AuditService audit;
    private final UserRepository users;
    private final SecurityAlerts alerts;

    HostingSettingsService(PlatformSettingsService settings, AuditService audit, UserRepository users, SecurityAlerts alerts) {
        this.settings = settings;
        this.audit = audit;
        this.users = users;
        this.alerts = alerts;
    }

    @Transactional(readOnly = true)
    public HostingSettingsResponse get() {
        return describe(settings::get);
    }

    public HostingSettingsResponse update(UserEntity actor, HostingSettingsUpdateRequest request) {
        Map<String, String> changes = changesIn(request);
        HostingSettingsRules.check(changes, settings::get);
        changes.entrySet().removeIf(change -> change.getValue().equals(settings.get(change.getKey())));
        if (!changes.isEmpty()) {
            settings.save(changes, actor.getEmail());
            audit.record(actor, AuditAction.HOSTING_SETTINGS_UPDATED, "Platform hosting",
                    "Changed: " + String.join(", ", changes.keySet()));
            users.findAllByRole(UserRole.ADMIN).forEach(admin -> alerts.send(admin, SecurityAlerts.Event.HOSTING_CHANGED,
                    "Changed by " + actor.getEmail()
                            + ". If no administrator meant to, check Admin > Hosting and the Audit Trail now."));
        }
        return describe(key -> changes.getOrDefault(key, settings.get(key)));
    }

    /** The fields that were filled in. */
    private static Map<String, String> changesIn(HostingSettingsUpdateRequest request) {
        Map<String, String> changes = new TreeMap<>();
        put(changes, PORTAINER_URL, request.portainerUrl());
        put(changes, PORTAINER_API_KEY, request.portainerApiKey());
        put(changes, PORTAINER_ENDPOINT_ID, request.portainerEndpointId());
        put(changes, NPM_ENABLED, request.npmEnabled());
        put(changes, NPM_URL, request.npmUrl());
        put(changes, NPM_EMAIL, request.npmEmail());
        put(changes, NPM_PASSWORD, request.npmPassword());
        put(changes, NPM_CERTIFICATE_ID, request.npmCertificateId());
        put(changes, NPM_SSL_FORCED, request.npmSslForced());
        put(changes, GITHUB_CLIENT_ID, request.githubClientId());
        put(changes, GITHUB_CLIENT_SECRET, request.githubClientSecret());
        put(changes, GITHUB_REDIRECT_URI, request.githubRedirectUri());
        put(changes, GITHUB_SCOPES, request.githubScopes());
        put(changes, GITHUB_WEBHOOK_SECRET, request.githubWebhookSecret());
        put(changes, DOCKERHUB_USERNAME, request.dockerHubUsername());
        put(changes, DOCKERHUB_TOKEN, request.dockerHubToken());
        put(changes, DOCKERHUB_NAMESPACE, request.dockerHubNamespace());
        put(changes, BASE_DOMAIN, request.baseDomain());
        put(changes, PUBLIC_API_URL, request.publicApiUrl());
        put(changes, DOCKER_NETWORK, request.dockerNetwork());
        put(changes, VOLUME_ROOT, request.volumeRoot());
        put(changes, CF_ACCESS_CLIENT_ID, request.cfAccessClientId());
        put(changes, CF_ACCESS_CLIENT_SECRET, request.cfAccessClientSecret());
        changes.computeIfPresent(VOLUME_ROOT, (key, folder) ->
                folder.endsWith("/") ? folder.substring(0, folder.length() - 1) : folder);
        return changes;
    }

    private static void put(Map<String, String> changes, String key, Object value) {
        if (value != null && StringUtils.hasText(value.toString())) {
            changes.put(key, value.toString().trim());
        }
    }

    private static HostingSettingsResponse describe(UnaryOperator<String> value) {
        return new HostingSettingsResponse(
                value.apply(PORTAINER_URL),
                isSet(value.apply(PORTAINER_API_KEY)),
                hint(value.apply(PORTAINER_API_KEY)),
                value.apply(PORTAINER_ENDPOINT_ID),
                Boolean.parseBoolean(value.apply(NPM_ENABLED)),
                value.apply(NPM_URL),
                value.apply(NPM_EMAIL),
                isSet(value.apply(NPM_PASSWORD)),
                hint(value.apply(NPM_PASSWORD)),
                value.apply(NPM_CERTIFICATE_ID),
                Boolean.parseBoolean(value.apply(NPM_SSL_FORCED)),
                value.apply(GITHUB_CLIENT_ID),
                isSet(value.apply(GITHUB_CLIENT_SECRET)),
                hint(value.apply(GITHUB_CLIENT_SECRET)),
                value.apply(GITHUB_REDIRECT_URI),
                value.apply(GITHUB_SCOPES),
                isSet(value.apply(GITHUB_WEBHOOK_SECRET)),
                hint(value.apply(GITHUB_WEBHOOK_SECRET)),
                value.apply(DOCKERHUB_USERNAME),
                isSet(value.apply(DOCKERHUB_TOKEN)),
                hint(value.apply(DOCKERHUB_TOKEN)),
                value.apply(DOCKERHUB_NAMESPACE),
                value.apply(BASE_DOMAIN),
                value.apply(PUBLIC_API_URL),
                value.apply(DOCKER_NETWORK),
                value.apply(VOLUME_ROOT),
                value.apply(CF_ACCESS_CLIENT_ID),
                isSet(value.apply(CF_ACCESS_CLIENT_SECRET)),
                hint(value.apply(CF_ACCESS_CLIENT_SECRET))
        );
    }

    private static boolean isSet(String secret) {
        return StringUtils.hasText(secret);
    }

    /** Enough to recognise a credential, and nothing of a short one. */
    private static String hint(String secret) {
        if (!isSet(secret)) {
            return "";
        }
        return secret.length() < 3 * HINT_LENGTH ? "••••" : "…" + secret.substring(secret.length() - HINT_LENGTH);
    }
}
