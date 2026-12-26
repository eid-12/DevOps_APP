package com.cloudbase.service.app;

import com.cloudbase.dto.ProjectDtos.CreateServiceRequest;
import com.cloudbase.entity.ProjectEntity;
import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.entity.UserEntity;
import com.cloudbase.model.ServiceSourceType;
import com.cloudbase.model.UserRole;
import com.cloudbase.repository.ServiceRepository;
import com.cloudbase.service.ci.CiBootstrapService;
import com.cloudbase.service.deploy.DeploymentService;
import com.cloudbase.service.support.AccessGuard;
import com.cloudbase.service.support.EnvVars;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.web.server.ResponseStatusException;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A preview is its original with another branch, and only what was tried can be published. */
class PreviewServiceTest {

    private static final String REPO = "https://github.com/me/app";

    private final AccessGuard access = mock(AccessGuard.class);
    private final ServiceProvisioningService provisioning = mock(ServiceProvisioningService.class);
    private final DeploymentService deployments = mock(DeploymentService.class);
    private final CiBootstrapService ci = mock(CiBootstrapService.class);
    private final PreviewService previews = new PreviewService(access, mock(ServiceRepository.class), provisioning,
            mock(ServiceManagementService.class), deployments, ci);

    private final UserEntity user = UserEntity.builder().id("u").role(UserRole.ADMIN).build();
    private final ServiceEntity live = github("live", "main");
    private final ServiceEntity preview = github("next", "feature/x");

    private static ServiceEntity github(String id, String branch) {
        return ServiceEntity.builder().id(id).name("App").sourceType(ServiceSourceType.GITHUB)
                .project(ProjectEntity.builder().id("p").ownerId("u").name("p").build())
                .sourceDetails(new HashMap<>(Map.of("repositoryUrl", REPO, "branch", branch, "imageName", "ghcr.io/me/app",
                        "imageTag", "abc1234", CiBootstrapService.REPO_ACCESS_VERIFIED, true, "runtime", "node")))
                .quotaMemoryMb(256).quotaCpuMilli(200).volumeMountPath("/data").build();
    }

    @BeforeEach
    void setUp() {
        preview.setPreviewOf("live");
        when(access.service("live", user)).thenReturn(live);
        when(access.service("next", user)).thenReturn(preview);
        when(access.ownerOf(any())).thenReturn(user);
        when(ci.branchExists(any(), any(), any())).thenReturn(true);
    }

    @Test
    void itCopiesTheSettingsButNotTheBuildStateOrTheFiles() {
        live.setEnvVars(new HashMap<>(Map.of("OWN", Map.of("value", "1", "isSecret", true), "SHARED", EnvVars.sharedCopy("2", false))));
        previews.create("live", user, " feature/x ", "key");
        ArgumentCaptor<CreateServiceRequest> sent = ArgumentCaptor.forClass(CreateServiceRequest.class);
        verify(provisioning).createPreview(eq(live), eq(user), sent.capture(), eq("key"));
        CreateServiceRequest request = sent.getValue();
        assertEquals("App-feature-x", request.name());
        assertEquals(Map.of("repositoryUrl", REPO, "branch", "feature/x", "runtime", "node", "autoDeploy", true), request.sourceDetails());
        assertNull(request.volume());
        assertEquals(256, request.quota().memoryMb());
        assertEquals(2, request.envVars().size());
        assertFalse(request.envVars().stream().anyMatch(v -> v.key().equals("OWN") && !v.isSecret()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "../main", "a..b", "-x", "/x", "x/", "a b", "a?ref=main", "a#b", "%2e%2e", "main", "MAIN"})
    void badOrPointlessBranchesAreRefusedBeforeGitHubIsAsked(String branch) {
        assertEquals(400, assertThrows(ResponseStatusException.class,
                () -> previews.create("live", user, branch, null)).getStatusCode().value());
        verify(ci, never()).branchExists(any(), any(), any());
    }

    @Test
    void aBranchThatDoesNotExistIsNotFound() {
        when(ci.branchExists(any(), any(), any())).thenReturn(false);
        assertEquals(404, assertThrows(ResponseStatusException.class,
                () -> previews.create("live", user, "gone", null)).getStatusCode().value());
        verify(provisioning, never()).createPreview(any(), any(), any(), any());
    }

    @Test
    void thereIsNoPreviewOfAPreview() {
        assertThrows(ResponseStatusException.class, () -> previews.create("next", user, "other", null));
    }

    @Test
    void publishingNeedsAPreviewOfTheSameRepository() {
        assertThrows(ResponseStatusException.class, () -> previews.publish("live", user));
        previews.publish("next", user);
        verify(deployments).publish(preview, "live", user);
        live.getSourceDetails().put("repositoryUrl", "https://github.com/me/else");
        assertEquals(400, assertThrows(ResponseStatusException.class, () -> previews.publish("next", user)).getStatusCode().value());
    }
}
