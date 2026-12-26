package com.cloudbase.service.domain;

import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.model.ServiceSourceType;
import com.cloudbase.npm.NpmClient;
import com.cloudbase.portainer.ComposeGenerator;
import com.cloudbase.portainer.EdgeRouter;
import com.cloudbase.portainer.NetworkClient;
import com.cloudbase.repository.ServiceRepository;
import com.cloudbase.service.support.AfterCommit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Makes public hostnames reach tenant containers: the reverse proxy forwards every tenant hostname to the edge, and
 * the edge routes by Host to the right container. Reads names from the database; never decides them.
 */
@Service
public class TenantRoutingService {

    private static final Logger log = LoggerFactory.getLogger(TenantRoutingService.class);
    private static final int EDGE_PORT = 80;
    private static final Duration PROXY_TIMEOUT = Duration.ofSeconds(30);
    private static final Duration EDGE_TIMEOUT = Duration.ofSeconds(60);
    private static final Duration RECONCILE_TIMEOUT = Duration.ofSeconds(90);

    private final ServiceRepository services;
    private final PlatformDomainService domains;
    private final ComposeGenerator compose;
    private final NpmClient npm;
    private final EdgeRouter edge;
    private final NetworkClient networks;
    private final TransactionTemplate transactions;
    /** The table is read and written under one lock, so an older read can never overwrite a newer table. */
    private final ReentrantLock edgeTable = new ReentrantLock();
    /** service id -> container that serves it while its own is replaced. In memory: a restart routes to its own again. */
    private final Map<String, String> detours = new ConcurrentHashMap<>();

    public TenantRoutingService(ServiceRepository services, PlatformDomainService domains, ComposeGenerator compose,
                                NpmClient npm, EdgeRouter edge, NetworkClient networks,
                                TransactionTemplate transactions) {
        this.services = services;
        this.domains = domains;
        this.compose = compose;
        this.npm = npm;
        this.edge = edge;
        this.networks = networks;
        this.transactions = transactions;
    }

    /**
     * Bring one service's public routing in line with its committed domains, and wait for it. Does nothing for a
     * database or an app that was never deployed (its first deploy routes it).
     *
     * @throws RuntimeException when a step fails, so callers can undo a change or fail a deploy
     */
    public void routeNow(String serviceId) {
        routeProxy(serviceId);
        refreshEdge();
    }

    /** {@link #routeNow} in the background once the current transaction commits; a failure is logged and reconciled later. */
    public void routeAfterCommit(String serviceId) {
        AfterCommit.run(() -> Schedulers.boundedElastic().schedule(() -> {
            try {
                routeNow(serviceId);
            } catch (RuntimeException e) {
                log.error("Routing {} failed: {}", serviceId, e.getMessage());
            }
        }));
    }

    /** Refresh the proxy hosts of several services one after the other, then the edge once. */
    public void routeAllAfterCommit(List<String> serviceIds) {
        AfterCommit.run(() -> Schedulers.boundedElastic().schedule(() -> {
            for (String id : serviceIds) {
                try {
                    routeProxy(id);
                } catch (RuntimeException e) {
                    log.warn("Refreshing the proxy host of {} failed: {}", id, e.getMessage());
                }
            }
            reconcileEdge();
        }));
    }

    private void routeProxy(String serviceId) {
        ServiceEntity service = services.findByIdWithProject(serviceId).orElse(null);
        if (service == null || service.getPortainerStackId() == null || !npm.isEnabled()) {
            return;
        }
        List<String> hosts = domains.hostsOf(service);
        if (hosts.isEmpty()) {
            return;
        }
        Integer hostId = npm.upsertProxyHost(service.getNpmProxyHostId(), hosts, edge.edgeName(), EDGE_PORT)
                .block(PROXY_TIMEOUT);
        if (hostId != null && !hostId.equals(service.getNpmProxyHostId())) {
            transactions.executeWithoutResult(tx -> services.findById(serviceId).ifPresent(s -> {
                s.setNpmProxyHostId(hostId);
                services.save(s);
            }));
        }
    }

    /** Sends an app's visitors to another container until {@link #endDetour}. */
    public void detour(String serviceId, String container) {
        detours.put(serviceId, container);
        try {
            refreshEdge();
        } catch (RuntimeException e) {
            detours.remove(serviceId);
            throw e;
        }
    }

    /** @return whether there was one; its visitors are back on the service's own container */
    public boolean endDetour(String serviceId) {
        if (detours.remove(serviceId) == null) {
            return false;
        }
        refreshEdge();
        return true;
    }

    private void refreshEdge() {
        edgeTable.lock();
        try {
            edge.writeRoutes(currentRoutes()).block(EDGE_TIMEOUT);
        } finally {
            edgeTable.unlock();
        }
    }

    /** hostname -> container:port for every app. */
    private Map<String, String> currentRoutes() {
        Map<String, String> routes = new TreeMap<>();
        for (ServiceEntity service : services.findAllWithProject()) {
            if (service.getSourceType() == ServiceSourceType.DATABASE) continue;
            String upstream = detours.getOrDefault(service.getId(), compose.resolveContainerName(service)) + ":" + compose.resolveContainerPort(service);
            domains.hostsOf(service).forEach(host -> routes.put(host, upstream));
        }
        return routes;
    }

    /**
     * Keeps tenant routing working when the edge, its network or the proxy's link to it was recreated: the edge
     * exists and runs, joins every project network that holds an app, and has the current routes.
     */
    @Scheduled(fixedDelayString = "${cloudbase.edge.reconcile-ms:120000}",
            initialDelayString = "${cloudbase.edge.reconcile-initial-ms:40000}")
    public void reconcileEdge() {
        List<String> projects = services.findProjectIdsWithDeployedApps();
        if (projects.isEmpty()) {
            return;
        }
        try {
            edge.retireIfOutdated().onErrorResume(e -> Mono.just(false))
                    .then(edge.ensureEdge())
                    .thenMany(Flux.fromIterable(projects).concatMap(id -> networks
                            .ensureProjectNetwork(compose.projectNetworkName(id), edge.edgeName())
                            .onErrorResume(e -> Mono.empty())))
                    .then()
                    .block(RECONCILE_TIMEOUT);
            refreshEdge();
        } catch (RuntimeException e) {
            log.warn("Edge reconcile failed: {}", e.getMessage());
        }
    }
}
