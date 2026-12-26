package com.cloudbase.service.deploy;

import com.cloudbase.entity.DeploymentEntity;
import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.model.ServiceSourceType;
import com.cloudbase.repository.ServiceRepository;
import com.cloudbase.security.WebhookReplayGuard;
import com.cloudbase.service.CiBootstrapService;
import com.cloudbase.service.PlatformSettingsService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class GitHubWebhookServiceTest {

    private static final String SECRET = "test-webhook-secret";
    private static final String SHA = "0123456789abcdef0123456789abcdef01234567";

    private final ServiceRepository services = mock(ServiceRepository.class);
    private final DeploymentService deployments = mock(DeploymentService.class);
    private final GitHubBuildTracker builds = mock(GitHubBuildTracker.class);
    private final PlatformSettingsService settings = mock(PlatformSettingsService.class);
    private final GitHubWebhookService webhooks = new GitHubWebhookService(services, deployments, builds,
            new ObjectMapper(), settings, mock(WebhookReplayGuard.class));

    @BeforeEach
    void setUp() {
        when(settings.get(PlatformSettingsService.GITHUB_WEBHOOK_SECRET)).thenReturn(SECRET);
        when(deployments.deployBuiltCommit(anyString(), anyString(), anyString()))
                .thenReturn(DeploymentEntity.builder().id("d").build());
    }

    private static ServiceEntity service(String id, String repository, String branch, boolean verified) {
        return ServiceEntity.builder().id(id).sourceType(ServiceSourceType.GITHUB).sourceDetails(Map.of(
                "repositoryUrl", repository, "branch", branch, CiBootstrapService.REPO_ACCESS_VERIFIED, verified)).build();
    }

    private GitHubWebhookService.Result deliver(String action, String conclusion) throws Exception {
        byte[] body = ("{\"action\":\"" + action + "\",\"repository\":{\"clone_url\":\"https://github.com/Acme/Shop.git\"},"
                + "\"workflow_run\":{\"id\":1,\"name\":\"CloudBase Deploy\",\"head_branch\":\"main\",\"head_sha\":\"" + SHA
                + "\",\"conclusion\":\"" + conclusion + "\",\"html_url\":\"https://github.com/Acme/Shop/actions/runs/1\"}}")
                .getBytes(StandardCharsets.UTF_8);
        return webhooks.handle(body, sign(body, SECRET), "workflow_run");
    }

    private static String sign(byte[] body, String secret) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return "sha256=" + HexFormat.of().formatHex(mac.doFinal(body));
    }

    @Test
    void oneFailingServiceDoesNotHoldBackTheOthers() throws Exception {
        when(services.findBySourceType(ServiceSourceType.GITHUB)).thenReturn(List.of(
                service("suspended", "https://github.com/acme/shop", "main", true),
                service("healthy", "https://github.com/acme/shop", "main", true)));
        when(deployments.deployBuiltCommit("suspended", SHA, "0123456")).thenThrow(new IllegalStateException("blocked"));

        GitHubWebhookService.Result result = deliver("completed", "success");

        verify(deployments).deployBuiltCommit("healthy", SHA, "0123456");
        assertEquals(1, result.body().get("triggered"));
        assertEquals(1, result.body().get("failed"));
    }

    @Test
    void onlyVerifiedServicesOnTheBuiltBranchDeploy() throws Exception {
        when(services.findBySourceType(ServiceSourceType.GITHUB)).thenReturn(List.of(
                service("unverified", "https://github.com/acme/shop", "main", false),
                service("other-branch", "https://github.com/acme/shop", "dev", true),
                service("other-repo", "https://github.com/acme/shop2", "main", true)));
        assertEquals(0, deliver("completed", "success").body().get("triggered"));
        verifyNoInteractions(deployments);
    }

    @Test
    void aBrokenBuildIsShownToTheOwner() throws Exception {
        when(services.findBySourceType(ServiceSourceType.GITHUB))
                .thenReturn(List.of(service("s", "https://github.com/acme/shop", "main", true)));
        deliver("completed", "failure");
        verify(builds).buildFailed("s", SHA, "failure", "https://github.com/Acme/Shop/actions/runs/1");
        verifyNoInteractions(deployments);
    }

    @Test
    void anythingNotSignedWithTheSecretIsRefused() throws Exception {
        byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
        String forged = sign(body, "another-secret");
        assertThrows(ResponseStatusException.class, () -> webhooks.handle(body, forged, "workflow_run"));
        assertThrows(ResponseStatusException.class, () -> webhooks.handle(body, null, "workflow_run"));
        when(settings.get(PlatformSettingsService.GITHUB_WEBHOOK_SECRET)).thenReturn("");
        String unsignedConfig = sign(body, SECRET);
        assertThrows(ResponseStatusException.class, () -> webhooks.handle(body, unsignedConfig, "workflow_run"));
        verifyNoInteractions(services);
    }

    @Test
    void aPlainPushWaitsForItsBuild() throws Exception {
        byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
        assertFalse(webhooks.handle(body, sign(body, SECRET), "push").accepted());
        verifyNoInteractions(services, deployments);
    }

    @Test
    void onlyRealGitHubLinksAreShown() {
        assertEquals("https://github.com/a/b/actions/runs/1", GitHubBuildTracker.githubLink("https://github.com/a/b/actions/runs/1"));
        for (String bad : new String[]{"http://github.com/a", "https://github.com.evil.test/a", "javascript:alert(1)", "::", null}) {
            assertEquals("", GitHubBuildTracker.githubLink(bad));
        }
    }
}
