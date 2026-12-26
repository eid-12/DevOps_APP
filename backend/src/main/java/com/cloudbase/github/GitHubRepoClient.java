package com.cloudbase.github;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * GitHub Contents + Hooks APIs used for CloudBase CI bootstrap (B2).
 */
@Component
public class GitHubRepoClient {

    private static final Logger log = LoggerFactory.getLogger(GitHubRepoClient.class);
    private static final ParameterizedTypeReference<Map<String, Object>> MAP =
            new ParameterizedTypeReference<>() {};
    private static final ParameterizedTypeReference<List<Map<String, Object>>> LIST_MAP =
            new ParameterizedTypeReference<>() {};

    private final WebClient webClient;
    private final String apiBase;

    public GitHubRepoClient(WebClient.Builder webClientBuilder) {
        this(webClientBuilder, "https://api.github.com");
    }

    /** {@code github.api-url} lets an isolated lab answer GitHub API calls with a stand-in. */
    @Autowired
    public GitHubRepoClient(WebClient.Builder webClientBuilder,
                            @Value("${github.api-url:https://api.github.com}") String apiBase) {
        this.webClient = webClientBuilder.build();
        this.apiBase = apiBase.replaceAll("/+$", "");
    }

    public record OwnerRepo(String owner, String repo) {}

    public static OwnerRepo parseOwnerRepo(String repositoryUrl) {
        if (!StringUtils.hasText(repositoryUrl)) {
            throw GitHubOAuthException.badRequest("bad_repo", "Repository URL is required");
        }
        String u = repositoryUrl.trim()
                .replace("git@github.com:", "https://github.com/")
                .replace("ssh://git@github.com/", "https://github.com/");
        if (u.endsWith(".git")) {
            u = u.substring(0, u.length() - 4);
        }
        if (u.endsWith("/")) {
            u = u.substring(0, u.length() - 1);
        }
        // The host must be github.com itself (not "notgithub.com/..." or "evil.com/?github.com/..."), and owner and
        // repository must be GitHub names: they go into API paths called with the user's token, so "..", "%2e" or
        // extra segments must never reach a URL.
        Matcher m = GITHUB_URL.matcher(u);
        if (!m.matches()) {
            throw GitHubOAuthException.badRequest("bad_repo",
                    "Enter a GitHub repository like https://github.com/owner/repo");
        }
        String owner = m.group(1);
        String repo = m.group(2);
        if (repo.equals(".") || repo.equals("..")) {
            throw GitHubOAuthException.badRequest("bad_repo", "Could not parse owner/repo from URL");
        }
        return new OwnerRepo(owner, repo);
    }

    /**
     * The one stored form, https://github.com/owner/repo: webhook deliveries are matched against it, so a service
     * saved as "owner/repo" or with "/tree/main" still deploys on push.
     */
    public static String canonicalUrl(String repositoryUrl) {
        OwnerRepo or = parseOwnerRepo(repositoryUrl);
        return "https://github.com/" + or.owner() + "/" + or.repo();
    }

    /** https://github.com/owner/repo, optionally with a trailing /tree/branch or similar path the UI may paste. */
    private static final Pattern GITHUB_URL = Pattern.compile(
            "^(?:(?:https?://)?(?:www\\.)?github\\.com/)?([A-Za-z0-9](?:[A-Za-z0-9-]{0,38}))/([A-Za-z0-9._-]{1,100})(?:/[^?#]*)?(?:[?#].*)?$",
            Pattern.CASE_INSENSITIVE);

    /**
     * Whether the token's user may push to the repository, as GitHub reports it in {@code permissions.push}
     * (owners, admins, maintainers and write collaborators). A repository the user cannot see (404) or whose
     * permissions are withheld counts as no. Other API failures propagate so they are not mistaken for "no".
     */
    @SuppressWarnings("unchecked")
    public boolean canPush(String accessToken, String owner, String repo) {
        try {
            Map<String, Object> body = webClient.get()
                    .uri(apiBase + "/repos/{owner}/{repo}", owner, repo)
                    .headers(h -> auth(h, accessToken))
                    .retrieve()
                    .bodyToMono(MAP)
                    .block();
            return body != null && body.get("permissions") instanceof Map<?, ?> p
                    && Boolean.TRUE.equals(((Map<String, Object>) p).get("push"));
        } catch (WebClientResponseException.NotFound | WebClientResponseException.Forbidden e) {
            return false;
        } catch (WebClientResponseException e) {
            throw GitHubOAuthException.badGateway("github_repo_error",
                    "Could not check access to " + owner + "/" + repo + " (HTTP " + e.getStatusCode().value() + ")");
        }
    }

    public boolean branchExists(String accessToken, String owner, String repo, String branch) {
        try {
            webClient.get()
                    .uri(apiBase + "/repos/{owner}/{repo}/branches/{branch}", owner, repo, branch)
                    .headers(h -> auth(h, accessToken))
                    .retrieve()
                    .toBodilessEntity()
                    .block();
            return true;
        } catch (WebClientResponseException.NotFound e) {
            return false;
        } catch (WebClientResponseException e) {
            throw GitHubOAuthException.badGateway("github_repo_error",
                    "Could not look up the branch (HTTP " + e.getStatusCode().value() + ")");
        }
    }

    /** A text file as it is on one branch; empty when it is not there. Other failures propagate. */
    public Optional<String> readFile(String accessToken, String owner, String repo, String path, String branch) {
        return fileOn(accessToken, owner, repo, path, branch).map(file -> new String(
                Base64.getMimeDecoder().decode(String.valueOf(file.get("content"))), StandardCharsets.UTF_8));
    }

    /** Creates the file on one branch, or replaces the one that is there. */
    public void writeFile(String accessToken, String owner, String repo, String path, String content, String message,
                          String branch) {
        Map<String, Object> body = new HashMap<>();
        body.put("message", message);
        body.put("content", Base64.getEncoder().encodeToString(content.getBytes(StandardCharsets.UTF_8)));
        body.put("branch", branch);
        fileOn(accessToken, owner, repo, path, branch).ifPresent(file -> body.put("sha", file.get("sha")));
        try {
            webClient.put()
                    .uri(contentsUri(owner, repo, path))
                    .headers(h -> auth(h, accessToken))
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(body)
                    .retrieve()
                    .toBodilessEntity()
                    .block();
        } catch (WebClientResponseException e) {
            throw GitHubOAuthException.badGateway("github_contents_write_error",
                    "Failed to write " + path + " (HTTP " + e.getStatusCode().value() + ")");
        }
    }

    private Optional<Map<String, Object>> fileOn(String accessToken, String owner, String repo, String path, String branch) {
        URI uri = UriComponentsBuilder.fromUri(contentsUri(owner, repo, path))
                .queryParam("ref", "{branch}").encode().buildAndExpand(branch).toUri();
        try {
            return Optional.ofNullable(webClient.get()
                    .uri(uri)
                    .headers(h -> auth(h, accessToken))
                    .retrieve()
                    .bodyToMono(MAP)
                    .block());
        } catch (WebClientResponseException.NotFound e) {
            return Optional.empty();
        } catch (WebClientResponseException e) {
            throw GitHubOAuthException.badGateway("github_contents_error",
                    "Failed to read " + path + " (HTTP " + e.getStatusCode().value() + ")");
        }
    }

    public Optional<String> getFileSha(String accessToken, String owner, String repo, String path) {
        try {
            Map<String, Object> body = webClient.get()
                    .uri(contentsUri(owner, repo, path))
                    .headers(h -> auth(h, accessToken))
                    .retrieve()
                    .bodyToMono(MAP)
                    .block();
            if (body == null || body.get("sha") == null) {
                return Optional.empty();
            }
            return Optional.of(String.valueOf(body.get("sha")));
        } catch (WebClientResponseException.NotFound e) {
            return Optional.empty();
        } catch (WebClientResponseException e) {
            log.warn("getFileSha {}/{}/{} HTTP {}: {}", owner, repo, path, e.getStatusCode().value(), e.getResponseBodyAsString());
            throw GitHubOAuthException.badGateway("github_contents_error",
                    "Failed to read " + path + " (HTTP " + e.getStatusCode().value() + ")");
        }
    }

    public boolean fileExists(String accessToken, String owner, String repo, String path) {
        return getFileSha(accessToken, owner, repo, path).isPresent();
    }

    /** Read a text file from the default branch (Contents API). Empty if missing. */
    public Optional<String> getTextFile(String accessToken, String owner, String repo, String path) {
        try {
            Map<String, Object> body = webClient.get()
                    .uri(contentsUri(owner, repo, path))
                    .headers(h -> auth(h, accessToken))
                    .retrieve()
                    .bodyToMono(MAP)
                    .block();
            if (body == null || body.get("content") == null) {
                return Optional.empty();
            }
            String encoding = String.valueOf(body.getOrDefault("encoding", "base64"));
            String content = String.valueOf(body.get("content")).replace("\n", "").replace("\r", "");
            if ("base64".equalsIgnoreCase(encoding)) {
                byte[] raw = Base64.getDecoder().decode(content);
                return Optional.of(new String(raw, StandardCharsets.UTF_8));
            }
            return Optional.of(String.valueOf(body.get("content")));
        } catch (WebClientResponseException.NotFound e) {
            return Optional.empty();
        } catch (WebClientResponseException e) {
            log.warn("getTextFile {}/{}/{} HTTP {}: {}", owner, repo, path, e.getStatusCode().value(), e.getResponseBodyAsString());
            return Optional.empty();
        } catch (Exception e) {
            log.warn("getTextFile {}/{}/{} failed: {}", owner, repo, path, e.toString());
            return Optional.empty();
        }
    }

    /**
     * Create or update a text file via Contents API.
     * @return true if a new file was created, false if updated/skipped
     */
    public boolean putTextFile(
            String accessToken,
            String owner,
            String repo,
            String path,
            String content,
            String message,
            String branch,
            boolean overwrite
    ) {
        Optional<String> existingSha = getFileSha(accessToken, owner, repo, path);
        if (existingSha.isPresent() && !overwrite) {
            return false;
        }

        Map<String, Object> body = new HashMap<>();
        body.put("message", message);
        body.put("content", Base64.getEncoder().encodeToString(content.getBytes(StandardCharsets.UTF_8)));
        body.put("branch", branch);
        existingSha.ifPresent(sha -> body.put("sha", sha));

        try {
            webClient.put()
                    .uri(contentsUri(owner, repo, path))
                    .headers(h -> auth(h, accessToken))
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(body)
                    .retrieve()
                    .bodyToMono(MAP)
                    .block();
            return existingSha.isEmpty();
        } catch (WebClientResponseException e) {
            log.error("putTextFile {}/{}/{} HTTP {}: {}", owner, repo, path, e.getStatusCode().value(), e.getResponseBodyAsString());
            String hint = "";
            if (e.getStatusCode().value() == 404 && path != null && path.contains(".github/workflows/")) {
                hint = " — reconnect GitHub and allow the workflow scope";
            }
            throw GitHubOAuthException.badGateway("github_contents_write_error",
                    "Failed to write " + path + " (HTTP " + e.getStatusCode().value() + ")" + hint);
        }
    }

    public void ensureWebhook(
            String accessToken,
            String owner,
            String repo,
            String webhookUrl,
            String secret,
            List<String> events
    ) {
        if (!StringUtils.hasText(webhookUrl)) {
            log.warn("Skipping webhook registration - public API URL is empty");
            return;
        }

        List<Map<String, Object>> hooks;
        try {
            hooks = webClient.get()
                    .uri(apiBase + "/repos/{owner}/{repo}/hooks", owner, repo)
                    .headers(h -> auth(h, accessToken))
                    .retrieve()
                    .bodyToMono(LIST_MAP)
                    .block();
        } catch (WebClientResponseException e) {
            throw GitHubOAuthException.badGateway("github_hooks_list_error",
                    "Failed to list webhooks (HTTP " + e.getStatusCode().value() + ")");
        }

        if (hooks != null) {
            for (Map<String, Object> hook : hooks) {
                Object config = hook.get("config");
                if (config instanceof Map<?, ?> cfg) {
                    Object url = cfg.get("url");
                    if (url != null && webhookUrl.equalsIgnoreCase(String.valueOf(url))) {
                        log.info("Webhook already present on {}/{} → {}", owner, repo, webhookUrl);
                        return;
                    }
                }
            }
        }

        Map<String, Object> config = new HashMap<>();
        config.put("url", webhookUrl);
        config.put("content_type", "json");
        config.put("insecure_ssl", "0");
        if (StringUtils.hasText(secret)) {
            config.put("secret", secret);
        }

        Map<String, Object> body = new HashMap<>();
        body.put("name", "web");
        body.put("active", true);
        body.put("events", events);
        body.put("config", config);

        try {
            webClient.post()
                    .uri(apiBase + "/repos/{owner}/{repo}/hooks", owner, repo)
                    .headers(h -> auth(h, accessToken))
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(body)
                    .retrieve()
                    .bodyToMono(MAP)
                    .block();
            log.info("Registered webhook on {}/{} → {}", owner, repo, webhookUrl);
        } catch (WebClientResponseException e) {
            if (e.getStatusCode().value() == HttpStatus.UNPROCESSABLE_ENTITY.value()) {
                log.warn("Webhook may already exist on {}/{}: {}", owner, repo, e.getResponseBodyAsString());
                return;
            }
            throw GitHubOAuthException.badGateway("github_hooks_create_error",
                    "Failed to create webhook (HTTP " + e.getStatusCode().value() + ")");
        }
    }

    /**
     * Trigger {@code workflow_dispatch} for a workflow file (e.g. CloudBase deploy).
     * User stays in CloudBase — no need to open the Actions UI.
     */
    public void dispatchWorkflow(
            String accessToken,
            String owner,
            String repo,
            String workflowFile,
            String ref
    ) {
        if (!StringUtils.hasText(accessToken) || !StringUtils.hasText(workflowFile)) {
            throw GitHubOAuthException.badRequest("bad_workflow", "Workflow dispatch requires a token and workflow file");
        }
        String branch = StringUtils.hasText(ref) ? ref : "main";
        Map<String, Object> body = Map.of("ref", branch);
        try {
            webClient.post()
                    .uri(apiBase + "/repos/{owner}/{repo}/actions/workflows/{file}/dispatches",
                            owner, repo, workflowFile)
                    .headers(h -> auth(h, accessToken))
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(body)
                    .retrieve()
                    .toBodilessEntity()
                    .block();
            log.info("Dispatched workflow {} on {}/{} @{}", workflowFile, owner, repo, branch);
        } catch (WebClientResponseException e) {
            log.warn("workflow_dispatch {}/{}/{} HTTP {}: {}",
                    owner, repo, workflowFile, e.getStatusCode().value(), e.getResponseBodyAsString());
            if (e.getStatusCode() == HttpStatus.NOT_FOUND) {
                throw GitHubOAuthException.badGateway("workflow_not_found",
                        "Deploy workflow not found yet. Wait a few seconds and Redeploy.");
            }
            if (e.getStatusCode() == HttpStatus.UNAUTHORIZED || e.getStatusCode() == HttpStatus.FORBIDDEN) {
                throw GitHubOAuthException.unauthorized("workflow_forbidden",
                        "GitHub permission missing. Connect GitHub once on Account, then Redeploy.");
            }
            throw GitHubOAuthException.badGateway("workflow_dispatch_error",
                    "Could not start the build (HTTP " + e.getStatusCode().value() + ")");
        }
    }

    private static void auth(HttpHeaders h, String accessToken) {
        h.set(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken);
        h.set(HttpHeaders.ACCEPT, "application/vnd.github+json");
        h.set("X-GitHub-Api-Version", "2022-11-28");
        h.set(HttpHeaders.USER_AGENT, "CloudBase-CI");
    }

    /** Build Contents API URI without encoding {@code /} as {@code %2F} (GitHub 404s that). */
    private URI contentsUri(String owner, String repo, String path) {
        StringBuilder sb = new StringBuilder(apiBase + "/repos/");
        sb.append(enc(owner)).append('/').append(enc(repo)).append("/contents/");
        String[] parts = path == null ? new String[0] : path.split("/");
        boolean first = true;
        for (String part : parts) {
            if (part == null || part.isBlank()) {
                continue;
            }
            if (!first) {
                sb.append('/');
            }
            first = false;
            sb.append(enc(part));
        }
        return URI.create(sb.toString());
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
