package com.cloudbase.service.deploy;

import com.cloudbase.dto.ProjectDtos.DeployServiceRequest;
import com.cloudbase.entity.DeploymentEntity;
import com.cloudbase.entity.ProjectEntity;
import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.entity.UserEntity;
import com.cloudbase.model.AccountStatus;
import com.cloudbase.model.DeploymentStatus;
import com.cloudbase.model.ServiceSourceType;
import com.cloudbase.model.UserRole;
import com.cloudbase.repository.DeploymentRepository;
import com.cloudbase.repository.ServiceRepository;
import com.cloudbase.service.support.AccessGuard;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.web.server.ResponseStatusException;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** One intent is one deploy: double clicks and redelivered webhooks join the attempt that already exists. */
class DeploymentServiceTest {

    private final AccessGuard access = mock(AccessGuard.class);
    private final DeploymentRepository deployments = mock(DeploymentRepository.class);
    private final DeploymentRecorder recorder = mock(DeploymentRecorder.class);
    private final DeploymentLauncher launcher = mock(DeploymentLauncher.class);
    private final DeploymentService service = new DeploymentService(access, deployments,
            mock(ServiceRepository.class), recorder, launcher);
    private final UserEntity owner = new UserEntity();
    private final ServiceEntity app = ServiceEntity.builder().id("s1").sourceDetails(new HashMap<>(Map.of("branch", "main")))
            .project(ProjectEntity.builder().id("p").ownerId("u1").name("p").build()).build();

    @BeforeEach
    void setUp() {
        owner.setId("u1");
        owner.setEmail("owner@example.test");
        owner.setRole(UserRole.USER);
        owner.setAccountStatus(AccountStatus.ACTIVE);
        owner.setDeploymentEnabled(true);
        when(access.lockedService("s1")).thenReturn(app);
        when(access.ownerOf(any())).thenReturn(owner);
        when(launcher.launch(any(), any())).thenReturn(DeploymentEntity.builder().id("new").build());
    }

    private static DeploymentEntity attempt(String id, String commit, String tag) {
        return DeploymentEntity.builder().id(id).serviceId("s1").status(DeploymentStatus.QUEUED).commitSha(commit)
                .imageTag(tag).composeSnapshot("services: {}").build();
    }

    private void delivered(DeploymentEntity... rows) {
        when(deployments.findByServiceIdAndCommitShaAndStatusIn(eq("s1"), eq("abc1234f"), any())).thenReturn(List.of(rows));
    }

    @Test
    void aRedeliveredWorkflowEventReturnsTheExistingDeployment() {
        DeploymentEntity existing = attempt("d1", "abc1234f", "abc1234");
        delivered(existing);
        assertSame(existing, service.deployBuiltCommit("s1", "abc1234f", "abc1234"));
        verify(launcher, never()).launch(any(), any());
    }

    /** Build progress is stored as a row with the commit; it must not count as delivered. */
    @Test
    void aBuildProgressRowDoesNotSwallowTheRealDeploy() {
        delivered(DeploymentEntity.builder().id("mirror").build());
        assertEquals("new", service.deployBuiltCommit("s1", "abc1234f", "abc1234").getId());
        assertEquals("abc1234", app.getSourceDetails().get("imageTag"));
    }

    @Test
    void webhooksDoNotBypassADisabledAccount() {
        owner.setDeploymentEnabled(false);
        assertThrows(ResponseStatusException.class, () -> service.deployBuiltCommit("s1", "abc1234f", "abc1234"));
        verify(launcher, never()).launch(any(), any());
        assertEquals(null, app.getSourceDetails().get("imageTag"), "nothing is stored for a blocked owner");
    }

    @Test
    void aDoubleClickJoinsTheRunningDeployButAnotherTagReplacesIt() {
        DeploymentEntity running = attempt("d1", null, null);
        when(recorder.inFlight("s1")).thenReturn(List.of(running));
        assertSame(running, service.deploy("s1", owner, null));
        assertEquals("new", service.deploy("s1", owner, new DeployServiceRequest(null, "v2")).getId());
    }

    @Test
    void aFinishedDeploymentCannotBeCancelled() {
        DeploymentEntity done = attempt("d1", null, null);
        done.setStatus(DeploymentStatus.SUCCESS);
        when(deployments.findById("d1")).thenReturn(Optional.of(done));
        assertThrows(ResponseStatusException.class, () -> service.cancel("s1", "d1", owner));
        verify(recorder, never()).cancel(any(), any());
    }

    @Test
    void aDeploymentOfAnotherServiceIsNotReachable() {
        DeploymentEntity foreign = attempt("d9", null, null);
        foreign.setServiceId("other");
        foreign.setStatus(DeploymentStatus.SUCCESS);
        when(deployments.findById("d9")).thenReturn(Optional.of(foreign));
        assertThrows(ResponseStatusException.class, () -> service.rollback("s1", "d9", owner));
        verify(launcher, never()).launch(any(), any());
    }

    /** The tag of a Docker service is in its settings, which have changed since: the old one must run, not the new. */
    @ParameterizedTest
    @CsvSource({
            "nginx:1.27-alpine, nginx, 1.27-alpine",
            "registry.example.com:5000/org/app:v1, registry.example.com:5000/org/app, v1",
            "org/app@sha256:aa, org/app@sha256:aa, 2"
    })
    void aRollbackRunsTheImageOfThatTime(String image, String name, String tag) {
        app.setSourceType(ServiceSourceType.DOCKER);
        app.setSourceDetails(new HashMap<>(Map.of("imageName", "httpd", "imageTag", "2", "containerPort", 80)));
        DeploymentEntity earlier = attempt("d1", null, null);
        earlier.setStatus(DeploymentStatus.SUCCESS);
        earlier.setImage(image);
        when(deployments.findById("d1")).thenReturn(Optional.of(earlier));

        service.rollback("s1", "d1", owner);

        assertEquals(Map.of("imageName", name, "imageTag", tag, "containerPort", 80), app.getSourceDetails());
        verify(launcher).launch(eq(app), eq(new DeploymentRecorder.Origin("owner@example.test", null, null, "d1")));
    }
}
