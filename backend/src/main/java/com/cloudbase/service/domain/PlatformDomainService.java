package com.cloudbase.service.domain;

import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.entity.UserEntity;
import com.cloudbase.model.ServiceSourceType;
import com.cloudbase.repository.ServiceRepository;
import com.cloudbase.repository.UserRepository;
import com.cloudbase.service.PlatformSettingsService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Names a service on the platform's own domain. Every app gets a random one, cloudbase{4 digits}.{base domain},
 * unless its account's one vanity name points at it. Only reads and writes names; routing them is
 * {@link TenantRoutingService}.
 */
@Service
public class PlatformDomainService {

    private static final Logger log = LoggerFactory.getLogger(PlatformDomainService.class);
    private static final int ALLOCATION_ATTEMPTS = 64;

    private final PlatformSettingsService settings;
    private final ServiceRepository services;
    private final UserRepository users;

    public PlatformDomainService(PlatformSettingsService settings, ServiceRepository services, UserRepository users) {
        this.settings = settings;
        this.services = services;
        this.users = users;
    }

    public String baseDomain() {
        String domain = settings.get(PlatformSettingsService.BASE_DOMAIN);
        return domain == null || domain.isBlank() ? "cloudbase.website" : domain.trim().toLowerCase(Locale.ROOT);
    }

    /** A free random platform hostname. */
    public String allocate(String forServiceId) {
        for (int attempt = 0; attempt < ALLOCATION_ATTEMPTS; attempt++) {
            String fqdn = "cloudbase" + ThreadLocalRandom.current().nextInt(1000, 10000) + "." + baseDomain();
            if (!isTakenByOther(fqdn, forServiceId)) {
                return fqdn;
            }
        }
        // Handing out a name another service holds would send its visitors to the wrong app.
        log.error("No free platform hostname after {} attempts", ALLOCATION_ATTEMPTS);
        throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                "Could not assign an address right now. Please try again.");
    }

    /** Whether another service already answers on this hostname, as a platform or a custom domain. */
    public boolean isTakenByOther(String host, String serviceId) {
        return services.findBySubdomainIgnoreCase(host).filter(s -> !s.getId().equals(serviceId)).isPresent()
                || services.findByCustomDomainIgnoreCase(host).filter(s -> !s.getId().equals(serviceId)).isPresent();
    }

    /** True only for the random format: cloudbase{exactly 4 digits}[.baseDomain]. */
    public boolean isRandomName(String subdomain) {
        if (subdomain == null || subdomain.isBlank()) {
            return false;
        }
        String host = subdomain.trim().toLowerCase(Locale.ROOT);
        String suffix = "." + baseDomain();
        String slug = host.endsWith(suffix) ? host.substring(0, host.length() - suffix.length()) : host;
        return slug.matches("cloudbase\\d{4}");
    }

    /** Whether the service currently answers on its account's claimed vanity name. */
    public boolean holdsVanityName(ServiceEntity service) {
        if (service.getProject() == null || service.getProject().getOwnerId() == null) {
            return false;
        }
        UserEntity owner = users.findById(service.getProject().getOwnerId()).orElse(null);
        return owner != null
                && owner.getVanitySlug() != null && !owner.getVanitySlug().isBlank()
                && service.getId().equals(owner.getVanityServiceId())
                && (owner.getVanitySlug().trim() + "." + baseDomain()).equalsIgnoreCase(platformHost(service));
    }

    /** Gives an app without a valid platform hostname one. Must run in a transaction that owns the entity. */
    public void ensurePlatformDomain(ServiceEntity service) {
        if (service.getSourceType() == ServiceSourceType.DATABASE || holdsVanityName(service)) {
            return;
        }
        if (isRandomName(service.getSubdomain())) {
            service.setSubdomain(platformHost(service)); // a bare name becomes the full hostname
        } else {
            service.setSubdomain(allocate(service.getId()));
            log.info("Assigned platform domain {} -> {}", service.getId(), service.getSubdomain());
        }
        services.save(service);
    }

    /** Every public hostname of an app; empty for a database or an app without a name yet. */
    public List<String> hostsOf(ServiceEntity service) {
        List<String> hosts = new ArrayList<>();
        if (service.getSourceType() == ServiceSourceType.DATABASE) {
            return hosts;
        }
        String platform = platformHost(service);
        if (platform != null) {
            hosts.add(platform);
        }
        String custom = customHost(service);
        if (custom != null && !hosts.contains(custom)) {
            hosts.add(custom);
        }
        return hosts;
    }

    /** The hostname visitors use: the custom domain when there is one. Null when the app has no name yet. */
    public String primaryHost(ServiceEntity service) {
        String custom = customHost(service);
        return custom != null ? custom : platformHost(service);
    }

    private String platformHost(ServiceEntity service) {
        if (service.getSubdomain() == null || service.getSubdomain().isBlank()) {
            return null;
        }
        String name = service.getSubdomain().trim().toLowerCase(Locale.ROOT);
        return name.contains(".") ? name : name + "." + baseDomain();
    }

    private static String customHost(ServiceEntity service) {
        String custom = service.getCustomDomain();
        return custom == null || custom.isBlank() ? null : custom.trim().toLowerCase(Locale.ROOT);
    }
}
