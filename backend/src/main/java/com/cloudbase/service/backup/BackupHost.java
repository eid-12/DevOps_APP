package com.cloudbase.service.backup;

import com.cloudbase.entity.BackupEntity;
import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.portainer.ComposeGenerator;
import com.cloudbase.portainer.TaskRunner;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** The part of backups that happens on the Docker host: making files, putting them back, deleting them. */
@Component
class BackupHost {

    private static final Logger log = LoggerFactory.getLogger(BackupHost.class);
    private static final Duration LIMIT = Duration.ofMinutes(10);
    private static final Duration DELETE_LIMIT = Duration.ofMinutes(1);
    private static final int MEMORY_MB = 512;
    private static final String OFFLINE = "none";

    private final TaskRunner tasks;
    private final ComposeGenerator compose;

    BackupHost(TaskRunner tasks, ComposeGenerator compose) {
        this.tasks = tasks;
        this.compose = compose;
    }

    /** What went wrong, in words for the owner. */
    static final class BackupException extends RuntimeException {
        BackupException(String message) {
            super(message);
        }
    }

    /** @return the size of the new file in bytes */
    long save(ServiceEntity service, BackupEntity backup) {
        BackupRecipe recipe = BackupRecipe.of(service);
        List<String> binds = new ArrayList<>(List.of(folder(service) + ":/backup"));
        if (recipe.ofFiles()) {
            binds.add(dataFolder(service) + ":/data:ro");
        }
        TaskRunner.Result result = run(service, backup, recipe, recipe.saveScript(), binds,
                recipe.ofFiles() ? OFFLINE : networkOf(service));
        if (result.exitCode() == BackupRecipe.NO_SPACE) {
            log.error("Backup {} refused: the host is low on disk space", backup.getId());
            throw new BackupException("The server is low on disk space, so no backup was made. We need to fix this on our side.");
        }
        requireOk("Backup", backup, result, "The backup could not be made. Check that the service is running, then try again.");
        try {
            String[] lines = result.output().trim().split("\\s+");
            return Long.parseLong(lines[lines.length - 1]);
        } catch (NumberFormatException e) {
            throw new BackupException("The backup could not be confirmed. Try again.");
        }
    }

    /** Replaces the current data. For an offline recipe the caller has stopped the service. */
    void restore(ServiceEntity service, BackupEntity backup) {
        BackupRecipe recipe = BackupRecipe.of(service);
        List<String> binds = new ArrayList<>(List.of(folder(service) + ":/backup:ro"));
        if (recipe.offline()) {
            binds.add(dataFolder(service) + ":/data");
        }
        TaskRunner.Result result = run(service, backup, recipe, recipe.restoreScript(), binds,
                recipe.offline() ? OFFLINE : networkOf(service));
        requireOk("Restore of", backup, result, "The backup could not be put back.");
    }

    void delete(ServiceEntity service, List<BackupEntity> backups) {
        BackupRecipe recipe = BackupRecipe.of(service);
        for (BackupEntity backup : backups) {
            TaskRunner.Result result = tasks.run(new TaskRunner.Task(BackupRecipe.TOOLS_IMAGE,
                    "rm -f \"/backup/$FILE\" \"/backup/$FILE.part\"", Map.of("FILE", fileName(backup, recipe)),
                    List.of(folder(service) + ":/backup"), OFFLINE, MEMORY_MB), DELETE_LIMIT);
            requireOk("Deleting", backup, result, "The backup could not be deleted. Try again in a minute.");
        }
    }

    InputStream open(ServiceEntity service, BackupEntity backup) {
        return tasks.openFile(BackupRecipe.TOOLS_IMAGE, folder(service), fileName(backup, BackupRecipe.of(service)));
    }

    static String fileName(BackupEntity backup, BackupRecipe recipe) {
        return backup.getId() + "." + recipe.extension();
    }

    private TaskRunner.Result run(ServiceEntity service, BackupEntity backup, BackupRecipe recipe, String script,
                                  List<String> binds, String network) {
        Map<String, String> env = new HashMap<>(recipe.env());
        env.put("FILE", fileName(backup, recipe));
        return tasks.run(new TaskRunner.Task(recipe.image(), script, env, binds, network, MEMORY_MB), LIMIT);
    }

    private static void requireOk(String what, BackupEntity backup, TaskRunner.Result result, String message) {
        if (result.exitCode() != 0) {
            log.warn("{} {} ended with exit code {}: {}", what, backup.getId(), result.exitCode(), result.output().trim());
            throw new BackupException(message);
        }
    }

    /** Inside the database's own network, so it is reached as 127.0.0.1 and nothing else can listen in. */
    private String networkOf(ServiceEntity service) {
        return "container:" + compose.resolveContainerName(service);
    }

    private String folder(ServiceEntity service) {
        return compose.resolveBackupHostPath(service);
    }

    private String dataFolder(ServiceEntity service) {
        return compose.resolveVolumeHostPath(service.getProject().getOwnerId(), service);
    }
}
