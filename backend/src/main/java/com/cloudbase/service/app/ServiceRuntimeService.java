package com.cloudbase.service.app;

import com.cloudbase.entity.DeploymentEntity;
import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.entity.UserEntity;
import com.cloudbase.model.ServiceStatus;
import com.cloudbase.repository.DeploymentRepository;
import com.cloudbase.service.ContainerRuntimeService;
import com.cloudbase.service.ServiceMetricsService;
import com.cloudbase.service.support.AccessGuard;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Looks into a running service: logs, terminal and metrics. */
@Service
public class ServiceRuntimeService {

    private static final Logger log = LoggerFactory.getLogger(ServiceRuntimeService.class);
    private static final int MAX_LOG_LINES = 2000;

    private final AccessGuard access;
    private final ServiceManagementService management;
    private final ContainerRuntimeService runtime;
    private final ServiceMetricsService metrics;
    private final DeploymentRepository deployments;

    public ServiceRuntimeService(AccessGuard access, ServiceManagementService management, ContainerRuntimeService runtime,
                                 ServiceMetricsService metrics, DeploymentRepository deployments) {
        this.access = access;
        this.management = management;
        this.runtime = runtime;
        this.metrics = metrics;
        this.deployments = deployments;
    }

    /** The latest deploy's log followed by what the container printed. */
    public List<Map<String, Object>> logs(String serviceId, UserEntity user, int tail) {
        ServiceEntity service = access.service(serviceId, user);
        int lines = Math.min(MAX_LOG_LINES, Math.max(1, tail));
        List<Map<String, Object>> out = new ArrayList<>(latestDeployLog(serviceId, Math.max(40, Math.min(80, lines))));
        List<Map<String, Object>> container = containerLog(service, lines);
        if (!out.isEmpty() && !container.isEmpty()) {
            out.add(line("split-container", Instant.now(), "info", "system", "── Container logs ──"));
        }
        out.addAll(container);
        if (out.isEmpty()) {
            out.add(line("hint-0", Instant.now(), "info", "system", hint(service.getStatus())));
        }
        return out;
    }

    private List<Map<String, Object>> containerLog(ServiceEntity service, int lines) {
        try {
            return runtime.fetchLogs(service, lines);
        } catch (RuntimeException e) {
            log.debug("No container logs for {}: {}", service.getId(), e.getMessage()); // the deploy log still helps
            return List.of();
        }
    }

    private List<Map<String, Object>> latestDeployLog(String serviceId, int maxLines) {
        DeploymentEntity latest = deployments.findByServiceIdOrderByStartedAtDesc(serviceId, PageRequest.of(0, 1))
                .stream().findFirst().orElse(null);
        if (latest == null) {
            return List.of();
        }
        Instant time = latest.getStartedAt() == null ? Instant.now() : latest.getStartedAt();
        List<Map<String, Object>> out = new ArrayList<>();
        out.add(line(latest.getId() + "-head", time, "info", "deploy",
                "── Deploy " + latest.getId() + " · " + latest.getStatus() + " ──"));
        if (latest.getLogs() != null) {
            for (String raw : latest.getLogs().split("\\R")) {
                if (out.size() >= maxLines) break;
                if (raw.isBlank()) continue;
                time = time.plusMillis(50); // lines carry no date of their own; this keeps their order
                out.add(line(latest.getId() + "-" + out.size(), time, levelOf(raw), "deploy", raw.trim()));
            }
        }
        return out;
    }

    private static String levelOf(String message) {
        String lower = message.toLowerCase(Locale.ROOT);
        if (lower.contains("could not") || lower.contains("failed") || lower.contains("error")) return "error";
        return lower.contains("warning") || lower.contains("connect github") ? "warn" : "info";
    }

    private static String hint(ServiceStatus status) {
        return switch (status) {
            case BUILDING -> "Build in progress. Logs appear here once the image is ready and the service starts.";
            case DEPLOYING -> "Starting your service. Logs appear here once it is running.";
            case FAILED -> "The last deploy did not finish. Open Deployments for details, fix the issue, then Redeploy.";
            default -> "Nothing is running yet. Deploy the service to see its logs.";
        };
    }

    private static Map<String, Object> line(String id, Instant time, String level, String stream, String message) {
        return Map.of("id", id, "timestamp", time.toString(), "level", level, "stream", stream, "message", message);
    }

    public List<String> exec(String serviceId, UserEntity user, String command) {
        AccessGuard.requireCanManage(user);
        ServiceEntity service = management.get(serviceId, user);
        if (service.getStatus() != ServiceStatus.RUNNING) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Service must be RUNNING to use the terminal");
        }
        return runtime.exec(service, command);
    }

    public Map<String, Object> metrics(String serviceId, UserEntity user, String range) {
        ServiceEntity service = access.service(serviceId, user);
        String window = range == null || range.isBlank() ? "1h" : range;
        Map<String, Object> live = runtime.fetchMetrics(service);
        try {
            metrics.recordSample(serviceId, live);
        } catch (RuntimeException e) {
            log.debug("Metrics sample for {} not stored: {}", serviceId, e.getMessage());
        }
        Map<String, Object> out = new LinkedHashMap<>(live);
        out.put("range", window);
        out.put("history", metrics.history(serviceId, window));
        return out;
    }
}
