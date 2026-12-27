package com.cloudbase.service.app;

import com.cloudbase.dto.RuntimeDtos.LogLine;
import com.cloudbase.entity.DeploymentEntity;
import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.entity.UserEntity;
import com.cloudbase.repository.DeploymentRepository;
import com.cloudbase.service.ContainerRuntimeService;
import com.cloudbase.service.support.AccessGuard;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ServiceLogsTest {

    /** The page clears lines by their time: a heading made "now" would come back with every reading. */
    @Test
    void theHeadingOfTheContainersLinesIsAsOldAsTheFirstOfThem() {
        ServiceEntity service = new ServiceEntity();
        UserEntity user = new UserEntity();
        DeploymentEntity deploy = new DeploymentEntity();
        deploy.setId("dep-1");
        deploy.setStartedAt(Instant.parse("2026-12-27T08:00:00Z"));
        AccessGuard access = mock(AccessGuard.class);
        when(access.service("svc-1", user)).thenReturn(service);
        DeploymentRepository deployments = mock(DeploymentRepository.class);
        when(deployments.findByServiceIdOrderByStartedAtDesc(eq("svc-1"), any())).thenReturn(List.of(deploy));
        ContainerRuntimeService runtime = mock(ContainerRuntimeService.class);
        when(runtime.logs(eq(service), anyInt())).thenReturn(List.of(
                new LogLine("log-1", "2026-12-27T08:00:05Z", "info", null, "started"),
                new LogLine("log-2", "2026-12-27T08:00:09Z", "info", null, "ready")));

        List<LogLine> lines = new ServiceRuntimeService(access, null, runtime, null, deployments).logs("svc-1", user, 100);

        assertThat(lines).extracting(LogLine::id).containsExactly("dep-1-head", "split-container", "log-1", "log-2");
        assertThat(lines.get(1).timestamp()).isEqualTo("2026-12-27T08:00:05Z");
    }
}
