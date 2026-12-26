package com.cloudbase.github;

import com.cloudbase.service.PlatformSettingsService;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import org.springframework.web.reactive.function.client.WebClientResponseException;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Supplier;

/**
 * Links GitHub accounts: trades GitHub's one-time code for a token, and reads the account behind it.
 *
 * <p>GitHub's own 401 and 403 are never passed on as such: the web app would take them for the end of the CloudBase
 * session and sign the person out.
 */
@Component
public class GitHubOAuthClient {

    private static final Logger log = LoggerFactory.getLogger(GitHubOAuthClient.class);
    private static final String TOKEN_URL = "https://github.com/login/oauth/access_token";
    private static final String API = "https://api.github.com";
    private static final int PAGE_SIZE = 100;
    private static final int MAX_PAGES = 5;
    private static final String RECONNECT = "GitHub rejected the token. Disconnect and Connect GitHub again on Account. "
            + "Org repos also need the org to approve this OAuth app.";

    private final WebClient http;
    private final PlatformSettingsService settings;

    public GitHubOAuthClient(WebClient.Builder builder, PlatformSettingsService settings) {
        this.http = builder.build();
        this.settings = settings;
    }

    public record AccessToken(String value, List<String> scopes) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record GitHubUser(String login, @JsonProperty("avatar_url") String avatarUrl, String name) {
        public GitHubUser {
            name = StringUtils.hasText(name) ? name : null;
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record GitHubRepo(
            @JsonProperty("full_name") String fullName,
            String name,
            @JsonProperty("html_url") String htmlUrl,
            @JsonProperty("private") boolean isPrivate,
            @JsonProperty("default_branch") String defaultBranch
    ) {
        public GitHubRepo {
            name = name == null ? fullName : name;
            defaultBranch = defaultBranch == null ? "main" : defaultBranch;
        }
    }

    /** GitHub answers 200 even when it refuses, and then says why in {@code error}. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    private record TokenAnswer(
            @JsonProperty("access_token") String accessToken,
            String scope,
            String error,
            @JsonProperty("error_description") String description
    ) {
    }

    public boolean isConfigured() {
        return StringUtils.hasText(clientId())
                && StringUtils.hasText(settings.get(PlatformSettingsService.GITHUB_CLIENT_SECRET));
    }

    /** Public by design: the browser needs it to open GitHub's consent page. */
    public String clientId() {
        return settings.get(PlatformSettingsService.GITHUB_CLIENT_ID);
    }

    public String redirectUri() {
        return settings.get(PlatformSettingsService.GITHUB_REDIRECT_URI);
    }

    public String scopes() {
        return settings.get(PlatformSettingsService.GITHUB_SCOPES);
    }

    /** Trades the one-time code GitHub gave the browser for an access token. */
    public AccessToken exchangeCode(String code) {
        if (!isConfigured()) {
            throw GitHubOAuthException.notConfigured();
        }
        TokenAnswer answer = ask("token exchange", () -> http.post()
                .uri(TOKEN_URL)
                .accept(MediaType.APPLICATION_JSON)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(BodyInserters.fromFormData("client_id", clientId())
                        .with("client_secret", settings.get(PlatformSettingsService.GITHUB_CLIENT_SECRET))
                        .with("code", code)
                        .with("redirect_uri", redirectUri()))
                .retrieve()
                .bodyToMono(TokenAnswer.class)
                .block());
        if (answer != null && answer.error() != null) {
            throw refusal(answer);
        }
        if (answer == null || !StringUtils.hasText(answer.accessToken())) {
            throw GitHubOAuthException.badGateway("missing_access_token", "GitHub did not return an access token");
        }
        return new AccessToken(answer.accessToken(), split(answer.scope() == null ? scopes() : answer.scope()));
    }

    public GitHubUser fetchUser(String accessToken) {
        GitHubUser user = ask("profile", () -> api(accessToken, "/user").bodyToMono(GitHubUser.class).block());
        if (user == null || user.login() == null) {
            throw GitHubOAuthException.badGateway("invalid_user_payload", "GitHub returned an incomplete user profile");
        }
        return user;
    }

    /** The repositories the account can reach, last updated first; at most {@value MAX_PAGES} pages of them. */
    public List<GitHubRepo> listRepos(String accessToken) {
        List<GitHubRepo> repositories = new ArrayList<>();
        for (int page = 1; page <= MAX_PAGES; page++) {
            int wanted = page;
            List<GitHubRepo> found = ask("repositories", () -> api(accessToken, "/user/repos?per_page=" + PAGE_SIZE
                    + "&page={page}&sort=updated&affiliation=owner,collaborator,organization_member&visibility=all", wanted)
                    .bodyToMono(new ParameterizedTypeReference<List<GitHubRepo>>() {
                    })
                    .block());
            if (found == null) {
                break;
            }
            found.stream()
                    .filter(repo -> StringUtils.hasText(repo.fullName()) && StringUtils.hasText(repo.htmlUrl()))
                    .forEach(repositories::add);
            if (found.size() < PAGE_SIZE) {
                break;
            }
        }
        return repositories;
    }

    private WebClient.ResponseSpec api(String accessToken, String path, Object... variables) {
        return http.get()
                .uri(API + path, variables)
                .headers(headers -> headers.setBearerAuth(accessToken))
                .header(HttpHeaders.ACCEPT, "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .header(HttpHeaders.USER_AGENT, "CloudBase-OAuth")
                .retrieve();
    }

    private static <T> T ask(String what, Supplier<T> request) {
        try {
            return request.get();
        } catch (WebClientResponseException.Unauthorized | WebClientResponseException.Forbidden e) {
            log.warn("GitHub refused {} with HTTP {}", what, e.getStatusCode().value());
            throw GitHubOAuthException.badRequest("invalid_token", RECONNECT);
        } catch (WebClientResponseException e) {
            log.warn("GitHub {} failed with HTTP {}", what, e.getStatusCode().value());
            throw GitHubOAuthException.badGateway("github_http_error",
                    "GitHub " + what + " failed (HTTP " + e.getStatusCode().value() + "). Try again in a moment.");
        } catch (WebClientRequestException e) {
            log.error("GitHub cannot be reached for {}: {}", what, e.getMessage());
            throw GitHubOAuthException.badGateway("github_unreachable",
                    "Could not reach GitHub. Try again in a moment.");
        }
    }

    private static GitHubOAuthException refusal(TokenAnswer answer) {
        return switch (answer.error()) {
            case "bad_verification_code" -> GitHubOAuthException.badRequest(answer.error(),
                    "Authorization code is invalid or has already been used. Start Connect with GitHub again.");
            case "incorrect_client_credentials" -> GitHubOAuthException.badGateway(answer.error(),
                    "Invalid GitHub OAuth client-id or client-secret on the server.");
            case "redirect_uri_mismatch" -> GitHubOAuthException.badGateway(answer.error(),
                    "redirect_uri does not match the GitHub OAuth App callback URL.");
            case "application_suspended" -> GitHubOAuthException.badGateway(answer.error(),
                    "This GitHub OAuth App is suspended.");
            default -> GitHubOAuthException.badRequest(answer.error(),
                    StringUtils.hasText(answer.description()) ? answer.description() : "GitHub did not accept the request.");
        };
    }

    /** GitHub separates scopes with commas, our own setting with spaces. */
    private static List<String> split(String scopes) {
        return Arrays.stream(scopes.split("[,\\s]+")).filter(StringUtils::hasText).toList();
    }
}
