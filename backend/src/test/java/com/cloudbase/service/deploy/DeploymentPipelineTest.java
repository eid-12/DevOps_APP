package com.cloudbase.service.deploy;

import com.cloudbase.portainer.PortainerStack;
import com.cloudbase.entity.DeploymentEntity;
import com.cloudbase.entity.ProjectEntity;
import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.model.DeploymentStatus;
import com.cloudbase.model.ServiceSourceType;
import com.cloudbase.model.ServiceStatus;
import com.cloudbase.portainer.ComposeGenerator;
import com.cloudbase.portainer.EdgeRouter;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The order and the exits of a deploy: nothing starts before isolation is proven, cancelling leaves nothing behind. */
class DeploymentPipelineTest {

    private final DeploymentRepository deployments = mock(DeploymentRepository.class);
    private final ServiceRepository services = mock(ServiceRepository.class);
    private final DeploymentRecorder recorder = mock(DeploymentRecorder.class);
    private final ServiceVariableResolver variables = mock(ServiceVariableResolver.class);
    private final ImageGate images = mock(ImageGate.class);
    private final AppHealthProbe probe = mock(AppHealthProbe.class);
    private final ComposeGenerator compose = mock(ComposeGenerator.class);
    private final StackClient stacks = mock(StackClient.class);
    private final ContainerClient containers = mock(ContainerClient.class);
    private final NetworkClient networks = mock(NetworkClient.class);
    private final EdgeRouter edge = mock(EdgeRouter.class);
    private final TenantIsolationVerifier isolation = mock(TenantIsolationVerifier.class);
    private final TenantRoutingService routing = mock(TenantRoutingService.class);
    private final PlatformDomainService domains = mock(PlatformDomainService.class);
    private final ContainerRuntimeService runtime = mock(ContainerRuntimeService.class);
    private final DeployOutcomeNotifier notifier = mock(DeployOutcomeNotifier.class);
    private final StandIn standIns = mock(StandIn.class);
    private final DatabaseReadiness databases = mock(DatabaseReadiness.class);
    private final DeployWorker worker = mock(DeployWorker.class);
    private final DeploymentPipeline pipeline = new DeploymentPipeline(deployments, services, recorder, variables,
            images, probe, compose, stacks, containers, networks, edge, isolation, routing, domains, runtime, notifier,
            mock(DockerJanitor.class), worker, new ServiceLocks(), standIns, databases,
            new TransactionTemplate(mock(PlatformTransactionManager.class)), 0);

    private final ServiceEntity app = ServiceEntity.builder().id("s").name("web").sourceType(ServiceSourceType.GITHUB)
            .status(ServiceStatus.BUILDING).latestDeploymentId("d").envVars(Map.of())
            .project(ProjectEntity.builder().id("p").ownerId("u").name("p").build()).build();

    @BeforeEach
    void healthyHost() {
        doAnswer(call -> {
            call.<Runnable>getArgument(0).run(); // on this thread, so the test sees the result
            return null;
        }).when(worker).submit(any());
        when(deployments.findByIdForUpdate("d")).thenReturn(Optional.of(DeploymentEntity.builder().id("d").serviceId("s")
                .status(DeploymentStatus.QUEUED).composeSnapshot("services: {}").build()));
        when(services.findByIdWithProject("s")).thenReturn(Optional.of(app));
        when(compose.generateCompose(any(), any(), any())).thenReturn("services: {}");
        when(compose.projectNetworkName("p")).thenReturn("cb-p");
        when(compose.resolveContainerName(app)).thenReturn("cb-s");
        when(variables.resolveReferences(any(), any())).thenReturn(new ServiceVariableResolver.Resolved(List.of(), List.of()));
        when(recorder.isInFlight("d")).thenReturn(true);
        when(recorder.succeeded(any(), any(), any())).thenReturn(true);
        when(recorder.failed(any(), any(), any(), anyBoolean())).thenReturn(true);
        when(edge.ensureEdge()).thenReturn(Mono.empty());
        when(edge.edgeName()).thenReturn("edge");
        when(networks.ensureProjectNetwork(any(), any())).thenReturn(Mono.empty());
        isolationIs(TenantIsolationVerifier.Result.PROTECTED);
        when(stacks.upsert(any(), any(), any(), any(), anyBoolean())).thenReturn(Mono.just(new PortainerStack(7, "cb-p-s", 1, null, null, null)));
        when(containers.waitUntilRunning(any(), anyInt(), anyLong())).thenReturn(Mono.empty());
        when(domains.primaryHost(app)).thenReturn("app.example.test");
    }

    private void isolationIs(TenantIsolationVerifier.Result result) {
        when(isolation.verify("cb-p")).thenReturn(new TenantIsolationVerifier.Outcome(result, "probe"));
    }

    private void verifyNothingStarted() {
        verify(stacks, never()).upsert(any(), any(), any(), any(), anyBoolean());
    }

    @Test
    void aHealthyDeployRoutesTheAppAndChecksItsAddress() {
        pipeline.enqueue("s", "d");
        verify(recorder).stackAccepted("s", "d", 7);
        verify(routing).routeNow("s");
        verify(probe).requireAnswering("app.example.test");
        verify(notifier).succeeded("s");
        verify(recorder, never()).failed(any(), any(), any(), anyBoolean());
    }

    @Test
    void aDatabaseIsLiveOnlyOnceItTakesConnections() {
        app.setSourceType(ServiceSourceType.DATABASE);
        when(databases.await(eq(app), eq("cb-s"), any())).thenReturn(true);
        pipeline.enqueue("s", "d");
        InOrder order = inOrder(stacks, databases, recorder);
        order.verify(stacks).upsert(any(), any(), any(), any(), anyBoolean());
        order.verify(databases).await(eq(app), eq("cb-s"), any());
        order.verify(recorder).succeeded(any(), any(), any());
        verify(routing, never()).routeNow(any());
    }

    @Test
    void aDatabaseThatStopsWhileItPreparesFailsTheDeploy() {
        app.setSourceType(ServiceSourceType.DATABASE);
        when(databases.await(any(), any(), any())).thenThrow(new IllegalStateException("Container is exited (exit code 1)"));
        pipeline.enqueue("s", "d");
        verify(recorder).failed("s", "d", "Container is exited (exit code 1)", false);
    }

    @Test
    void withoutProvenIsolationNothingStarts() {
        isolationIs(TenantIsolationVerifier.Result.UNVERIFIED);
        pipeline.enqueue("s", "d");
        verifyNothingStarted();
        verify(recorder).failed(eq("s"), eq("d"), contains("tenant network isolation"), eq(false));
        verify(notifier).failed(eq("s"), any(), eq(false));
    }

    @Test
    void aMissingImageEndsTheDeployBeforeTheHostChanges() {
        doThrow(new DeployRefusedException("Docker image not found")).when(images).requireReady(any(), any(), any());
        pipeline.enqueue("s", "d");
        verify(networks, never()).ensureProjectNetwork(any(), any());
        verifyNothingStarted();
        verify(recorder).failed("s", "d", "Docker image not found", false);
    }

    @Test
    void cancellingBeforeTheStackLeavesTheRunningVersionAlone() {
        when(recorder.isInFlight("d")).thenReturn(false);
        app.setStatus(ServiceStatus.STOPPED);
        pipeline.enqueue("s", "d");
        verifyNothingStarted();
        verify(runtime, never()).stop(any());
        verify(recorder, never()).failed(any(), any(), any(), anyBoolean());
    }

    @Test
    void stoppingWhileTheStackStartsStopsWhatItStarted() {
        when(recorder.isInFlight("d")).thenReturn(true, true, false);
        app.setStatus(ServiceStatus.STOPPED);
        pipeline.enqueue("s", "d");
        verify(recorder).stackAccepted("s", "d", 7);
        verify(runtime).stop(app);
        verify(recorder, never()).succeeded(any(), any(), any());
    }

    @Test
    void anAppThatDoesNotAnswerFailsTheDeploy() {
        doThrow(new IllegalStateException("App not reachable")).when(probe).requireAnswering(any());
        pipeline.enqueue("s", "d");
        verify(recorder).failed("s", "d", "App not reachable", false);
        verify(recorder, never()).succeeded(any(), any(), any());
    }

    @Test
    void aShutdownDoesNotFailTheDeploySoItCanResume() {
        when(worker.isStopping()).thenReturn(true);
        when(stacks.upsert(any(), any(), any(), any(), anyBoolean()))
                .thenReturn(Mono.error(new IllegalStateException("interrupted")));
        pipeline.enqueue("s", "d");
        verify(recorder, never()).failed(any(), any(), any(), anyBoolean());
    }

    @Test
    void visitorsAreOnTheNewVersionBeforeTheOldContainerIsReplaced() {
        when(standIns.fits(app, "app.example.test")).thenReturn(true);
        pipeline.enqueue("s", "d");
        InOrder order = inOrder(standIns, stacks, probe);
        order.verify(standIns).takeOver(eq(app), any(), any(), eq("app.example.test"), any(), any());
        order.verify(stacks).upsert(any(), any(), any(), any(), anyBoolean());
        order.verify(standIns).requireAnswer(eq("cb-s"), eq(app), eq("app.example.test"), any());
        order.verify(standIns).retire(app);
        order.verify(probe).requireAnswering("app.example.test");
        verify(notifier).succeeded("s");
    }

    @Test
    void aBrokenNewVersionLeavesTheRunningOneAlone() {
        when(standIns.fits(app, "app.example.test")).thenReturn(true);
        doThrow(new IllegalStateException("App returned HTTP 500")).when(standIns).takeOver(any(), any(), any(), any(), any(), any());
        pipeline.enqueue("s", "d");
        verifyNothingStarted();
        verify(standIns).retire(app);
        verify(recorder).failed("s", "d", "App returned HTTP 500", true);
        verify(notifier).failed("s", "App returned HTTP 500", true);
    }

    @Test
    void aFailedReplacementLeavesNoStandInBehind() {
        when(standIns.fits(app, "app.example.test")).thenReturn(true);
        when(stacks.upsert(any(), any(), any(), any(), anyBoolean())).thenReturn(Mono.error(new IllegalStateException("host gone")));
        pipeline.enqueue("s", "d");
        verify(standIns).retire(app);
        verify(recorder).failed("s", "d", "host gone", false);
    }

    @Test
    void cancellingWhileTheNewVersionStartsKeepsTheOldOne() {
        when(standIns.fits(app, "app.example.test")).thenReturn(true);
        doAnswer(call -> {
            when(recorder.isInFlight("d")).thenReturn(false);
            call.<Runnable>getArgument(4).run();
            return null;
        }).when(standIns).takeOver(any(), any(), any(), any(), any(), any());
        pipeline.enqueue("s", "d");
        verifyNothingStarted();
        verify(standIns).retire(app);
        verify(recorder, never()).failed(any(), any(), any(), anyBoolean());
    }

    @Test
    void anImageThatAnswersNobodyIsLiveWithAWarning() {
        app.setSourceType(ServiceSourceType.DOCKER);
        when(compose.resolveContainerPort(app)).thenReturn(9999);
        pipeline.enqueue("s", "d");
        verify(recorder).stage(eq("d"), eq(DeploymentStatus.DEPLOYING), any(), contains("nothing answers on port 9999"));
        verify(recorder).succeeded(any(), any(), any());
    }
}
