package com.cloudbase.service.deploy;

import com.cloudbase.entity.DeploymentEntity;
import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.model.DeploymentStatus;
import com.cloudbase.model.ServiceSourceType;
import com.cloudbase.model.ServiceStatus;
import com.cloudbase.portainer.ComposeGenerator;
import com.cloudbase.portainer.EdgeRouter;
import com.cloudbase.portainer.PortainerStack;
import com.cloudbase.portainer.StackClient;
import com.cloudbase.portainer.ContainerClient;
import com.cloudbase.portainer.NetworkClient;
import com.cloudbase.portainer.TenantIsolationVerifier;
import com.cloudbase.repository.DeploymentRepository;
import com.cloudbase.repository.ServiceRepository;
import com.cloudbase.service.ContainerRuntimeService;
import com.cloudbase.service.DockerJanitor;
import com.cloudbase.service.domain.PlatformDomainService;
import com.cloudbase.service.domain.TenantRoutingService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import reactor.core.Exceptions;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * Carries out one recorded deployment on the host, step by step: image, project network, isolation proof, stack,
 * container, public address. Runs on a {@link DeployWorker} thread and holds no database transaction while it waits
 * for Docker, GitHub or the app. Every step can be repeated, so an interrupted deployment is simply run again.
 */
@Component
class DeploymentPipeline {

    private static final Logger log = LoggerFactory.getLogger(DeploymentPipeline.class);
    private static final Duration NETWORK_TIMEOUT = Duration.ofSeconds(75);
    private static final Duration STACK_TIMEOUT = Duration.ofMinutes(10);
    private static final Duration START_TIMEOUT = Duration.ofMinutes(2);
    private static final int START_CHECKS = 12;
    private static final long START_CHECK_DELAY_MS = 2500;

    private final DeploymentRepository deployments;
    private final ServiceRepository services;
    private final DeploymentRecorder recorder;
    private final ServiceVariableResolver variables;
    private final ImageGate images;
    private final AppHealthProbe probe;
    private final ComposeGenerator compose;
    private final StackClient stacks;
    private final ContainerClient containers;
    private final NetworkClient networks;
    private final EdgeRouter edge;
    private final TenantIsolationVerifier isolation;
    private final TenantRoutingService routing;
    private final PlatformDomainService domains;
    private final ContainerRuntimeService runtime;
    private final DeployOutcomeNotifier notifier;
    private final DockerJanitor janitor;
    private final DeployWorker worker;
    private final ServiceLocks locks;
    private final StandIn standIns;
    private final DatabaseReadiness databases;
    private final TransactionTemplate transactions;
    private final Duration settleTime;

    DeploymentPipeline(DeploymentRepository deployments, ServiceRepository services, DeploymentRecorder recorder,
                       ServiceVariableResolver variables, ImageGate images, AppHealthProbe probe,
                       ComposeGenerator compose, StackClient stacks, ContainerClient containers, NetworkClient networks, EdgeRouter edge,
                       TenantIsolationVerifier isolation, TenantRoutingService routing, PlatformDomainService domains,
                       ContainerRuntimeService runtime, DeployOutcomeNotifier notifier, DockerJanitor janitor,
                       DeployWorker worker, ServiceLocks locks, StandIn standIns, DatabaseReadiness databases,
                       TransactionTemplate transactions,
                       @Value("${cloudbase.deploy.settle-ms:4000}") long settleMs) {
        this.deployments = deployments;
        this.services = services;
        this.recorder = recorder;
        this.variables = variables;
        this.images = images;
        this.probe = probe;
        this.compose = compose;
        this.stacks = stacks;
        this.containers = containers;
        this.networks = networks;
        this.edge = edge;
        this.isolation = isolation;
        this.routing = routing;
        this.domains = domains;
        this.runtime = runtime;
        this.notifier = notifier;
        this.janitor = janitor;
        this.worker = worker;
        this.locks = locks;
        this.standIns = standIns;
        this.databases = databases;
        this.transactions = transactions;
        this.settleTime = Duration.ofMillis(settleMs);
    }

    /** Everything the steps need, read once so they work on one consistent picture. */
    private record Job(ServiceEntity service, DeploymentEntity deployment, List<Map<String, String>> env,
                       List<String> unresolved) {
    }

    /** The deployment was cancelled or replaced while it ran; there is nothing left to do or report. */
    private static final class NoLongerWantedException extends RuntimeException {
        /** Whether this deployment may already have started a container. */
        private final boolean stackStarted;

        NoLongerWantedException(boolean stackStarted) {
            this.stackStarted = stackStarted;
        }
    }

    /** The new version failed before anything was replaced: visitors are still on the version before it. */
    private static final class PreviousVersionKeptException extends RuntimeException {
        PreviousVersionKeptException(RuntimeException cause) {
            super(cause);
        }
    }

    /** Hands a committed deployment to the worker threads. */
    void enqueue(String serviceId, String deploymentId) {
        try {
            // One at a time per service: a replaced deploy finishes its current step before the next one starts.
            worker.submit(() -> locks.run(serviceId, () -> run(serviceId, deploymentId)));
        } catch (TaskRejectedException e) {
            if (!worker.isStopping()) {
                // On another thread: the caller's transaction has just completed and cannot be written to any more.
                Schedulers.boundedElastic().schedule(() -> fail(serviceId, deploymentId,
                        "Too many deploys are waiting right now. Try again in a few minutes.", false));
            }
        }
    }

    private void run(String serviceId, String deploymentId) {
        try {
            Job job = transactions.execute(tx -> load(serviceId, deploymentId));
            deploy(job);
            if (recorder.succeeded(serviceId, deploymentId, job.service().getEnvVars())) {
                notifier.succeeded(serviceId);
                janitor.requestPass(); // the image this deploy replaced is now unused
            } else {
                stopIfNotWanted(serviceId, deploymentId);
            }
        } catch (PreviousVersionKeptException e) {
            endFailed(serviceId, deploymentId, e.getCause(), true);
        } catch (NoLongerWantedException e) {
            log.info("Deployment {} of {} was cancelled or replaced; stopping", deploymentId, serviceId);
            if (e.stackStarted) {
                stopIfNotWanted(serviceId, deploymentId);
            }
        } catch (Exception e) {
            endFailed(serviceId, deploymentId, e, false);
        }
    }

    private void endFailed(String serviceId, String deploymentId, Throwable error, boolean previousRuns) {
        if (worker.isStopping()) {
            log.info("Deployment {} interrupted by shutdown; it resumes after the restart", deploymentId);
            return;
        }
        Throwable cause = Exceptions.unwrap(error);
        fail(serviceId, deploymentId, cause.getMessage() == null ? cause.toString() : cause.getMessage(), previousRuns);
    }

    /** Reads the settings as they are now: they may have been edited while the deployment waited in the queue. */
    private Job load(String serviceId, String deploymentId) {
        DeploymentEntity deployment = deployments.findByIdForUpdate(deploymentId)
                .filter(d -> d.getStatus().isInFlight())
                .orElseThrow(() -> new NoLongerWantedException(false));
        ServiceEntity service = services.findByIdWithProject(serviceId)
                .orElseThrow(() -> new NoLongerWantedException(false));
        deployment.setComposeSnapshot(
                compose.generateCompose(service, service.getProject().getOwnerId(), deployment.getImageTag()));
        if (service.getSourceType() == ServiceSourceType.DOCKER) {
            deployment.setImage(compose.appImage(service, deployment.getImageTag()));
        }
        ServiceVariableResolver.Resolved resolved =
                variables.resolveReferences(service, compose.buildPortainerEnv(service, Map.of()));
        return new Job(service, deployment, resolved.env(), resolved.unresolved());
    }

    private void deploy(Job job) {
        ServiceEntity service = job.service();
        String deploymentId = job.deployment().getId();

        building(deploymentId, "Settings and variables prepared");
        if (!job.unresolved().isEmpty()) {
            building(deploymentId, "Warning: could not resolve " + String.join(", ", job.unresolved())
                    + ". Check the service name and key (deploy a database once to create its password).");
        }
        images.requireReady(service, job.deployment().getImageTag(), line -> building(deploymentId, line));

        requireWanted(deploymentId, false);
        deploying(deploymentId, "Starting your service…");
        recorder.serviceDeploying(service.getId(), deploymentId);
        prepareNetwork(service);

        requireWanted(deploymentId, false);
        if (startStandIn(job)) {
            try {
                replace(job, true);
            } finally {
                // On success visitors move to the container that stays; after a failure nothing must be left behind.
                standIns.retire(service);
            }
        } else {
            replace(job, false);
        }
        publish(service);
    }

    /** Replaces the service's own container and waits until the new one is ready for visitors. */
    private void replace(Job job, boolean standInServes) {
        ServiceEntity service = job.service();
        String deploymentId = job.deployment().getId();
        deploying(deploymentId, "Downloading the image if it is new, then starting the container…");
        startStack(job);
        if (service.getSourceType() == ServiceSourceType.DATABASE) {
            recorder.stage(deploymentId, DeploymentStatus.DEPLOYING, "verify", "Waiting until the database takes connections…");
            if (!databases.await(service, compose.resolveContainerName(service), () -> requireWanted(deploymentId, true))) {
                deploying(deploymentId, "The database runs, but it is still preparing its data. Give it a few more minutes.");
            }
            return;
        }
        recorder.stage(deploymentId, DeploymentStatus.DEPLOYING, "verify", "Configuring public URL and verifying the app…");
        // A Docker image may be a worker that never answers; an app built from GitHub, or one that answered before, does.
        if (standInServes || service.getSourceType() == ServiceSourceType.GITHUB) {
            standIns.requireAnswer(compose.resolveContainerName(service), service, address(service),
                    () -> requireWanted(deploymentId, true));
        } else if (!standIns.answersSoon(compose.resolveContainerName(service), service, address(service),
                () -> requireWanted(deploymentId, true))) {
            deploying(deploymentId, "Warning: nothing answers on port " + compose.resolveContainerPort(service)
                    + " yet. If this app has a web page, check the port in Settings and that it listens on 0.0.0.0.");
        }
    }

    /**
     * Where the app allows it, visitors move to the new version before the old one stops.
     *
     * @return whether a stand-in serves them now
     */
    private boolean startStandIn(Job job) {
        ServiceEntity service = job.service();
        String deploymentId = job.deployment().getId();
        String host = domains.primaryHost(service);
        if (!standIns.fits(service, host)) {
            return false;
        }
        try {
            standIns.takeOver(service, job.deployment().getImageTag(), job.env(), host,
                    () -> requireWanted(deploymentId, false), line -> deploying(deploymentId, line));
            return true;
        } catch (NoLongerWantedException e) {
            standIns.retire(service);
            throw e;
        } catch (RuntimeException e) {
            standIns.retire(service);
            throw new PreviousVersionKeptException(e);
        }
    }

    /**
     * The project network is prepared (and checked) before any workload is created. For apps the edge joins it so
     * it can route to them; the reverse proxy itself (with its admin listener) never does. Then the network's
     * isolation is proven by a probe before anything runs on it: no workload is created unless the host stops
     * tenant bridges from reaching published ports (fail closed).
     */
    private void prepareNetwork(ServiceEntity service) {
        String network = compose.projectNetworkName(service.getProject().getId());
        edge.ensureEdge()
                .then(networks.ensureProjectNetwork(network, edge.edgeName()))
                .block(NETWORK_TIMEOUT);
        TenantIsolationVerifier.Outcome outcome = isolation.verify(network);
        if (outcome.result() != TenantIsolationVerifier.Result.PROTECTED) {
            throw new DeployRefusedException("Deploy refused: tenant network isolation could not be confirmed on this host ("
                    + outcome.detail() + "). Nothing was deployed. An administrator must enable the egress guard "
                    + "(deploy/egress-guard) before tenant workloads can run.");
        }
    }

    private void startStack(Job job) {
        ServiceEntity service = job.service();
        String deploymentId = job.deployment().getId();
        PortainerStack stack = stacks.upsert(StackNames.of(service), job.deployment().getComposeSnapshot(),
                job.env(), service.getPortainerStackId(), ImageGate.stackShouldPull(service)).block(STACK_TIMEOUT);
        recorder.stackAccepted(service.getId(), deploymentId, stack == null ? null : stack.id());
        requireWanted(deploymentId, true);
        deploying(deploymentId, "Container created. Waiting for it to run…");
        String container = compose.resolveContainerName(service);
        containers.waitUntilRunning(container, START_CHECKS, START_CHECK_DELAY_MS).block(START_TIMEOUT);
        // An app that crashes on start runs for a moment before Docker restarts it: look again before calling it running.
        Mono.delay(settleTime).then(containers.waitUntilRunning(container, 1, START_CHECK_DELAY_MS)).block(START_TIMEOUT);
    }

    /** Gives an app its public address; one built from GitHub must also answer there before the deploy counts. */
    private void publish(ServiceEntity service) {
        if (service.getSourceType() == ServiceSourceType.DATABASE) {
            return;
        }
        String host = address(service);
        routing.routeNow(service.getId());
        if (service.getSourceType() == ServiceSourceType.GITHUB) {
            probe.requireAnswering(host);
        }
    }

    /** The hostname visitors use; an app gets one at its first deploy. */
    private String address(ServiceEntity service) {
        return transactions.execute(tx -> {
            ServiceEntity current = services.findByIdWithProject(service.getId()).orElseThrow(() -> new NoLongerWantedException(true));
            domains.ensurePlatformDomain(current);
            return domains.primaryHost(current);
        });
    }

    /**
     * Cancelling cannot stop a step that already reached Docker. If the owner stopped the service meanwhile, the
     * container that came up anyway is stopped too; a newer deploy instead takes it over.
     */
    private void stopIfNotWanted(String serviceId, String deploymentId) {
        ServiceEntity service = services.findByIdWithProject(serviceId).orElse(null);
        if (service == null || service.getStatus() != ServiceStatus.STOPPED
                || !deploymentId.equals(service.getLatestDeploymentId())) {
            return;
        }
        try {
            runtime.stop(service);
        } catch (RuntimeException e) {
            log.warn("Could not stop {} after its deploy was cancelled: {}", serviceId, e.getMessage());
        }
    }

    private void fail(String serviceId, String deploymentId, String rawError, boolean previousRuns) {
        try {
            if (recorder.failed(serviceId, deploymentId, rawError, previousRuns)) {
                notifier.failed(serviceId, rawError, previousRuns);
            }
        } catch (RuntimeException e) {
            log.error("Could not record the failure of deployment {} ({}): {}", deploymentId, rawError, e.toString());
        }
    }

    private void requireWanted(String deploymentId, boolean stackStarted) {
        if (!recorder.isInFlight(deploymentId)) {
            throw new NoLongerWantedException(stackStarted);
        }
    }

    private void building(String deploymentId, String message) {
        recorder.stage(deploymentId, DeploymentStatus.BUILDING, "building", message);
    }

    private void deploying(String deploymentId, String message) {
        recorder.stage(deploymentId, DeploymentStatus.DEPLOYING, "deploying", message);
    }

}
