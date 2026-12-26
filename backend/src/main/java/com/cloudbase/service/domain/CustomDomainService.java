package com.cloudbase.service.domain;

import com.cloudbase.dto.ProjectDtos.DomainCheckResponse;
import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.entity.UserEntity;
import com.cloudbase.model.ServiceSourceType;
import com.cloudbase.portainer.ComposeGenerator;
import com.cloudbase.repository.ServiceRepository;
import com.cloudbase.service.DomainOwnershipVerifier;
import com.cloudbase.service.support.AccessGuard;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;

/**
 * Hostnames users bring themselves. Asking for one is only a claim: nothing is routed, and other accounts may claim
 * the same name, until a DNS TXT record proves who owns it.
 */
@Service
public class CustomDomainService {

    private static final Logger log = LoggerFactory.getLogger(CustomDomainService.class);
    /** A requested domain must be proven within this time, or requested again. */
    static final Duration CLAIM_TTL = Duration.ofHours(72);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final AccessGuard access;
    private final ServiceRepository services;
    private final PlatformDomainService domains;
    private final TenantRoutingService routing;
    private final DomainOwnershipVerifier dns;
    private final ComposeGenerator compose;
    private final TransactionTemplate transactions;

    public CustomDomainService(AccessGuard access, ServiceRepository services, PlatformDomainService domains,
                               TenantRoutingService routing, DomainOwnershipVerifier dns, ComposeGenerator compose,
                               TransactionTemplate transactions) {
        this.access = access;
        this.services = services;
        this.domains = domains;
        this.routing = routing;
        this.dns = dns;
        this.compose = compose;
        this.transactions = transactions;
    }

    /** The state of a claim at the moment it was proven, to activate exactly that one or put it back. */
    private record Claim(String domain, String token, Instant requestedAt, String previousDomain, Instant previousVerifiedAt) {
        static Claim of(ServiceEntity s) {
            return new Claim(s.getCustomDomainPending(), s.getCustomDomainToken(), s.getCustomDomainRequestedAt(),
                    s.getCustomDomain(), s.getCustomDomainVerifiedAt());
        }

        boolean isStillOn(ServiceEntity s) {
            return domain.equals(s.getCustomDomainPending()) && token.equals(s.getCustomDomainToken());
        }

        void restoreOn(ServiceEntity s) {
            s.setCustomDomain(previousDomain);
            s.setCustomDomainVerifiedAt(previousVerifiedAt);
            s.setCustomDomainPending(domain);
            s.setCustomDomainToken(token);
            s.setCustomDomainRequestedAt(requestedAt);
        }
    }

    @Transactional(readOnly = true)
    public DomainCheckResponse check(String serviceId, UserEntity user, String domain) {
        ServiceEntity service = access.service(serviceId, user);
        if (service.getSourceType() == ServiceSourceType.DATABASE) {
            return new DomainCheckResponse("", false, "Databases are not publicly routed");
        }
        String host = Hostnames.normalize(domain);
        if (host.isBlank()) {
            return new DomainCheckResponse("", true, "Empty value clears the custom domain");
        }
        String problem = problemWith(host);
        if (problem != null) {
            return new DomainCheckResponse(host, false, problem);
        }
        if (host.equalsIgnoreCase(service.getCustomDomain())) {
            return new DomainCheckResponse(host, true, "Already assigned to this service");
        }
        return domains.isTakenByOther(host, serviceId)
                ? new DomainCheckResponse(host, false, "Domain already in use")
                : new DomainCheckResponse(host, true, "Available");
    }

    /** Starts a claim; an empty domain removes the current one. The current domain keeps working meanwhile. */
    @Transactional
    public ServiceEntity request(String serviceId, UserEntity user, String domain) {
        AccessGuard.requireCanManage(user);
        requireRoutable(access.service(serviceId, user));
        ServiceEntity service = access.lockedService(serviceId);
        domains.ensurePlatformDomain(service);

        String host = Hostnames.normalize(domain);
        if (host.isBlank()) {
            service.setCustomDomain(null);
            service.setCustomDomainVerifiedAt(null);
            clearClaim(service);
            routing.routeAfterCommit(serviceId);
            return service;
        }
        String problem = problemWith(host);
        if (problem != null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, problem);
        }
        if (host.equalsIgnoreCase(service.getCustomDomain())) {
            clearClaim(service);
            return service;
        }
        if (domains.isTakenByOther(host, serviceId)) {
            throw inUse();
        }
        if (!host.equals(service.getCustomDomainPending()) || isExpired(service)) {
            service.setCustomDomainPending(host);
            service.setCustomDomainToken(newToken());
            service.setCustomDomainRequestedAt(Instant.now());
        }
        return service;
    }

    /** Activates the claimed domain once its TXT record carries the service's token. */
    public ServiceEntity verify(String serviceId, UserEntity user) {
        AccessGuard.requireCanManage(user);
        // 1. Checks and the DNS proof, holding no transaction during the lookup.
        ServiceEntity current = access.service(serviceId, user);
        Claim claim = Claim.of(current);
        if (claim.domain() == null || claim.domain().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "No custom domain is waiting for verification");
        }
        if (isExpired(current)) {
            throw new ResponseStatusException(HttpStatus.GONE,
                    "This verification request expired. Save the domain again to get a new TXT value.");
        }
        if (domains.isTakenByOther(claim.domain(), serviceId)) {
            discard(serviceId, claim);
            throw inUse();
        }
        if (!dns.proves(claim.domain(), claim.token())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "TXT record not found yet. Add a TXT record named "
                    + DomainOwnershipVerifier.recordName(claim.domain()) + " with the value "
                    + DomainOwnershipVerifier.recordValue(claim.token()) + ", wait for DNS to update, then verify again.");
        }
        // 2. Activate, only if the claim is still the one that was proven. The unique index settles races.
        try {
            transactions.executeWithoutResult(tx -> activate(serviceId, claim));
        } catch (DataIntegrityViolationException e) {
            discard(serviceId, claim);
            throw inUse();
        }
        // 3. Route it now. If that fails, put the previous domain and the claim back and route those again.
        try {
            routing.routeNow(serviceId);
        } catch (RuntimeException e) {
            log.warn("Routing {} for {} failed; restoring the previous domain: {}", claim.domain(), serviceId, e.getMessage());
            restore(serviceId, claim);
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Ownership is proven, but " + claim.domain()
                    + " could not be routed right now. "
                    + (claim.previousDomain() == null ? "Nothing changed" : claim.previousDomain() + " stays active")
                    + "; verify again in a minute.");
        }
        return access.service(serviceId, user);
    }

    private void activate(String serviceId, Claim claim) {
        ServiceEntity service = access.lockedService(serviceId);
        if (!claim.isStillOn(service)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The domain request changed; verify again");
        }
        service.setCustomDomain(claim.domain());
        service.setCustomDomainVerifiedAt(Instant.now());
        clearClaim(service);
        if (service.getContainerName() == null) service.setContainerName(compose.resolveContainerName(service));
        if (service.getContainerPort() == null) service.setContainerPort(compose.resolveContainerPort(service));
        services.saveAndFlush(service);
    }

    private void restore(String serviceId, Claim claim) {
        transactions.executeWithoutResult(tx -> claim.restoreOn(access.lockedService(serviceId)));
        try {
            routing.routeNow(serviceId);
        } catch (RuntimeException e) {
            log.error("Restoring routes for {} also failed: {}", serviceId, e.getMessage());
        }
    }

    /**
     * A claim that lost to another service's active domain ends here, so a later claim gets a fresh token and TXT
     * values published for this one can never activate the domain afterwards.
     */
    private void discard(String serviceId, Claim claim) {
        transactions.executeWithoutResult(tx -> {
            ServiceEntity service = access.lockedService(serviceId);
            if (claim.isStillOn(service)) {
                clearClaim(service);
            }
        });
    }

    private String problemWith(String host) {
        String base = domains.baseDomain();
        if (host.equals(base) || host.endsWith("." + base)) {
            return "Use Custom domain for your own hostname, or claim your one vanity subdomain on the platform domain.";
        }
        return Hostnames.problem(host);
    }

    private static void requireRoutable(ServiceEntity service) {
        if (service.getSourceType() == ServiceSourceType.DATABASE) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Databases are not publicly routed");
        }
    }

    private static boolean isExpired(ServiceEntity service) {
        return service.getCustomDomainRequestedAt() == null
                || service.getCustomDomainRequestedAt().plus(CLAIM_TTL).isBefore(Instant.now());
    }

    private static void clearClaim(ServiceEntity service) {
        service.setCustomDomainPending(null);
        service.setCustomDomainToken(null);
        service.setCustomDomainRequestedAt(null);
    }

    private static String newToken() {
        byte[] token = new byte[16];
        RANDOM.nextBytes(token);
        return HexFormat.of().formatHex(token);
    }

    private static ResponseStatusException inUse() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "Domain already in use");
    }
}
