package com.cloudbase.config;

import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.model.ServiceSourceType;
import com.cloudbase.repository.ServiceRepository;
import com.cloudbase.service.domain.PlatformDomainService;
import com.cloudbase.service.domain.TenantRoutingService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

/**
 * At startup: every app has a valid platform address, no database has a public one, and the proxy hosts match.
 * Keeps each account's vanity name.
 */
@Component
public class OpaqueDomainMigrator implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(OpaqueDomainMigrator.class);

    private final ServiceRepository services;
    private final PlatformDomainService domains;
    private final TenantRoutingService routing;

    public OpaqueDomainMigrator(ServiceRepository services, PlatformDomainService domains, TenantRoutingService routing) {
        this.services = services;
        this.domains = domains;
        this.routing = routing;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        List<String> apps = new ArrayList<>();
        for (ServiceEntity service : services.findAllWithProject()) {
            if (service.getSourceType() == ServiceSourceType.DATABASE) {
                service.setSubdomain(null);
                service.setCustomDomain(null);
                continue;
            }
            domains.ensurePlatformDomain(service);
            apps.add(service.getId());
        }
        routing.routeAllAfterCommit(apps);
        log.info("Checked the public addresses of {} app(s)", apps.size());
    }
}
