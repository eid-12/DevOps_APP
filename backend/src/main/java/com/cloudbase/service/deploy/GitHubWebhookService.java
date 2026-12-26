package com.cloudbase.service.deploy;

import com.cloudbase.entity.DeploymentEntity;
import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.model.ServiceSourceType;
import com.cloudbase.repository.ServiceRepository;
import com.cloudbase.security.WebhookReplayGuard;
import com.cloudbase.service.CiBootstrapService;
import com.cloudbase.service.PlatformSettingsService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ResponseStatusException;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Turns signed GitHub webhook deliveries into deploys. Only the result of CloudBase's own workflow counts: by then
 * the image exists. A push alone is ignored, because deploying it would race the build.
 */
@Service
public class GitHubWebhookService {

    private static final Logger log = LoggerFactory.getLogger(GitHubWebhookService.class);
    private static final String WORKFLOW_NAME = "CloudBase Deploy";
    private static final int SHORT_SHA = 7;

    private final ServiceRepository services;
    private final DeploymentService deploymentService;
    private final GitHubBuildTracker builds;
    private final ObjectMapper json;
    private final PlatformSettingsService settings;
    private final WebhookReplayGuard replayGuard;

    public GitHubWebhookService(ServiceRepository services, DeploymentService deploymentService,
                                GitHubBuildTracker builds, ObjectMapper json, PlatformSettingsService settings,
                                WebhookReplayGuard replayGuard) {
        this.services = services;
        this.deploymentService = deploymentService;
        this.builds = builds;
        this.json = json;
        this.settings = settings;
        this.replayGuard = replayGuard;
    }

    /** @param accepted false when the delivery was valid but there was nothing to do */
    public record Result(boolean accepted, Map<String, Object> body) {
        static Result ignored(String reason) {
            return new Result(false, Map.of("ignored", true, "reason", reason));
        }
    }

    /** One workflow run as GitHub reported it. */
    private record Run(String action, String conclusion, String repository, String branch, String commitSha, String url) {
        boolean inProgress() {
            return "requested".equalsIgnoreCase(action) || "in_progress".equalsIgnoreCase(action);
        }

        boolean completed() {
            return "completed".equalsIgnoreCase(action);
        }

        boolean succeeded() {
            return "success".equalsIgnoreCase(conclusion);
        }

        String imageTag() {
            return commitSha.length() >= SHORT_SHA ? commitSha.substring(0, SHORT_SHA) : "latest";
        }
    }

    public Result handle(byte[] body, String signature, String event) {
        requireValidSignature(body, signature);
        if ("push".equalsIgnoreCase(event)) {
            return Result.ignored("push_wait_for_workflow_run");
        }
        if (!"workflow_run".equalsIgnoreCase(event)) {
            return Result.ignored("event=" + event);
        }
        Map<String, Object> payload = parse(body);
        if (!(payload.get("workflow_run") instanceof Map<?, ?> workflow)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Missing workflow_run");
        }
        if (!WORKFLOW_NAME.equalsIgnoreCase(text(workflow.get("name")))) {
            return Result.ignored("workflow=" + workflow.get("name"));
        }
        String action = text(payload.get("action"));
        String replay = replayGuard.reject(workflow, action);
        if (replay != null) {
            log.warn("Ignored workflow_run delivery: {} (run {}, action {})", replay, workflow.get("id"), action);
            return Result.ignored(replay);
        }
        Run run = new Run(action, text(workflow.get("conclusion")), repositoryUrl(payload),
                text(workflow.get("head_branch")), text(workflow.get("head_sha")), text(workflow.get("html_url")));
        if (run.repository().isBlank() || run.branch().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Missing repository or branch");
        }
        if (!run.inProgress() && !run.completed()) {
            return Result.ignored("action=" + action);
        }
        return apply(run);
    }

    private Result apply(Run run) {
        List<ServiceEntity> matches = services.findBySourceType(ServiceSourceType.GITHUB).stream()
                .filter(s -> isBuiltFrom(s, run.repository()))
                .toList();
        int triggered = 0;
        int recorded = 0;
        int failed = 0;
        for (ServiceEntity service : matches) {
            Map<String, Object> source = service.getSourceDetails();
            boolean autoDeploy = !Boolean.FALSE.equals(source.get("autoDeploy"));
            boolean buildBroke = run.completed() && !run.succeeded();
            if (!run.branch().equalsIgnoreCase(String.valueOf(source.getOrDefault("branch", "main")))
                    || !autoDeploy && !buildBroke) {
                continue;
            }
            // Several accounts can deploy one repository; a problem with one of them must not hold back the others.
            try {
                if (run.inProgress()) {
                    builds.buildRunning(service.getId(), run.commitSha(), run.url());
                    recorded++;
                } else if (buildBroke) {
                    builds.buildFailed(service.getId(), run.commitSha(), run.conclusion(), run.url());
                    recorded++;
                } else {
                    DeploymentEntity deployment =
                            deploymentService.deployBuiltCommit(service.getId(), run.commitSha(), run.imageTag());
                    triggered++;
                    log.info("Auto-deploy service={} deployment={} branch={} tag={}",
                            service.getId(), deployment.getId(), run.branch(), run.imageTag());
                }
            } catch (RuntimeException e) {
                failed++;
                log.warn("Webhook for service {} not applied: {}", service.getId(), e.getMessage());
            }
        }
        return new Result(true, Map.of(
                "matched", matches.size(),
                "triggered", triggered,
                "recorded", recorded,
                "failed", failed,
                "action", run.action(),
                "conclusion", run.conclusion(),
                "repository", run.repository(),
                "branch", run.branch(),
                "commitSha", run.commitSha()));
    }

    /** Only services whose owner was verified to have push access to this repository. */
    private static boolean isBuiltFrom(ServiceEntity service, String repository) {
        Map<String, Object> source = service.getSourceDetails();
        return source != null
                && Boolean.TRUE.equals(source.get(CiBootstrapService.REPO_ACCESS_VERIFIED))
                && normalizeRepository(text(source.get("repositoryUrl"))).equals(normalizeRepository(repository));
    }

    private void requireValidSignature(byte[] body, String signature) {
        String secret = settings.get(PlatformSettingsService.GITHUB_WEBHOOK_SECRET);
        if (!StringUtils.hasText(secret)) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "GitHub webhook secret is not configured");
        }
        if (!StringUtils.hasText(signature) || !signature.startsWith("sha256=")) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Missing X-Hub-Signature-256");
        }
        byte[] expected;
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            expected = ("sha256=" + HexFormat.of().formatHex(mac.doFinal(body))).getBytes(StandardCharsets.UTF_8);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
        if (!MessageDigest.isEqual(expected, signature.toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8))) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid webhook signature");
        }
    }

    private Map<String, Object> parse(byte[] body) {
        try {
            return json.readValue(body, new TypeReference<>() {
            });
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Malformed request");
        }
    }

    private static String repositoryUrl(Map<String, Object> payload) {
        if (!(payload.get("repository") instanceof Map<?, ?> repository)) return "";
        return text(repository.get("clone_url") != null ? repository.get("clone_url") : repository.get("html_url"));
    }

    private static String text(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    static String normalizeRepository(String url) {
        String u = url == null ? "" : url.trim().toLowerCase(Locale.ROOT)
                .replace("git@github.com:", "https://github.com/")
                .replace("ssh://git@github.com/", "https://github.com/");
        if (u.endsWith(".git")) u = u.substring(0, u.length() - 4);
        return u.endsWith("/") ? u.substring(0, u.length() - 1) : u;
    }
}
