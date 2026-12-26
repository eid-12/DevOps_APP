package com.cloudbase.service;

import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.model.ServiceStatus;
import com.cloudbase.portainer.ComposeGenerator;
import com.cloudbase.portainer.PortainerClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.buffer.DataBufferLimitException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Live operations on a service's container: logs, exec, stats, lifecycle.
 */
@Service
public class ContainerRuntimeService {

    private static final Logger log = LoggerFactory.getLogger(ContainerRuntimeService.class);
    private static final Duration TIMEOUT = Duration.ofSeconds(8);
    private static final Duration METRICS_TIMEOUT = Duration.ofSeconds(4);
    /** Docker gives a container 10 s to end on its own before it kills it. */
    private static final Duration LIFECYCLE_TIMEOUT = Duration.ofSeconds(30);
    private static final Duration EXEC_TIMEOUT = Duration.ofSeconds(25);

    private final PortainerClient portainerClient;
    private final ComposeGenerator composeGenerator;

    public ContainerRuntimeService(PortainerClient portainerClient, ComposeGenerator composeGenerator) {
        this.portainerClient = portainerClient;
        this.composeGenerator = composeGenerator;
    }

    public List<Map<String, Object>> fetchLogs(ServiceEntity service, int tail) {
        String containerId = requireContainerId(service);
        String raw = portainerClient.getContainerLogs(containerId, tail).block(TIMEOUT);
        return parseLogLines(raw == null ? "" : raw);
    }

    public List<String> exec(ServiceEntity service, String command) {
        String cmd = command == null ? "" : command.trim();
        if (cmd.isBlank()) {
            return List.of();
        }
        if ("clear".equalsIgnoreCase(cmd) || "cls".equalsIgnoreCase(cmd)) {
            return List.of("__CLEAR__");
        }
        if ("help".equalsIgnoreCase(cmd)) {
            return helpLines(service);
        }
        String containerId = requireContainerId(service);
        try {
            String out = portainerClient.exec(containerId, cmd).block(EXEC_TIMEOUT);
            if (out == null || out.isBlank()) {
                return List.of("(no output)");
            }
            String[] parts = out.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
            List<String> lines = new ArrayList<>();
            for (String p : parts) {
                if (!p.isEmpty() || lines.isEmpty()) {
                    lines.add(p);
                }
            }
            if (lines.size() > 1 && lines.get(lines.size() - 1).isEmpty()) {
                lines.remove(lines.size() - 1);
            }
            return lines.isEmpty() ? List.of("(no output)") : lines;
        } catch (RuntimeException e) {
            throw execFailure(service, e);
        }
    }

    /** Says what the user can do; the raw error names internal addresses and is only logged. */
    private static ResponseStatusException execFailure(ServiceEntity service, RuntimeException error) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            // Output is buffered up to WebClient's in-memory limit (256 KB), so one command cannot exhaust the API.
            if (t instanceof DataBufferLimitException) {
                return new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                        "The command printed more than 256 KB. Narrow it down, for example: your-command | head -n 200");
            }
            String message = String.valueOf(t.getMessage());
            if (message.startsWith("Container is ") || message.startsWith("Container refused exec")) {
                return new ResponseStatusException(HttpStatus.CONFLICT,
                        "The container is restarting or stopped. Check Logs, then try again.");
            }
            if (message.startsWith("Timeout on blocking read")) {
                return new ResponseStatusException(HttpStatus.GATEWAY_TIMEOUT, "The command did not finish within "
                        + EXEC_TIMEOUT.toSeconds() + " seconds. The terminal runs one short command at a time.");
            }
        }
        log.warn("Exec in {} failed: {}", service.getId(), error.toString());
        return new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Could not run the command. Try again in a minute.");
    }

    public Map<String, Object> fetchMetrics(ServiceEntity service) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("serviceId", service.getId());
        result.put("containerName", resolveName(service));
        try {
            String containerId = requireContainerId(service);
            Map<String, Object> stats = portainerClient.getContainerStats(containerId).block(METRICS_TIMEOUT);
            if (stats == null) {
                result.put("available", false);
                return result;
            }
            result.put("available", true);
            result.putAll(summarizeStats(stats));
        } catch (Exception e) {
            result.put("available", false);
            log.debug("No metrics for {}: {}", service.getId(), e.getMessage());
        }
        return result;
    }

    /**
     * Best-effort: map live Docker state onto the service entity status.
     * Skips while a deploy is in flight so we don't clobber DEPLOYING.
     */
    public ServiceStatus resolveLiveStatus(ServiceEntity service) {
        if (service.getStatus() == ServiceStatus.DEPLOYING
                || service.getStatus() == ServiceStatus.BUILDING
                || service.getStatus() == ServiceStatus.PENDING) {
            return service.getStatus();
        }
        try {
            String name = resolveName(service);
            String id = portainerClient.findContainerIdByName(name).block(Duration.ofSeconds(3));
            if (id == null || id.isBlank()) {
                return service.getStatus() == ServiceStatus.STOPPED
                        ? ServiceStatus.STOPPED
                        : service.getStatus();
            }
            Map<String, Object> inspect = portainerClient.inspectContainer(id).block(Duration.ofSeconds(3));
            String state = PortainerClient.containerState(inspect);
            return switch (state.toLowerCase(Locale.ROOT)) {
                case "running" -> ServiceStatus.RUNNING;
                case "restarting" -> ServiceStatus.CRASHED;
                case "exited", "dead" ->
                        service.getStatus() == ServiceStatus.STOPPED ? ServiceStatus.STOPPED : ServiceStatus.FAILED;
                case "created", "paused" -> ServiceStatus.STOPPED;
                default -> service.getStatus();
            };
        } catch (Exception e) {
            return service.getStatus();
        }
    }

    /** @throws RuntimeException when the container still runs afterwards */
    public void stop(ServiceEntity service) {
        String name = resolveName(service);
        String id = portainerClient.findContainerIdByName(name).block(TIMEOUT);
        if (id == null || id.isBlank()) {
            return; // never deployed: nothing runs
        }
        portainerClient.stopContainer(id).block(LIFECYCLE_TIMEOUT);
        if (isRunning(id)) {
            throw new IllegalStateException("Container " + name + " still runs after stop");
        }
    }

    public void restart(ServiceEntity service) {
        String containerId = requireContainerId(service);
        portainerClient.restartContainer(containerId).block(LIFECYCLE_TIMEOUT);
    }

    public void start(ServiceEntity service) {
        String id = requireContainerId(service);
        portainerClient.startContainer(id).block(LIFECYCLE_TIMEOUT);
        if (!isRunning(id)) {
            throw new IllegalStateException("Container " + resolveName(service) + " does not run after start");
        }
    }

    private boolean isRunning(String containerId) {
        Map<String, Object> inspect = portainerClient.inspectContainer(containerId).block(TIMEOUT);
        return "running".equalsIgnoreCase(PortainerClient.containerState(inspect));
    }

    private static List<String> helpLines(ServiceEntity service) {
        List<String> lines = new ArrayList<>();
        lines.add("CloudBase container shell");
        lines.add("Runs inside " + (service.getContainerName() != null ? service.getContainerName() : service.getName()));
        if (service.getSourceType() == com.cloudbase.model.ServiceSourceType.DATABASE) {
            Map<String, Object> src = service.getSourceDetails() != null ? service.getSourceDetails() : Map.of();
            String dbType = String.valueOf(src.getOrDefault("dbType", "DATABASE"));
            lines.add("Database: " + dbType);
            switch (dbType) {
                case "MYSQL" -> {
                    lines.add("Examples:");
                    lines.add("  mysql -u\"$MYSQL_USER\" -p\"$MYSQL_PASSWORD\" -e 'SHOW DATABASES;'");
                    lines.add("  mysql -u\"$MYSQL_USER\" -p\"$MYSQL_PASSWORD\" \"$MYSQL_DATABASE\" -e 'SHOW TABLES;'");
                    lines.add("  mysqladmin -u\"$MYSQL_USER\" -p\"$MYSQL_PASSWORD\" status");
                }
                case "POSTGRESQL" -> {
                    lines.add("Examples:");
                    lines.add("  psql -U \"$POSTGRES_USER\" -d \"$POSTGRES_DB\" -c '\\l'");
                    lines.add("  psql -U \"$POSTGRES_USER\" -d \"$POSTGRES_DB\" -c '\\dt'");
                }
                case "REDIS" -> {
                    lines.add("Examples:");
                    lines.add("  redis-cli -a \"$REDIS_PASSWORD\" --no-auth-warning PING");
                    lines.add("  redis-cli -a \"$REDIS_PASSWORD\" --no-auth-warning INFO");
                }
                case "MONGODB" -> {
                    lines.add("Examples:");
                    lines.add("  mongosh -u \"$MONGO_INITDB_ROOT_USERNAME\" -p \"$MONGO_INITDB_ROOT_PASSWORD\" --eval 'db.runCommand({ping:1})'");
                }
                default -> lines.add("Use the shortcut chips below for engine-specific commands.");
            }
        } else {
            lines.add("Examples: ls -la · pwd · env · ps aux · curl localhost");
        }
        lines.add("Built-ins: help · clear");
        return lines;
    }

    private String requireContainerId(ServiceEntity service) {
        String name = resolveName(service);
        String id = portainerClient.findContainerIdByName(name).block(TIMEOUT);
        if (id == null || id.isBlank()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,
                    "No running container. Deploy the service first.");
        }
        return id;
    }

    private String resolveName(ServiceEntity service) {
        if (service.getContainerName() != null && !service.getContainerName().isBlank()) {
            return service.getContainerName();
        }
        return composeGenerator.resolveContainerName(service);
    }

    private static List<Map<String, Object>> parseLogLines(String raw) {
        List<Map<String, Object>> lines = new ArrayList<>();
        if (raw == null || raw.isBlank()) return lines;
        String[] parts = raw.replace("\r\n", "\n").replace('\r', '\n').split("\n");
        int i = 0;
        for (String part : parts) {
            if (part.isEmpty()) continue;
            String ts = "";
            String message = part;
            // Docker timestamps: 2024-01-01T12:00:00.000000000Z message
            if (part.length() > 30 && part.charAt(10) == 'T') {
                int sp = part.indexOf(' ');
                if (sp > 0) {
                    ts = part.substring(0, sp);
                    message = part.substring(sp + 1);
                }
            }
            String level = "info";
            String lower = message.toLowerCase(Locale.ROOT);
            if (lower.contains("error") || lower.contains("exception") || lower.contains("fatal")) {
                level = "error";
            } else if (lower.contains("warn")) {
                level = "warn";
            } else if (lower.contains("debug")) {
                level = "debug";
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", "log-" + (++i));
            row.put("timestamp", ts.isBlank() ? java.time.Instant.now().toString() : ts);
            row.put("level", level);
            row.put("message", message);
            lines.add(row);
        }
        return lines;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> summarizeStats(Map<String, Object> stats) {
        Map<String, Object> out = new LinkedHashMap<>();
        double cpuPercent = 0;
        try {
            Map<String, Object> cpuStats = (Map<String, Object>) stats.get("cpu_stats");
            Map<String, Object> preCpu = (Map<String, Object>) stats.get("precpu_stats");
            if (cpuStats != null && preCpu != null) {
                Map<String, Object> cpuUsage = (Map<String, Object>) cpuStats.get("cpu_usage");
                Map<String, Object> preUsage = (Map<String, Object>) preCpu.get("cpu_usage");
                long total = asLong(cpuUsage != null ? cpuUsage.get("total_usage") : null);
                long preTotal = asLong(preUsage != null ? preUsage.get("total_usage") : null);
                long system = asLong(cpuStats.get("system_cpu_usage"));
                long preSystem = asLong(preCpu.get("system_cpu_usage"));
                long cpuDelta = total - preTotal;
                long systemDelta = system - preSystem;
                long online = asLong(cpuStats.get("online_cpus"));
                if (online <= 0 && cpuUsage != null && cpuUsage.get("percpu_usage") instanceof List<?> per) {
                    online = per.size();
                }
                if (systemDelta > 0 && cpuDelta >= 0) {
                    cpuPercent = (cpuDelta * 1.0 / systemDelta) * online * 100.0;
                }
            }
        } catch (Exception ignored) {
            // keep 0
        }

        long memUsage = 0;
        long memLimit = 0;
        try {
            Map<String, Object> mem = (Map<String, Object>) stats.get("memory_stats");
            if (mem != null) {
                memUsage = asLong(mem.get("usage"));
                memLimit = asLong(mem.get("limit"));
            }
        } catch (Exception ignored) {
            // keep 0
        }

        out.put("cpuPercent", Math.round(cpuPercent * 100.0) / 100.0);
        out.put("memoryUsageMb", Math.round(memUsage / (1024.0 * 1024.0) * 10.0) / 10.0);
        out.put("memoryLimitMb", Math.round(memLimit / (1024.0 * 1024.0) * 10.0) / 10.0);
        out.put("memoryPercent", memLimit > 0
                ? Math.round(memUsage * 1000.0 / memLimit) / 10.0
                : 0);
        return out;
    }

    private static long asLong(Object v) {
        if (v == null) return 0L;
        if (v instanceof Number n) return n.longValue();
        try {
            return Long.parseLong(String.valueOf(v));
        } catch (NumberFormatException e) {
            return 0L;
        }
    }
}
