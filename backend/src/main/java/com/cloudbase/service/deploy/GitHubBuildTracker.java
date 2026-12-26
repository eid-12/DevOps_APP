package com.cloudbase.service.deploy;

import com.cloudbase.entity.DeploymentEntity;
import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.model.DeploymentStatus;
import com.cloudbase.model.ServiceStatus;
import com.cloudbase.service.support.AccessGuard;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.URI;
import java.util.List;

/**
 * Mirrors a GitHub Actions build in the service's deployment list, before CloudBase has anything to deploy. These
 * rows have no compose file. While a real deploy is running they stay out of its way.
 */
@Component
class GitHubBuildTracker {

    private final AccessGuard access;
    private final DeploymentRecorder recorder;
    private final DeployOutcomeNotifier notifier;
    private final TransactionTemplate transactions;

    GitHubBuildTracker(AccessGuard access, DeploymentRecorder recorder, DeployOutcomeNotifier notifier,
                       TransactionTemplate transactions) {
        this.access = access;
        this.recorder = recorder;
        this.notifier = notifier;
        this.transactions = transactions;
    }

    void buildRunning(String serviceId, String commitSha, String runUrl) {
        transactions.executeWithoutResult(tx -> {
            String row = trackedBuild(serviceId, commitSha);
            if (row != null) {
                String link = githubLink(runUrl);
                recorder.stage(row, DeploymentStatus.BUILDING, "building",
                        "GitHub Actions is building the image" + (link.isEmpty() ? "" : " — " + link));
            }
        });
    }

    void buildFailed(String serviceId, String commitSha, String conclusion, String runUrl) {
        String link = githubLink(runUrl);
        String error = "GitHub Actions failed (" + conclusion.replaceAll("[^a-z_]", "") + ")"
                + ". Fix the workflow, then Redeploy." + (link.isEmpty() ? "" : " Open the run: " + link);
        Boolean recorded = transactions.execute(tx -> {
            String row = trackedBuild(serviceId, commitSha);
            return row != null && recorder.failed(serviceId, row, error);
        });
        if (Boolean.TRUE.equals(recorded)) {
            notifier.failed(serviceId, error);
        }
    }

    /** The row that shows the current build, opened when there is none; null while a real deploy runs. */
    private String trackedBuild(String serviceId, String commitSha) {
        ServiceEntity service = access.lockedService(serviceId);
        List<DeploymentEntity> running = recorder.inFlight(serviceId);
        if (running.stream().anyMatch(DeploymentRecorder::isRealAttempt)) {
            return null;
        }
        return running.stream().findFirst()
                .orElseGet(() -> recorder.open(service,
                        new DeploymentRecorder.Origin("github-workflow", commitSha, null, null),
                        DeploymentStatus.BUILDING, ServiceStatus.BUILDING, null))
                .getId();
    }

    /** The run's address when it really is one on github.com, otherwise empty. */
    static String githubLink(String url) {
        if (url == null || url.isBlank()) return "";
        try {
            URI uri = URI.create(url.trim());
            return "https".equalsIgnoreCase(uri.getScheme()) && "github.com".equalsIgnoreCase(uri.getHost())
                    ? uri.toString() : "";
        } catch (IllegalArgumentException e) {
            return "";
        }
    }
}
