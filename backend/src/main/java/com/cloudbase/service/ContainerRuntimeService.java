package com.cloudbase.service;

import com.cloudbase.dto.RuntimeDtos.LogLine;
import com.cloudbase.dto.RuntimeDtos.ResourceUsage;
import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.model.ServiceSourceType;
import com.cloudbase.model.ServiceStatus;
import com.cloudbase.portainer.ComposeGenerator;
import com.cloudbase.portainer.ContainerClient;
import com.cloudbase.portainer.ContainerDetails;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.buffer.DataBufferLimitException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Live operations on a service's container: logs, exec, stats, lifecycle.
 */
@Service
public class ContainerRuntimeService {

    private static final Logger log = LoggerFactory.getLogger(ContainerRuntimeService.class);
    private static final Duration TIMEOUT = Duration.ofSeconds(8);
    private static final Duration STATUS_TIMEOUT = Duration.ofSeconds(6);
    private static final Duration METRICS_TIMEOUT = Duration.ofSeconds(4);
    /** Docker gives a container 10 s to end on its own before it kills it. */
    private static final Duration LIFECYCLE_TIMEOUT = Duration.ofSeconds(30);
    private static final Duration EXEC_TIMEOUT = Duration.ofSeconds(25);

    private final ContainerClient containers;
    private final ComposeGenerator composeGenerator;

    public ContainerRuntimeService(ContainerClient containers, ComposeGenerator composeGenerator) {
        this.containers = containers;
        this.composeGenerator = composeGenerator;
    }

    /** What the container printed last, oldest first. */
    public List<LogLine> logs(ServiceEntity service, int tail) {
        String raw = containers.logs(requireContainerId(service), tail).block(TIMEOUT);
        return ContainerLogParser.parse(raw);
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
            String out = containers.exec(containerId, cmd).block(EXEC_TIMEOUT);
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

    /** What the container uses now; empty when it does not run or the host does not answer. */
    public Optional<ResourceUsage> usage(ServiceEntity service) {
        try {
            return Optional.ofNullable(containers.stats(requireContainerId(service)).block(METRICS_TIMEOUT))
                    .map(stats -> new ResourceUsage(round(stats.cpuPercent(), 2), round(stats.memoryUsageMb(), 1),
                            round(stats.memoryLimitMb(), 1), round(stats.memoryPercent(), 1)));
        } catch (RuntimeException e) {
            log.debug("No metrics for {}: {}", service.getId(), e.getMessage());
            return Optional.empty();
        }
    }

    private static double round(double value, int decimals) {
        return BigDecimal.valueOf(value).setScale(decimals, RoundingMode.HALF_UP).doubleValue();
    }

    /**
     * The status as Docker sees it. A service being deployed keeps the status its deploy gave it, and any other keeps
     * its own while the host does not answer.
     */
    public ServiceStatus resolveLiveStatus(ServiceEntity service) {
        ServiceStatus known = service.getStatus();
        if (known == ServiceStatus.DEPLOYING || known == ServiceStatus.BUILDING || known == ServiceStatus.PENDING) {
            return known;
        }
        try {
            return containers.findId(resolveName(service)).flatMap(containers::find).blockOptional(STATUS_TIMEOUT)
                    .map(details -> liveStatus(details.status(), known))
                    .orElse(known);
        } catch (RuntimeException e) {
            log.debug("Live status of {} unknown: {}", service.getId(), e.getMessage());
            return known;
        }
    }

    private static ServiceStatus liveStatus(String docker, ServiceStatus known) {
        return switch (docker.toLowerCase(Locale.ROOT)) {
            case "running" -> ServiceStatus.RUNNING;
            case "restarting" -> ServiceStatus.CRASHED;
            case "exited", "dead" -> known == ServiceStatus.STOPPED ? ServiceStatus.STOPPED : ServiceStatus.FAILED;
            case "created", "paused" -> ServiceStatus.STOPPED;
            default -> known;
        };
    }

    /** @throws RuntimeException when the container still runs afterwards */
    public void stop(ServiceEntity service) {
        String name = resolveName(service);
        String id = containers.findId(name).block(TIMEOUT);
        if (id == null || id.isBlank()) {
            return; // never deployed: nothing runs
        }
        containers.stop(id).block(LIFECYCLE_TIMEOUT);
        if (isRunning(id)) {
            throw new IllegalStateException("Container " + name + " still runs after stop");
        }
    }

    public void restart(ServiceEntity service) {
        String containerId = requireContainerId(service);
        containers.restart(containerId).block(LIFECYCLE_TIMEOUT);
    }

    public void start(ServiceEntity service) {
        String id = requireContainerId(service);
        containers.start(id).block(LIFECYCLE_TIMEOUT);
        if (!isRunning(id)) {
            throw new IllegalStateException("Container " + resolveName(service) + " does not run after start");
        }
    }

    private boolean isRunning(String containerId) {
        return containers.find(containerId).map(ContainerDetails::isRunning).defaultIfEmpty(false).block(TIMEOUT);
    }

    private static List<String> helpLines(ServiceEntity service) {
        List<String> lines = new ArrayList<>();
        lines.add("CloudBase container shell");
        lines.add("Runs inside " + (service.getContainerName() != null ? service.getContainerName() : service.getName()));
        if (service.getSourceType() == ServiceSourceType.DATABASE) {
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
        String id = containers.findId(name).block(TIMEOUT);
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
}
