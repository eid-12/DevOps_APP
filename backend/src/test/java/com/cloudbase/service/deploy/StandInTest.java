package com.cloudbase.service.deploy;

import com.cloudbase.entity.ProjectEntity;
import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.model.ServiceSourceType;
import com.cloudbase.portainer.ComposeGenerator;
import com.cloudbase.portainer.ContainerClient;
import com.cloudbase.portainer.ContainerDetails;
import com.cloudbase.portainer.EdgeRouter;
import com.cloudbase.service.domain.TenantRoutingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** An update never sends a visitor to a version that does not answer, and never leaves its helper behind. */
class StandInTest {

    private static final String HOST = "app.example.test";
    private static final Runnable WANTED = () -> { };

    private final ComposeGenerator compose = mock(ComposeGenerator.class);
    private final ContainerClient containers = mock(ContainerClient.class);
    private final EdgeRouter edge = mock(EdgeRouter.class);
    private final TenantRoutingService routing = mock(TenantRoutingService.class);
    private final StandIn standIn = new StandIn(compose, containers, edge, routing, 50, 1, 0, 20);
    private final ServiceEntity app = ServiceEntity.builder().id("s").name("web").sourceType(ServiceSourceType.DOCKER)
            .portainerStackId(7).project(ProjectEntity.builder().id("p").ownerId("u").name("p").build()).build();

    @BeforeEach
    void runningApp() {
        when(compose.resolveContainerName(app)).thenReturn("cb-s");
        when(compose.standInName(app)).thenReturn("cb-s-next");
        when(compose.resolveContainerPort(app)).thenReturn(80);
        when(compose.standIn(any(), any(), any())).thenReturn(Map.of("Image", "nginx:alpine"));
        when(containers.remove(any())).thenReturn(Mono.empty());
        when(containers.createFresh(any(), any(), anyBoolean())).thenReturn(Mono.empty());
        containerIs("running", 0);
        answers(200);
    }

    private void containerIs(String status, int exitCode) {
        when(containers.find("cb-s-next")).thenReturn(Mono.just(new ContainerDetails(null,
                new ContainerDetails.State(status, "running".equals(status), exitCode, ""), null, null, null)));
    }

    private void answers(Integer first, Integer... next) {
        Mono<Integer>[] later = new Mono[next.length];
        for (int i = 0; i < next.length; i++) later[i] = Mono.just(next[i]);
        when(edge.ask(any(), anyInt(), eq(HOST))).thenReturn(Mono.just(first), later);
    }

    private void takeOver() {
        standIn.takeOver(app, "v2", List.of(), HOST, WANTED, line -> { });
    }

    @Test
    void onlyAWebAppThatAnswersNowAndOwnsNoVolumeFits() {
        assertTrue(standIn.fits(app, HOST));
        answers(0);
        assertFalse(standIn.fits(app, HOST), "a worker, or an app that is down");
        answers(200);
        assertFalse(standIn.fits(app, null), "never deployed");
        app.setVolumeMountPath("/app/data");
        assertFalse(standIn.fits(app, HOST), "two versions must not write the same files");
        app.setVolumeMountPath(null);
        app.setSourceType(ServiceSourceType.DATABASE);
        assertFalse(standIn.fits(app, HOST));
    }

    @Test
    void visitorsMoveOnceTheNewVersionAnswers() {
        answers(0, 502, 200);
        takeOver();
        InOrder order = inOrder(containers, routing);
        order.verify(containers).remove("cb-s-next"); // left by an interrupted update
        order.verify(containers).createFresh(eq("cb-s-next"), any(), eq(true));
        order.verify(routing).detour("s", "cb-s-next");
    }

    @Test
    void aVersionThatOnlyReturnsErrorsGetsNoVisitor() {
        answers(500);
        assertEquals("App returned HTTP 500", assertThrows(IllegalStateException.class, this::takeOver).getMessage());
        verify(routing, never()).detour(any(), any());
    }

    @Test
    void aCrashedVersionIsReportedAtOnce() {
        containerIs("exited", 1);
        assertTrue(assertThrows(IllegalStateException.class, this::takeOver).getMessage().contains("exit=1"));
        verify(edge, never()).ask(any(), anyInt(), any());
        verify(routing, never()).detour(any(), any());
    }

    @Test
    void itStaysWhileTheRoutesStillPointToIt() {
        doThrow(new IllegalStateException("edge down")).when(routing).endDetour("s");
        standIn.retire(app);
        verify(containers, never()).remove(any());
    }

    @Test
    void itIsRemovedOnceVisitorsAreBack() {
        when(routing.endDetour("s")).thenReturn(true);
        standIn.retire(app);
        InOrder order = inOrder(routing, containers);
        order.verify(routing).endDetour("s");
        order.verify(containers).remove("cb-s-next");
    }

    @Test
    void anErrorPageIsAnAnswerButSilenceIsNot() {
        when(edge.ask(any(), anyInt(), any())).thenReturn(Mono.just(EdgeRouter.NO_ANSWER), Mono.just(500));
        assertTrue(standIn.answersSoon("cb-s", app, "app.example.test", () -> { }));
        when(edge.ask(any(), anyInt(), any())).thenReturn(Mono.just(EdgeRouter.NO_ANSWER));
        assertFalse(standIn.answersSoon("cb-s", app, "app.example.test", () -> { }));
    }
}
