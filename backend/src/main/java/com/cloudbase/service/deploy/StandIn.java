package com.cloudbase.service.deploy;

import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.model.ServiceSourceType;
import com.cloudbase.portainer.ComposeGenerator;
import com.cloudbase.portainer.ContainerClient;
import com.cloudbase.portainer.ContainerDetails;
import com.cloudbase.portainer.EdgeRouter;
import com.cloudbase.service.domain.TenantRoutingService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Updates an app without a pause. Replacing a stack stops the old container before the new one is ready, so first a
 * temporary container (the stand-in) runs the new version next to the old one. Only once it answers do visitors go
 * to it, and only then is the service's own container replaced. A new version that does not work never receives a
 * visitor and the old one is not touched.
 */
@Component
class StandIn {

    private static final Logger log = LoggerFactory.getLogger(StandIn.class);
    private static final Duration CALL = Duration.ofSeconds(30);
    private static final Duration PULL_AND_START = Duration.ofMinutes(9);
    private static final int BROKEN = 500;

    private final ComposeGenerator compose;
    private final ContainerClient containers;
    private final EdgeRouter edge;
    private final TenantRoutingService routing;
    private final Duration answerWithin;
    private final Duration askEvery;
    private final Duration drain;
    private final Duration noticeWithin;

    StandIn(ComposeGenerator compose, ContainerClient containers, EdgeRouter edge, TenantRoutingService routing,
            @Value("${cloudbase.deploy.answer-within-ms:180000}") long answerWithinMs,
            @Value("${cloudbase.deploy.ask-every-ms:2000}") long askEveryMs,
            @Value("${cloudbase.deploy.drain-ms:5000}") long drainMs,
            @Value("${cloudbase.deploy.notice-within-ms:20000}") long noticeWithinMs) {
        this.compose = compose;
        this.containers = containers;
        this.edge = edge;
        this.routing = routing;
        this.answerWithin = Duration.ofMillis(answerWithinMs);
        this.askEvery = Duration.ofMillis(askEveryMs);
        this.drain = Duration.ofMillis(drainMs);
        this.noticeWithin = Duration.ofMillis(noticeWithinMs);
    }

    /**
     * Whether this service can be updated without a pause: a web app that answers right now. Two versions never share
     * a volume its owner declared, since most programs that keep files there expect to be the only one writing them.
     */
    boolean fits(ServiceEntity service, String host) {
        if (service.getSourceType() == ServiceSourceType.DATABASE || host == null || host.isBlank()
                || service.getPortainerStackId() == null) {
            return false;
        }
        if (service.getVolumeMountPath() != null && !service.getVolumeMountPath().isBlank()) {
            return false;
        }
        return works(ask(compose.resolveContainerName(service), service, host));
    }

    /**
     * Starts the new version, waits until it answers and sends visitors to it.
     *
     * @param stillWanted throws when the deployment was cancelled meanwhile
     * @throws RuntimeException when the new version does not work; visitors are still on the old one
     */
    void takeOver(ServiceEntity service, String imageTag, List<Map<String, String>> env, String host,
                  Runnable stillWanted, Consumer<String> progress) {
        String name = compose.standInName(service);
        progress.accept("Starting the new version next to the running one…");
        containers.remove(name).block(CALL); // left by an update that a restart of the API interrupted
        containers.createFresh(name, compose.standIn(service, imageTag, env), ImageGate.stackShouldPull(service))
                .block(PULL_AND_START);
        requireAnswer(name, service, host, stillWanted);
        routing.detour(service.getId(), name);
        pause(drain); // requests the old version is still working on
        progress.accept("The new version answers. Visitors now go to it while the old one is replaced…");
    }

    /**
     * Sends visitors back to the service's own container and removes the stand-in. While the routes cannot be written
     * it stays: visitors may still be on it, and the clean-up job removes it later.
     */
    void retire(ServiceEntity service) {
        try {
            if (routing.endDetour(service.getId())) {
                pause(drain);
            }
            containers.remove(compose.standInName(service)).block(CALL);
        } catch (RuntimeException e) {
            log.warn("The stand-in of {} is left for the clean-up job: {}", service.getId(), e.getMessage());
        }
    }

    /**
     * Waits until the container gives an answer that is not an error, at most as long as a slow app needs to start.
     *
     * @throws IllegalStateException when it does not, and as soon as the container has ended
     */
    void requireAnswer(String container, ServiceEntity service, String host, Runnable stillWanted) {
        long deadline = System.nanoTime() + answerWithin.toNanos();
        while (true) {
            stillWanted.run();
            requireAlive(container);
            int answer = ask(container, service, host);
            if (works(answer)) {
                return;
            }
            if (System.nanoTime() >= deadline) {
                throw new IllegalStateException(answer == EdgeRouter.NO_ANSWER
                        ? "App did not answer within " + answerWithin.toSeconds() + " s"
                        : "App returned HTTP " + answer);
            }
            pause(askEvery);
        }
    }

    /**
     * Whether anything answers on the app's port shortly after its start, an error page included. For images that may
     * well be workers without a web address: the answer is a hint for the owner, not a verdict on the deploy.
     */
    boolean answersSoon(String container, ServiceEntity service, String host, Runnable stillWanted) {
        long deadline = System.nanoTime() + noticeWithin.toNanos();
        while (ask(container, service, host) == EdgeRouter.NO_ANSWER) {
            if (System.nanoTime() >= deadline) {
                return false;
            }
            pause(askEvery);
            stillWanted.run();
        }
        return true;
    }

    private void requireAlive(String container) {
        ContainerDetails details = containers.find(container).block(CALL);
        if (details == null || !details.isRunning()) {
            throw new IllegalStateException("Container is " + (details == null ? "gone"
                    : details.status() + " (" + details.exitDetail() + ")"));
        }
    }

    private int ask(String container, ServiceEntity service, String host) {
        try {
            Integer status = edge.ask(container, compose.resolveContainerPort(service), host).block(CALL);
            return status == null ? EdgeRouter.NO_ANSWER : status;
        } catch (RuntimeException e) {
            log.debug("Asking {} failed: {}", container, e.getMessage());
            return EdgeRouter.NO_ANSWER;
        }
    }

    private static boolean works(int status) {
        return status != EdgeRouter.NO_ANSWER && status < BROKEN;
    }

    private static void pause(Duration time) {
        try {
            Thread.sleep(time.toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted");
        }
    }
}
