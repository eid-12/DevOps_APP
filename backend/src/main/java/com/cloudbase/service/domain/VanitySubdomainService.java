package com.cloudbase.service.domain;

import com.cloudbase.dto.ProjectDtos.DomainCheckResponse;
import com.cloudbase.dto.ProjectDtos.VanityStatusResponse;
import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.entity.UserEntity;
import com.cloudbase.model.ServiceSourceType;
import com.cloudbase.repository.ServiceRepository;
import com.cloudbase.repository.UserRepository;
import com.cloudbase.service.support.AccessGuard;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Enforces: one vanity platform subdomain per user account.
 * Format: {slug}.{baseDomain}. Everything else keeps its random name (cloudbase####).
 */
@Service
public class VanitySubdomainService {

    private static final int MIN_LEN = 3;
    private static final int MAX_LEN = 30;
    private static final Pattern SLUG = Pattern.compile("^[a-z][a-z0-9-]{1,28}[a-z0-9]$");

    /** Platform / infra / abuse-prone labels — never claimable. */
    private static final Set<String> RESERVED = Set.of(
            "admin", "administrator", "api", "app", "apps", "asset", "assets", "auth", "billing",
            "cdn", "ci", "cloud", "cloudbase", "console", "dashboard", "demo", "dev", "dns",
            "docs", "email", "ftp", "git", "github", "grafana", "health", "help", "hook", "hooks",
            "imap", "internal", "login", "mail", "manage", "metrics", "mx", "npm", "ns", "ns1", "ns2",
            "oauth", "pop", "portainer", "prod", "production", "proxy", "register", "root", "signup",
            "smtp", "ssl", "staging", "static", "status", "support", "test", "txt", "webhook", "www",
            "ws", "wss", "null", "undefined", "localhost", "base", "system", "owner", "staff",
            "panel", "portal", "edge", "mawrid",
            // Tenant apps share the platform's site: these would make convincing credential-phishing pages.
            "account", "accounts", "signin", "sign-in", "logon", "sso", "id", "identity", "secure", "security",
            "verify", "verification", "password", "passwords", "reset", "recover", "recovery", "session",
            "user", "users", "my", "pay", "payment", "payments", "invoice", "invoices", "checkout", "update",
            "webmail", "autodiscover", "autoconfig", "official", "service", "services", "team", "abuse"
    );

    private final UserRepository userRepository;
    private final ServiceRepository serviceRepository;
    private final AccessGuard access;
    private final PlatformDomainService domains;
    private final TenantRoutingService routing;

    public VanitySubdomainService(
            UserRepository userRepository,
            ServiceRepository serviceRepository,
            AccessGuard access,
            PlatformDomainService domains,
            TenantRoutingService routing
    ) {
        this.userRepository = userRepository;
        this.serviceRepository = serviceRepository;
        this.access = access;
        this.domains = domains;
        this.routing = routing;
    }

    private String toFqdn(String slug) {
        return slug.trim().toLowerCase(Locale.ROOT) + "." + domains.baseDomain();
    }

    @Transactional(readOnly = true)
    public VanityStatusResponse status(UserEntity actor, String serviceId) {
        ServiceEntity service = requireRoutableService(serviceId, actor);
        UserEntity owner = access.ownerOf(service.getProject());
        String slug = owner.getVanitySlug();
        String fqdn = (slug == null || slug.isBlank()) ? null : toFqdn(slug);
        boolean holds = service.getId().equals(owner.getVanityServiceId())
                && fqdn != null
                && fqdn.equalsIgnoreCase(nullToEmpty(service.getSubdomain()));
        return new VanityStatusResponse(
                domains.baseDomain(),
                1,
                slug,
                fqdn,
                owner.getVanityServiceId(),
                holds
        );
    }

    @Transactional(readOnly = true)
    public DomainCheckResponse check(UserEntity actor, String serviceId, String rawSlug) {
        ServiceEntity service = requireRoutableService(serviceId, actor);
        UserEntity owner = access.ownerOf(service.getProject());
        String slug = normalizeSlug(rawSlug);
        if (slug.isBlank()) {
            return new DomainCheckResponse("", false, "Enter a subdomain slug (3–30 characters)");
        }
        String invalid = validateSlugOrNull(slug);
        if (invalid != null) {
            return new DomainCheckResponse(slug, false, invalid);
        }

        String fqdn = toFqdn(slug);

        if (slug.equalsIgnoreCase(nullToEmpty(owner.getVanitySlug()))
                && serviceId.equals(owner.getVanityServiceId())) {
            return new DomainCheckResponse(fqdn, true, "Already claimed on this service");
        }

        // Another account owns this slug
        var otherUser = userRepository.findByVanitySlugIgnoreCase(slug)
                .filter(u -> !u.getId().equals(owner.getId()));
        if (otherUser.isPresent()) {
            return new DomainCheckResponse(fqdn, false, "Subdomain already taken");
        }

        // Hostname already used as platform or custom domain on any service
        // (unless it is this account's own name, moving over from its other service)
        boolean movesOwnName = slug.equalsIgnoreCase(nullToEmpty(owner.getVanitySlug())) && owner.getVanityServiceId() != null;
        if (!movesOwnName && domains.isTakenByOther(fqdn, serviceId)) {
            return new DomainCheckResponse(fqdn, false, "Subdomain already in use");
        }

        // Account already used its one vanity on a different service with a different slug
        if (owner.getVanitySlug() != null && !owner.getVanitySlug().isBlank()
                && owner.getVanityServiceId() != null
                && !owner.getVanityServiceId().equals(serviceId)
                && !slug.equalsIgnoreCase(owner.getVanitySlug())) {
            return new DomainCheckResponse(
                    fqdn,
                    false,
                    "This account already claimed `" + owner.getVanitySlug() + "." + domains.baseDomain()
                            + "` on another service. Release it first, or move that same slug here."
            );
        }

        if (owner.getVanitySlug() != null && !owner.getVanitySlug().isBlank()
                && !slug.equalsIgnoreCase(owner.getVanitySlug())
                && owner.getVanityServiceId() != null
                && owner.getVanityServiceId().equals(serviceId)) {
            return new DomainCheckResponse(fqdn, true, "Available (will replace your current vanity)");
        }

        if (owner.getVanitySlug() != null && !owner.getVanitySlug().isBlank()
                && slug.equalsIgnoreCase(owner.getVanitySlug())
                && owner.getVanityServiceId() != null
                && !owner.getVanityServiceId().equals(serviceId)) {
            return new DomainCheckResponse(fqdn, true, "Available — will move your vanity to this service");
        }

        return new DomainCheckResponse(fqdn, true, "Available");
    }

    @Transactional
    public ServiceEntity claim(UserEntity actor, String serviceId, String rawSlug) {
        AccessGuard.requireCanManage(actor);
        requireRoutableService(serviceId, actor);
        ServiceEntity service = access.lockedService(serviceId); // two claims at once take turns
        DomainCheckResponse check = check(actor, serviceId, rawSlug);
        if (!check.available()) {
            throw new ResponseStatusException(
                    check.reason().toLowerCase(Locale.ROOT).contains("taken") ? HttpStatus.CONFLICT : HttpStatus.BAD_REQUEST,
                    check.reason());
        }
        UserEntity owner = access.ownerOf(service.getProject());
        String slug = normalizeSlug(rawSlug);

        List<String> changed = new ArrayList<>();

        // Move away from previous service if needed
        if (owner.getVanityServiceId() != null && !owner.getVanityServiceId().equals(serviceId)) {
            serviceRepository.findById(owner.getVanityServiceId()).ifPresent(prev -> {
                if (!domains.isRandomName(prev.getSubdomain())) {
                    prev.setSubdomain(domains.allocate(prev.getId()));
                    serviceRepository.saveAndFlush(prev); // frees the name before the other service takes it
                    changed.add(prev.getId()); // first: the proxy refuses a name that another host still has
                }
            });
        }

        owner.setVanitySlug(slug);
        owner.setVanityServiceId(service.getId());
        userRepository.save(owner);

        service.setSubdomain(toFqdn(slug));
        if (service.getContainerName() == null) {
            service.setContainerName("cb-" + service.getId());
        }
        ServiceEntity saved = serviceRepository.save(service);
        changed.add(saved.getId());
        routing.routeAllAfterCommit(changed);
        return saved;
    }

    @Transactional
    public ServiceEntity release(UserEntity actor, String serviceId) {
        AccessGuard.requireCanManage(actor);
        requireRoutableService(serviceId, actor);
        ServiceEntity service = access.lockedService(serviceId);
        UserEntity owner = access.ownerOf(service.getProject());

        if (owner.getVanityServiceId() == null || !owner.getVanityServiceId().equals(serviceId)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "This service does not hold your vanity subdomain");
        }

        owner.setVanitySlug(null);
        owner.setVanityServiceId(null);
        userRepository.save(owner);

        service.setSubdomain(domains.allocate(service.getId()));
        ServiceEntity saved = serviceRepository.save(service);
        routing.routeAfterCommit(saved.getId());
        return saved;
    }

    /** Clear account vanity pointer when the holding service is deleted. */
    @Transactional
    public void clearIfServiceDeleted(String serviceId, String ownerId) {
        if (serviceId == null || ownerId == null) {
            return;
        }
        userRepository.findById(ownerId).ifPresent(owner -> {
            if (serviceId.equals(owner.getVanityServiceId())) {
                owner.setVanitySlug(null);
                owner.setVanityServiceId(null);
                userRepository.save(owner);
            }
        });
    }

    private ServiceEntity requireRoutableService(String serviceId, UserEntity actor) {
        ServiceEntity service = access.service(serviceId, actor);
        if (service.getSourceType() == ServiceSourceType.DATABASE) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Databases are not publicly routed");
        }
        return service;
    }

    static String normalizeSlug(String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.trim().toLowerCase(Locale.ROOT);
        s = s.replaceFirst("^https?://", "");
        // allow pasting full fqdn — take left-most label only
        if (s.contains(".")) {
            s = s.substring(0, s.indexOf('.'));
        }
        s = s.replaceAll("[^a-z0-9-]", "");
        return s;
    }

    /** @return error message or null if valid */
    static String validateSlugOrNull(String slug) {
        if (slug == null || slug.isBlank()) {
            return "Enter a subdomain slug (3–30 characters)";
        }
        if (slug.length() < MIN_LEN || slug.length() > MAX_LEN) {
            return "Slug must be " + MIN_LEN + "–" + MAX_LEN + " characters";
        }
        if (!SLUG.matcher(slug).matches()) {
            return "Use lowercase letters, numbers, hyphens; start with a letter; end with letter/number";
        }
        if (slug.contains("--")) {
            return "Consecutive hyphens are not allowed";
        }
        if (RESERVED.contains(slug)) {
            return "This subdomain is reserved";
        }
        if (slug.matches("cloudbase\\d{4}")) {
            return "This format is reserved for automatic random URLs";
        }
        // Covers cloudbase+digits (automatic URLs) and look-alikes such as cloudbase-login or login-cloudbase.
        if (slug.contains("cloudbase") || slug.contains("c1oudbase") || slug.contains("cloud-base")) {
            return "Subdomains containing the platform name are reserved";
        }
        return null;
    }

    private static String nullToEmpty(String v) {
        return v == null ? "" : v;
    }
}
