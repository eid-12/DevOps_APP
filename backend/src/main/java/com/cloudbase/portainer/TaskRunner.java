package com.cloudbase.portainer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Runs one script in a container of its own and removes the container afterwards. */
@Component
public class TaskRunner {

    /** Role label, by which the clean-up job finds containers a crash left behind. */
    public static final String ROLE = "task";
    /** Role of the container a file is read out of; it never runs, and a slow download may need it for long. */
    public static final String FILE_ROLE = "file-reader";

    private static final Logger log = LoggerFactory.getLogger(TaskRunner.class);
    private static final Duration CALL = Duration.ofSeconds(30);
    private static final Duration CREATE = Duration.ofMinutes(5);
    private static final Duration LOOK_EVERY = Duration.ofMillis(700);
    private static final int OUTPUT_LINES = 20;

    private final ContainerClient containers;

    public TaskRunner(ContainerClient containers) {
        this.containers = containers;
    }

    /**
     * @param env     values the script reads; nothing a user chose is ever written into the script itself
     * @param binds   host folders it sees, as host:container[:ro]
     * @param network Docker network mode; "none" keeps it offline
     */
    public record Task(String image, String script, Map<String, String> env, List<String> binds, String network,
                       int memoryMb) {
    }

    public record Result(int exitCode, String output) {
    }

    /** @throws RuntimeException when it could not run or did not end in time; it is stopped then */
    public Result run(Task task, Duration limit) {
        String name = "cb-task-" + UUID.randomUUID().toString().substring(0, 12);
        ContainerClient.ImageName image = ContainerClient.ImageName.parse(task.image());
        Map<String, Object> body = Map.of(
                "Image", task.image(),
                "Entrypoint", List.of("sh", "-c"),
                "Cmd", List.of(task.script()),
                "User", "0",
                "Env", task.env().entrySet().stream().map(e -> e.getKey() + "=" + e.getValue()).toList(),
                "Labels", Map.of("cloudbase.role", ROLE),
                "HostConfig", hostConfig(task));
        try {
            containers.createAndStart(name, image.name(), image.tag(), body).block(CREATE);
            ContainerDetails ended = waitForEnd(name, limit);
            String output = containers.logs(name, OUTPUT_LINES).block(CALL);
            Integer code = ended.state() == null ? null : ended.state().exitCode();
            return new Result(code == null ? -1 : code, output == null ? "" : output);
        } finally {
            remove(name);
        }
    }

    private static Map<String, Object> hostConfig(Task task) {
        return Map.of(
                "NetworkMode", task.network(),
                "Binds", task.binds(),
                "RestartPolicy", Map.of("Name", "no"),
                "SecurityOpt", List.of("no-new-privileges:true"),
                "CapDrop", ComposeGenerator.TENANT_CAP_DROP,
                "Memory", task.memoryMb() * 1024L * 1024,
                "NanoCpus", 1_000_000_000L,
                "PidsLimit", Long.parseLong(ComposeGenerator.PIDS_LIMIT));
    }

    private ContainerDetails waitForEnd(String name, Duration limit) {
        long deadline = System.nanoTime() + limit.toNanos();
        while (true) {
            ContainerDetails details = containers.find(name).block(CALL);
            if (details == null) {
                throw new IllegalStateException("The task's container disappeared");
            }
            if (!details.isRunning()) {
                return details;
            }
            if (System.nanoTime() >= deadline) {
                throw new IllegalStateException("The task did not end within " + limit.toMinutes() + " minutes");
            }
            try {
                Thread.sleep(LOOK_EVERY.toMillis());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("interrupted");
            }
        }
    }

    /**
     * Opens a file on the host. Docker hands out files only through a container, so one that never starts holds the
     * folder until the stream is closed.
     */
    public InputStream openFile(String image, String hostFolder, String fileName) {
        String name = "cb-file-" + UUID.randomUUID().toString().substring(0, 12);
        Map<String, Object> body = Map.of(
                "Image", image,
                "Labels", Map.of("cloudbase.role", FILE_ROLE),
                "HostConfig", Map.of("NetworkMode", "none", "Binds", List.of(hostFolder + ":/files:ro")));
        try {
            ContainerClient.ImageName parsed = ContainerClient.ImageName.parse(image);
            containers.create(name, parsed.name(), parsed.tag(), body).block(CREATE);
            return new TarEntryStream(containers.archive(name, "/files/" + fileName), () -> remove(name));
        } catch (RuntimeException | IOException e) {
            remove(name);
            throw new IllegalStateException("Could not open " + fileName + ": " + e.getMessage(), e);
        }
    }

    private void remove(String name) {
        containers.remove(name).onErrorResume(e -> {
            log.warn("Container {} is left for the clean-up job: {}", name, e.getMessage());
            return Mono.empty();
        }).block(CALL);
    }
}
