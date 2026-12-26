package com.cloudbase.service.app;

import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.github.GitHubOAuthException;
import com.cloudbase.github.GitHubRepoClient;
import com.cloudbase.model.ServiceSourceType;
import com.cloudbase.portainer.ComposeGenerator;
import com.cloudbase.service.ci.CiBootstrapService;
import com.cloudbase.service.ComposeInputValidator;
import com.cloudbase.service.StartCommandValidator;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Rules for a service's source settings: what users may set, what is fixed after creation, and what only CloudBase
 * writes. Works on copies; never changes the maps it is given.
 */
final class SourceDetails {

    private static final String REPOSITORY = "repositoryUrl";
    private static final String IMAGE = "imageName";
    private static final String START_COMMAND = "startCommand";
    private static final String PORT = "containerPort";
    /** A change of any of these needs a new build setup in the repository. */
    private static final List<String> BUILD_KEYS =
            List.of(REPOSITORY, "branch", "rootDirectory", "buildCommand", "runtime", START_COMMAND);
    /** Written by the build setup on top of its own {@code ci*} keys. */
    private static final Set<String> SETUP_KEYS = Set.of(IMAGE, "runtime", START_COMMAND);

    private SourceDetails() {
    }

    /** What to store for a new service. */
    static Map<String, Object> forCreate(ServiceSourceType type, String serviceName, Map<String, Object> submitted) {
        Map<String, Object> details = submitted == null ? new HashMap<>() : new HashMap<>(submitted);
        if (type == ServiceSourceType.GITHUB) {
            rejectManagedFields(details);
            canonicalizeRepository(details);
            if (text(details, START_COMMAND).isEmpty()) {
                details.put(START_COMMAND, StartCommandValidator.defaultFor(
                        details.get("runtime") == null ? "node" : text(details, "runtime")));
            }
        }
        validateImage(details);
        if (type == ServiceSourceType.DATABASE) {
            // Pinned now: apps keep reaching this database by the same host and schema name after any rename.
            details.put(ComposeGenerator.DB_NAME_KEY, ComposeGenerator.sanitizeDbIdentifier(serviceName));
            details.put(ComposeGenerator.HOST_NAME_KEY, ComposeGenerator.sanitizeName(serviceName));
        } else {
            sanitizeStartCommand(details);
        }
        return details;
    }

    /** What to store when a user edits the settings of an existing service. */
    static Map<String, Object> forUpdate(ServiceEntity service, Map<String, Object> submitted) {
        Map<String, Object> previous = of(service);
        Map<String, Object> details = new HashMap<>(previous);
        details.putAll(submitted);
        if (service.getSourceType() == ServiceSourceType.GITHUB) {
            rejectManagedFields(submitted);
            if (submitted.get(REPOSITORY) != null) canonicalizeRepository(details);
            if (repositoryChanged(previous, details)) {
                // A new repository needs its own authority check; the old verification never carries over.
                details.remove(CiBootstrapService.REPO_ACCESS_VERIFIED);
            }
        }
        if (service.getSourceType() == ServiceSourceType.DATABASE) {
            // Engine, port, host name and schema name are fixed after creation: the data on disk depends on them.
            for (String fixed : List.of(ComposeGenerator.DB_NAME_KEY, ComposeGenerator.HOST_NAME_KEY, "dbType", PORT)) {
                if (previous.get(fixed) != null) details.put(fixed, previous.get(fixed));
            }
            if (previous.get(PORT) == null && service.getContainerPort() != null) {
                details.put(PORT, service.getContainerPort());
            }
        }
        validateImage(details);
        sanitizeStartCommand(details);
        return details;
    }

    /** Freezes the names of a database made before they were pinned, so a rename cannot change them. */
    static void pinDatabaseNames(ServiceEntity service) {
        Map<String, Object> details = of(service);
        details.putIfAbsent(ComposeGenerator.DB_NAME_KEY, ComposeGenerator.databaseName(service));
        details.putIfAbsent(ComposeGenerator.HOST_NAME_KEY, ComposeGenerator.serviceHostName(service));
        service.setSourceDetails(details);
    }

    static boolean buildChanged(Map<String, Object> before, Map<String, Object> after) {
        return BUILD_KEYS.stream().anyMatch(key -> !text(before, key).equals(text(after, key)));
    }

    static boolean repositoryChanged(Map<String, Object> before, Map<String, Object> after) {
        return !text(before, REPOSITORY).equals(text(after, REPOSITORY));
    }

    static String repositoryOf(ServiceEntity service) {
        return text(of(service), REPOSITORY);
    }

    /**
     * The result of a build setup that ran outside the database transaction, laid over the settings as they are now:
     * what someone else changed in between (a new image tag, say) stays.
     */
    static Map<String, Object> withSetupResult(Map<String, Object> current, Map<String, Object> result) {
        Map<String, Object> merged = new HashMap<>(current);
        merged.keySet().removeIf(key -> key.startsWith("ci"));
        result.forEach((key, value) -> {
            if (key.startsWith("ci") || SETUP_KEYS.contains(key)) {
                merged.put(key, value);
            } else {
                merged.putIfAbsent(key, value);
            }
        });
        return merged;
    }

    /** A copy of the stored settings, never null. */
    static Map<String, Object> of(ServiceEntity service) {
        return service.getSourceDetails() == null ? new HashMap<>() : new HashMap<>(service.getSourceDetails());
    }

    private static void rejectManagedFields(Map<String, Object> submitted) {
        if (submitted.keySet().stream().anyMatch(key -> key.equals(IMAGE) || key.startsWith("ci"))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "GitHub image and CI status are managed by CloudBase");
        }
    }

    /** Stored as https://github.com/owner/repo, which is what webhook deliveries are matched against. */
    private static void canonicalizeRepository(Map<String, Object> details) {
        try {
            details.put(REPOSITORY, GitHubRepoClient.canonicalUrl(text(details, REPOSITORY)));
        } catch (GitHubOAuthException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Enter a GitHub repository like https://github.com/owner/repo");
        }
    }

    /**
     * Refuses image values that could not be written safely into the generated compose file, images the host would
     * pull from a private address, and ports no container can listen on.
     */
    private static void validateImage(Map<String, Object> details) {
        String image = text(details, IMAGE);
        if (!image.isEmpty()) {
            String problem = ComposeInputValidator.privateRegistryProblem(ComposeInputValidator.requireImage(image));
            if (problem != null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, problem);
            }
        }
        if (details.get(PORT) != null) {
            ComposeInputValidator.requireContainerPort(details.get(PORT));
        }
        String tag = text(details, "imageTag");
        if (!tag.isEmpty()) {
            ComposeInputValidator.requireImageTag(tag);
        }
    }

    private static void sanitizeStartCommand(Map<String, Object> details) {
        if (!details.containsKey(START_COMMAND)) return;
        String safe = StartCommandValidator.sanitizeForStorage(text(details, START_COMMAND));
        if (safe == null) {
            details.remove(START_COMMAND);
        } else {
            details.put(START_COMMAND, safe);
        }
    }

    private static String text(Map<String, Object> details, String key) {
        Object value = details.get(key);
        String text = value == null ? "" : String.valueOf(value).trim();
        return "null".equalsIgnoreCase(text) ? "" : text;
    }
}
