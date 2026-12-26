package com.cloudbase.service.ci;

import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.entity.UserEntity;
import com.cloudbase.github.GitHubOAuthException;
import com.cloudbase.github.GitHubRepoClient;
import com.cloudbase.github.GitHubRepoClient.OwnerRepo;
import com.cloudbase.service.ComposeInputValidator;
import com.cloudbase.service.PlatformSettingsService;
import com.cloudbase.service.StartCommandValidator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ResponseStatusException;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Prepares a GitHub repository to build for CloudBase: Dockerfile, Actions workflow and webhook. Calls GitHub, so it
 * is slow; its outcome is described in the service's own settings ({@code ci*} keys), which only CloudBase writes.
 */
@Service
public class CiBootstrapService {

    /** Set once the owner was seen to have push access; webhook deploys require it. */
    public static final String REPO_ACCESS_VERIFIED = "ciRepoAccessVerified";

    private static final Logger log = LoggerFactory.getLogger(CiBootstrapService.class);
    private static final String READY = "ciBootstrapped";
    private static final String MESSAGE = "ciMessage";
    private static final String DEFAULT_BRANCH = "main";
    private static final String DEFAULT_RUNTIME = "node";

    private final GitHubRepoClient github;
    private final PlatformSettingsService settings;

    public CiBootstrapService(GitHubRepoClient github, PlatformSettingsService settings) {
        this.github = github;
        this.settings = settings;
    }

    /** Which of the repository's parts were put in place. */
    private record Setup(boolean dockerfileCreated, boolean workflowCreated, boolean webhookRegistered) {
    }

    /**
     * Never fails because of GitHub: what went wrong is in the returned settings, for the owner to read and retry.
     *
     * @return the service's settings with the outcome, for the caller to store
     */
    public Map<String, Object> bootstrapGitHubService(UserEntity owner, ServiceEntity service) {
        Map<String, Object> details = service.getSourceDetails() == null
                ? new HashMap<>() : new HashMap<>(service.getSourceDetails());
        String branch = textOr(details, "branch", DEFAULT_BRANCH);
        String runtime = textOr(details, "runtime", DEFAULT_RUNTIME);
        String startCommand = StartCommandValidator.validateRequired(
                textOr(details, "startCommand", StartCommandValidator.defaultFor(runtime))).normalized();
        details.put("startCommand", startCommand);

        OwnerRepo repo;
        try {
            repo = GitHubRepoClient.parseOwnerRepo(textOr(details, "repositoryUrl", ""));
        } catch (GitHubOAuthException e) {
            return notReady(details, e.getMessage());
        }
        // The image always lives in the repository's own GitHub Container Registry and is derived from the
        // repository, never taken from user input, so a service cannot point at someone else's package.
        String image = imageOf(repo);
        details.put("imageName", image);
        details.put("runtime", runtime);
        details.putIfAbsent("autoDeploy", true);

        String token = owner.getGithubAccessToken();
        if (!StringUtils.hasText(token)) {
            return notReady(details, "Connect GitHub on Account before CI bootstrap.");
        }
        try {
            // Nothing is written to a repository, and no webhook deploy reaches this service, unless the owner's
            // GitHub account may push to it. Write collaborators qualify, so shared repositories keep working.
            details.put(REPO_ACCESS_VERIFIED, false); // stays so when the check itself fails
            if (!github.canPush(token, repo.owner(), repo.repo())) {
                log.warn("CI bootstrap refused service={}: no push access to {}/{}",
                        service.getId(), repo.owner(), repo.repo());
                return notReady(details, noPushAccess(repo));
            }
            details.put(REPO_ACCESS_VERIFIED, true);

            Setup setup = service.getPreviewOf() == null
                    ? prepare(token, repo, branch, runtime, startCommand, image)
                    : preparePreview(token, repo, branch, runtime, startCommand, image);
            details.put(READY, true);
            details.put("ciDockerfileCreated", setup.dockerfileCreated());
            details.put("ciWorkflowCreated", setup.workflowCreated());
            details.put("ciWebhookRegistered", setup.webhookRegistered());
            details.put(MESSAGE, setup.webhookRegistered()
                    ? "CI ready. Push to the repository to build into its GitHub Container Registry and deploy."
                    : "Dockerfile/workflow injected. Set cloudbase.public-api-url so pushes trigger deploys.");
            details.putIfAbsent("containerPort", portOf(runtime));
            log.info("CI bootstrap ok service={} repo={}/{} {}", service.getId(), repo.owner(), repo.repo(), setup);
            return details;
        } catch (RuntimeException e) {
            log.warn("CI bootstrap failed for {}: {}", service.getId(), e.toString());
            String hint = e.getMessage() != null && e.getMessage().contains("HTTP 404")
                    ? " Reconnect GitHub on Account (needs the workflow scope) then retry." : "";
            return notReady(details, "CI bootstrap failed: " + e.getMessage() + hint);
        }
    }

    /**
     * No secret is written: the workflow publishes to the repository's own package with the job's GITHUB_TOKEN, so
     * CloudBase's registry and Portainer credentials never reach a tenant's repository.
     */
    private Setup prepare(String token, OwnerRepo repo, String branch, String runtime, String startCommand, String image) {
        boolean dockerfile = !github.fileExists(token, repo.owner(), repo.repo(), BuildFiles.DOCKERFILE)
                && github.putTextFile(token, repo.owner(), repo.repo(), BuildFiles.DOCKERFILE,
                BuildFiles.dockerfile(runtime, startCommand),
                "chore(cloudbase): add Dockerfile for CloudBase deploy", branch, false);
        boolean workflow = github.putTextFile(token, repo.owner(), repo.repo(), BuildFiles.WORKFLOW,
                BuildFiles.workflow(image), "chore(cloudbase): add CloudBase deploy workflow", branch, true);

        return new Setup(dockerfile, workflow, registerWebhook(token, repo));
    }

    /**
     * Like {@link #prepare}, but adds a commit to the branch only when something is missing there: people compare
     * and merge it. A new commit starts a build by itself; without one the build is started here.
     */
    private Setup preparePreview(String token, OwnerRepo repo, String branch, String runtime, String startCommand, String image) {
        String build = BuildFiles.workflow(image);
        boolean dockerfile = github.readFile(token, repo.owner(), repo.repo(), BuildFiles.DOCKERFILE, branch).isEmpty();
        boolean workflow = !github.readFile(token, repo.owner(), repo.repo(), BuildFiles.WORKFLOW, branch)
                .map(build::equals).orElse(false);
        boolean webhook = registerWebhook(token, repo); // first, so that no result of the build is missed
        if (dockerfile) {
            github.writeFile(token, repo.owner(), repo.repo(), BuildFiles.DOCKERFILE, BuildFiles.dockerfile(runtime, startCommand),
                    "chore(cloudbase): add Dockerfile for CloudBase deploy", branch);
        }
        if (workflow) {
            github.writeFile(token, repo.owner(), repo.repo(), BuildFiles.WORKFLOW, build,
                    "chore(cloudbase): add CloudBase deploy workflow", branch);
        } else if (!dockerfile) {
            github.dispatchWorkflow(token, repo.owner(), repo.repo(),
                    BuildFiles.WORKFLOW.substring(BuildFiles.WORKFLOW.lastIndexOf('/') + 1), branch);
        }
        return new Setup(dockerfile, workflow, webhook);
    }

    private boolean registerWebhook(String token, OwnerRepo repo) {
        String api = settings.get(PlatformSettingsService.PUBLIC_API_URL);
        if (!StringUtils.hasText(api)) {
            return false;
        }
        github.ensureWebhook(token, repo.owner(), repo.repo(),
                StringUtils.trimTrailingCharacter(api.trim(), '/') + "/api/webhooks/github",
                settings.get(PlatformSettingsService.GITHUB_WEBHOOK_SECRET), List.of("workflow_run"));
        return true;
    }

    /** Whether the last build setup of this service worked. */
    public static boolean isReady(ServiceEntity service) {
        return service.getSourceDetails() != null && Boolean.TRUE.equals(service.getSourceDetails().get(READY));
    }

    public boolean branchExists(UserEntity owner, String repositoryUrl, String branch) {
        assertCanPush(owner, repositoryUrl);
        OwnerRepo repo = GitHubRepoClient.parseOwnerRepo(repositoryUrl);
        return github.branchExists(owner.getGithubAccessToken(), repo.owner(), repo.repo(), branch);
    }

    /** 403 unless the owner's connected GitHub account may push to the repository (its owner or a collaborator). */
    public void assertCanPush(UserEntity owner, String repositoryUrl) {
        OwnerRepo repo = GitHubRepoClient.parseOwnerRepo(repositoryUrl);
        String token = owner.getGithubAccessToken();
        if (!StringUtils.hasText(token)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Connect GitHub on Account before adding a GitHub service.");
        }
        if (!github.canPush(token, repo.owner(), repo.repo())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, noPushAccess(repo));
        }
    }

    private static Map<String, Object> notReady(Map<String, Object> details, String why) {
        details.put(READY, false);
        details.put(MESSAGE, why);
        return details;
    }

    private static String noPushAccess(OwnerRepo repo) {
        return "Your connected GitHub account cannot push to " + repo.owner() + "/" + repo.repo()
                + ". Pick a repository you own or have write access to, or ask its owner to add you as a collaborator.";
    }

    /** {@code ghcr.io/<owner>/<repo>} in lowercase, as GitHub Container Registry requires. */
    private static String imageOf(OwnerRepo repo) {
        return ComposeInputValidator.requireImage(
                ("ghcr.io/" + repo.owner() + "/" + repo.repo()).toLowerCase(Locale.ROOT));
    }

    /** What the Dockerfile CloudBase writes for this runtime listens on. */
    private static int portOf(String runtime) {
        return switch (runtime.toLowerCase(Locale.ROOT)) {
            case "java", "go", "dotnet" -> 8080;
            case "python" -> 8000;
            default -> 80;
        };
    }

    private static String textOr(Map<String, Object> details, String key, String fallback) {
        Object value = details.get(key);
        return value == null || value.toString().isBlank() ? fallback : value.toString().trim();
    }
}
