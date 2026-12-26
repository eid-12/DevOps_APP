package com.cloudbase.github;

import com.cloudbase.service.PlatformSettingsService;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Linking a GitHub account: whatever GitHub refuses, the person stays signed in to CloudBase. */
class GitHubOAuthClientTest {

    private static GitHubOAuthClient githubAnswering(HttpStatus status, String body) {
        PlatformSettingsService settings = mock(PlatformSettingsService.class);
        when(settings.get(anyString())).thenReturn("configured");
        return new GitHubOAuthClient(WebClient.builder().exchangeFunction(request -> Mono.just(ClientResponse.create(status)
                .header("Content-Type", "application/json").body(body).build())), settings);
    }

    private static GitHubOAuthException refused(Runnable call) {
        GitHubOAuthException e = assertThrows(GitHubOAuthException.class, call::run);
        assertNotEquals(HttpStatus.UNAUTHORIZED, e.getStatus(), "401 would end the CloudBase session");
        return e;
    }

    @Test
    void theTokenComesWithTheScopesGitHubGranted() {
        GitHubOAuthClient.AccessToken token = githubAnswering(HttpStatus.OK,
                "{\"access_token\":\"t\",\"scope\":\"repo,read:packages\",\"token_type\":\"bearer\"}").exchangeCode("code");
        assertEquals("t", token.value());
        assertEquals(List.of("repo", "read:packages"), token.scopes());
    }

    @Test
    void refusalsInsideA200AreErrors() {
        assertTrue(refused(() -> githubAnswering(HttpStatus.OK, "{\"error\":\"bad_verification_code\"}").exchangeCode("old"))
                .getMessage().contains("already been used"));
        refused(() -> githubAnswering(HttpStatus.OK, "{\"error\":\"incorrect_client_credentials\"}").exchangeCode("code"));
        refused(() -> githubAnswering(HttpStatus.OK, "{}").exchangeCode("code"));
    }

    @Test
    void anExpiredGitHubTokenAsksToConnectAgain() {
        GitHubOAuthClient expired = githubAnswering(HttpStatus.UNAUTHORIZED, "{\"message\":\"Bad credentials\"}");
        assertTrue(refused(() -> expired.listRepos("t")).getMessage().contains("Connect GitHub again"));
        refused(() -> expired.fetchUser("t"));
    }

    @Test
    void repositoriesAreReadWithTheirDefaults() {
        List<GitHubOAuthClient.GitHubRepo> found = githubAnswering(HttpStatus.OK, """
                [{"full_name":"me/app","name":"app","html_url":"https://github.com/me/app","private":true},
                 {"full_name":"","html_url":""}]""").listRepos("t");
        assertEquals(List.of(new GitHubOAuthClient.GitHubRepo("me/app", "app", "https://github.com/me/app", true, "main")), found);
    }
}
