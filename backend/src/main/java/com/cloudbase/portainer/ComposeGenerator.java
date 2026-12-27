package com.cloudbase.portainer;

import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.model.DatabaseType;
import com.cloudbase.model.ServiceSourceType;
import com.cloudbase.service.ComposeInputValidator;
import com.cloudbase.service.PlatformSettingsService;
import com.cloudbase.service.StartCommandValidator;
import com.cloudbase.service.VolumeMountValidator;
import org.springframework.beans.factory.annotation.Value;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.Yaml;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Generates Docker Compose YAML for Portainer stacks.
 * Uses a shared external network so Nginx Proxy Manager can reach containers by name.
 * Every stack includes a scoped Watchtower sidecar + persistent bind volumes.
 */
@Component
public class ComposeGenerator {

    private final PlatformSettingsService settings;
    private final boolean watchtowerEnabled;

    public ComposeGenerator(
            PlatformSettingsService settings,
            @Value("${cloudbase.watchtower.enabled:true}") boolean watchtowerEnabled
    ) {
        this.settings = settings;
        this.watchtowerEnabled = watchtowerEnabled;
    }

    private String volumeRoot() {
        String root = settings.get(PlatformSettingsService.VOLUME_ROOT);
        return StringUtils.hasText(root) ? root : "/var/lib/cloudbase/users";
    }

    private String dockerHubNamespace() {
        String ns = settings.get(PlatformSettingsService.DOCKERHUB_NAMESPACE);
        return StringUtils.hasText(ns) ? ns : "cloudbase";
    }

    public String generateCompose(ServiceEntity service, String userId) {
        return generateCompose(service, userId, null);
    }

    public String generateCompose(ServiceEntity service, String userId, String imageTagOverride) {
        // Never emit a 0/negative limit: Docker would read it as "unlimited".
        ComposeInputValidator.requireResourceLimits(
                service.getQuotaMemoryMb(), service.getQuotaCpuMilli(), Math.max(0, service.getQuotaStorageGb()));
        return switch (service.getSourceType()) {
            case GITHUB, DOCKER -> appServiceCompose(service, userId, appImage(service, imageTagOverride));
            case DATABASE -> generateDatabaseCompose(service, userId);
        };
    }

    /** Portainer stack env array: [{name, value}, ...] - secrets + app vars + DB passwords. */
    public List<Map<String, String>> buildPortainerEnv(ServiceEntity service, Map<String, String> extras) {
        Map<String, String> merged = new LinkedHashMap<>();
        if (service.getEnvVars() != null) {
            service.getEnvVars().forEach((k, v) -> {
                if (k != null && !k.isBlank()) {
                    merged.put(k, stringify(v));
                }
            });
        }
        if (extras != null) {
            merged.putAll(extras);
        }
        List<Map<String, String>> env = new ArrayList<>();
        merged.forEach((k, v) -> env.add(Map.of("name", k, "value", v == null ? "" : v)));
        return env;
    }

    public String resolveContainerName(ServiceEntity service) {
        if (service.getContainerName() != null && !service.getContainerName().isBlank()) {
            return service.getContainerName();
        }
        return "cb-" + service.getId();
    }

    /** Watchtower sidecar name - always tied to service id. */
    public String resolveWatchtowerContainerName(ServiceEntity service) {
        return "cb-wt-" + service.getId();
    }

    /**
     * Host bind-mount path for this service's data.
     * Pattern: {volumeRoot}/{ownerUserId}/{projectId}/{serviceId}
     */
    public String resolveVolumeHostPath(String ownerUserId, ServiceEntity service) {
        String userId = ownerUserId != null ? ownerUserId : "unknown";
        String projectId = service.getProject() != null ? service.getProject().getId() : "unknown";
        return resolveVolumePath(userId, projectId, service.getId());
    }

    /** Host folder of a service's backups. Its first part is no user id, so no service's own folder can be there. */
    public String resolveBackupHostPath(ServiceEntity service) {
        return volumeRoot() + "/.backups/" + service.getProject().getOwnerId() + "/" + service.getId();
    }

    /** Host folder for all service volumes under a project: {volumeRoot}/{owner}/{projectId} */
    public String resolveProjectVolumeHostPath(String ownerUserId, String projectId) {
        String userId = ownerUserId != null ? ownerUserId : "unknown";
        String pid = projectId != null ? projectId : "unknown";
        return volumeRoot() + "/" + userId + "/" + pid;
    }

    public String projectNetworkName(String projectId) {
        return "project-" + projectId;
    }

    public int resolveContainerPort(ServiceEntity service) {
        if (service.getContainerPort() != null && service.getContainerPort() > 0) {
            return service.getContainerPort();
        }
        if (service.getSourceType() == ServiceSourceType.DATABASE) {
            Map<String, Object> src = service.getSourceDetails();
            String dbTypeStr = String.valueOf(src != null ? src.getOrDefault("dbType", "POSTGRESQL") : "POSTGRESQL");
            return switch (DatabaseType.valueOf(dbTypeStr)) {
                case POSTGRESQL -> 5432;
                case MYSQL -> 3306;
                case REDIS -> 6379;
                case MONGODB -> 27017;
            };
        }
        Map<String, Object> src = service.getSourceDetails();
        if (src != null && src.get("containerPort") instanceof Number n) {
            return n.intValue();
        }
        return 8080;
    }

    /** The image an app runs: its own, or a default named after it, at the given or the stored tag. */
    public String appImage(ServiceEntity service, String imageTagOverride) {
        Map<String, Object> src = service.getSourceDetails() != null ? service.getSourceDetails() : Map.of();
        String fallback = service.getSourceType() == ServiceSourceType.GITHUB
                ? dockerHubNamespace() + "/" + sanitizeName(service.getName()) : "nginx";
        String tag = imageTagOverride != null && !imageTagOverride.isBlank()
                ? imageTagOverride
                : String.valueOf(src.getOrDefault("imageTag", "latest"));
        return imageReference(String.valueOf(src.getOrDefault("imageName", fallback)), tag);
    }

    /** Where an app's persistent files are, as Docker's host:container pair. */
    private String appVolume(ServiceEntity service, String userId) {
        String mountPath = (service.getVolumeMountPath() != null && !service.getVolumeMountPath().isBlank())
                ? VolumeMountValidator.normalizeAndValidate(service.getVolumeMountPath())
                : "/data";
        return resolveVolumePath(userId, service.getProject().getId(), service.getId()) + ":" + mountPath;
    }

    /** Name of the container that serves an app for the moment its own one is replaced. */
    public String standInName(ServiceEntity service) {
        return resolveContainerName(service) + "-next";
    }

    /**
     * The same container {@link #generateCompose} describes, as a request to Docker itself: same image, command,
     * variables, files, limits and restrictions. Like every tenant container it never starts by itself.
     *
     * @param env the resolved stack variables, as {@link #buildPortainerEnv} returns them
     */
    public Map<String, Object> standIn(ServiceEntity service, String imageTagOverride, List<Map<String, String>> env) {
        ComposeInputValidator.requireResourceLimits(
                service.getQuotaMemoryMb(), service.getQuotaCpuMilli(), Math.max(0, service.getQuotaStorageGb()));
        Set<String> own = envReferences(service).keySet();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("Image", appImage(service, imageTagOverride));
        List<String> command = startCommand(service);
        if (!command.isEmpty()) {
            body.put("Cmd", command);
        }
        body.put("Env", env.stream().filter(v -> own.contains(v.get("name")))
                .map(v -> v.get("name") + "=" + v.get("value")).toList());
        body.put("Labels", Map.of("cloudbase.role", "stand-in"));
        body.put("HostConfig", Map.of(
                "NetworkMode", projectNetworkName(service.getProject().getId()),
                "Binds", List.of(appVolume(service, service.getProject().getOwnerId())),
                "RestartPolicy", Map.of("Name", TENANT_RESTART),
                "SecurityOpt", List.of("no-new-privileges:true"),
                "CapDrop", TENANT_CAP_DROP,
                "Memory", service.getQuotaMemoryMb() * 1024L * 1024,
                "NanoCpus", service.getQuotaCpuMilli() * 1_000_000L,
                "PidsLimit", Long.parseLong(PIDS_LIMIT)));
        return body;
    }

    private String appServiceCompose(ServiceEntity service, String userId, String image) {
        Map<String, Object> app = new LinkedHashMap<>();
        app.put("image", image);
        app.put("container_name", resolveContainerName(service));
        app.put("restart", TENANT_RESTART);
        // Private GHCR images are pulled beforehand with the owner's credential; compose must not re-pull
        // anonymously (it would fail), and Watchtower has no credential either. Updates come from the webhook.
        boolean ownerPulled = service.getSourceType() == ServiceSourceType.GITHUB && image.startsWith("ghcr.io/");
        app.put("pull_policy", ownerPulled ? "missing" : "always");
        List<String> command = startCommand(service);
        if (!command.isEmpty()) {
            app.put("command", command);
        }
        app.put("labels", watchtowerLabels(!ownerPulled, watchtowerScope(service)));
        app.put("deploy", limits(service));
        Map<String, Object> env = envReferences(service);
        if (!env.isEmpty()) {
            app.put("environment", env);
        }
        // Always persist data so a restart / Watchtower recreate keeps files.
        app.put("volumes", List.of(appVolume(service, userId)));
        app.put("security_opt", List.of("no-new-privileges:true"));
        app.put("cap_drop", TENANT_CAP_DROP);
        app.put("networks", List.of(projectNetworkName(service.getProject().getId())));
        return stack(serviceHostName(service), app, service);
    }

    private String generateDatabaseCompose(ServiceEntity service, String userId) {
        Map<String, Object> src = service.getSourceDetails() != null ? service.getSourceDetails() : Map.of();
        String dbTypeStr = String.valueOf(src.getOrDefault("dbType", "POSTGRESQL"));
        DatabaseType dbType = DatabaseType.valueOf(dbTypeStr);
        String volumePath = resolveVolumePath(userId, service.getProject().getId(), service.getId());
        String dbName = databaseName(service);
        // Passwords are ${...} references; Portainer's stack env supplies the generated values.
        return switch (dbType) {
            case POSTGRESQL -> databaseBlock(service, volumePath, databaseImage(dbType), orderedMap(
                    "POSTGRES_DB", dbName,
                    "POSTGRES_USER", "cbuser",
                    "POSTGRES_PASSWORD", "${DB_PASSWORD}"
            ), "/var/lib/postgresql/data", null);
            case MYSQL -> databaseBlock(service, volumePath, databaseImage(dbType), orderedMap(
                    "MYSQL_DATABASE", dbName,
                    "MYSQL_USER", "cbuser",
                    "MYSQL_PASSWORD", "${DB_PASSWORD}",
                    "MYSQL_ROOT_PASSWORD", "${DB_ROOT_PASSWORD}"
            ), "/var/lib/mysql", null);
            case REDIS -> databaseBlock(service, volumePath, databaseImage(dbType),
                    // Redis does not read it; the terminal's redis-cli does.
                    orderedMap("REDIS_PASSWORD", "${REDIS_PASSWORD}"),
                    "/data", "redis-server --requirepass ${REDIS_PASSWORD}");
            case MONGODB -> databaseBlock(service, volumePath, databaseImage(dbType), orderedMap(
                    "MONGO_INITDB_ROOT_USERNAME", "cbuser",
                    "MONGO_INITDB_ROOT_PASSWORD", "${MONGO_PASSWORD}"
            ), "/data/db", null);
        };
    }

    /** The image CloudBase runs an engine with; its tools match the server, so backups are made with it too. */
    public static String databaseImage(DatabaseType type) {
        return switch (type) {
            case POSTGRESQL -> "postgres:16-alpine";
            case MYSQL -> "mysql:8.0";
            case REDIS -> "redis:7-alpine";
            case MONGODB -> "mongo:7";
        };
    }

    private String databaseBlock(
            ServiceEntity service,
            String volumePath,
            String image,
            Map<String, Object> env,
            String dataPath,
            String command
    ) {
        Map<String, Object> db = new LinkedHashMap<>();
        db.put("image", image);
        db.put("container_name", resolveContainerName(service));
        db.put("restart", TENANT_RESTART);
        // Never auto-upgrade DB engines via Watchtower (data/compat risk).
        db.put("labels", watchtowerLabels(false, watchtowerScope(service)));
        if (command != null) {
            db.put("command", command);
        }
        if (!env.isEmpty()) {
            db.put("environment", env);
        }
        db.put("volumes", List.of(volumePath + ":" + dataPath));
        db.put("security_opt", List.of("no-new-privileges:true"));
        db.put("cap_drop", TENANT_CAP_DROP);
        db.put("deploy", limits(service));
        // Databases are reached only by apps in the same project.
        db.put("networks", List.of(projectNetworkName(service.getProject().getId())));
        // Still ship Watchtower so stopped app siblings in same scope can revive;
        // DB itself stays disabled via enable=false.
        return stack(serviceHostName(service), db, service);
    }

    /** One stack: the service, the optional Watchtower sidecar, and the network definitions. */
    private String stack(String serviceKey, Map<String, Object> serviceDef, ServiceEntity service) {
        Map<String, Object> services = new LinkedHashMap<>();
        services.put(serviceKey, serviceDef);
        if (watchtowerEnabled) {
            services.put("watchtower", watchtower(service));
        }
        Map<String, Object> networks = new LinkedHashMap<>();
        // One network per project, shared by that project's stacks and created by the platform before deploy
        // (a stack-local network would be prefixed per stack, splitting an app from its database).
        String projectNetwork = projectNetworkName(service.getProject().getId());
        Map<String, Object> external = new LinkedHashMap<>();
        external.put("external", true);
        external.put("name", projectNetwork);
        networks.put(projectNetwork, external);
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("services", services);
        root.put("networks", networks);
        return toYaml(root);
    }

    /**
     * Sidecar: polls for new images and can revive stopped containers in this stack's scope.
     */
    private Map<String, Object> watchtower(ServiceEntity service) {
        Map<String, Object> wt = new LinkedHashMap<>();
        // nickfedor fork: containrrr 1.7.1 speaks Docker API 1.25; modern engines require >= 1.40
        // Pinned by digest (nickfedor/watchtower 1.21.0): this sidecar holds the Docker socket, so a re-pushed tag
        // would hand the host to whoever pushed it. Change only by updating the digest deliberately.
        wt.put("image", WATCHTOWER_IMAGE);
        wt.put("container_name", resolveWatchtowerContainerName(service));
        wt.put("restart", "unless-stopped");
        wt.put("volumes", List.of("/var/run/docker.sock:/var/run/docker.sock"));
        wt.put("environment", orderedMap(
                "WATCHTOWER_LABEL_ENABLE", "true",
                "WATCHTOWER_SCOPE", watchtowerScope(service),
                "WATCHTOWER_CLEANUP", "true",
                // Never start a stopped (e.g. quarantined) tenant container; only the API does, after isolation checks.
                "WATCHTOWER_INCLUDE_STOPPED", "false",
                "WATCHTOWER_REVIVE_STOPPED", "false",
                "WATCHTOWER_POLL_INTERVAL", "300",
                "DOCKER_API_VERSION", "1.44"
        ));
        wt.put("labels", orderedMap("com.centurylinklabs.watchtower.enable", "false"));
        // It only talks to the Docker socket, which root opens as the socket's owner: it needs no capability, and
        // none is left for code that got into the one tenant-stack container holding that socket.
        wt.put("security_opt", List.of("no-new-privileges:true"));
        wt.put("cap_drop", List.of("ALL"));
        wt.put("deploy", limits("64M", "0.10"));
        // Docker socket only - no app network required
        return wt;
    }

    private static Map<String, Object> watchtowerLabels(boolean enable, String scope) {
        return orderedMap(
                "com.centurylinklabs.watchtower.enable", enable ? "true" : "false",
                "com.centurylinklabs.watchtower.scope", scope
        );
    }

    /**
     * Docker never starts tenant containers by itself, not even after a crash: a killed daemon counts as a failure,
     * so "on-failure" would start them with the daemon, before isolation is proven. TenantIsolationGuard starts
     * services that should be running (after a crash or a daemon/host restart) once isolation is proven.
     */
    static final String TENANT_RESTART = "no";

    static final String WATCHTOWER_IMAGE =
            "nickfedor/watchtower@sha256:d76a95a54ab636968f77cb1780fb597b3e28511b535a86e3af212a290ef4d743";

    /**
     * Default Docker capabilities no tenant workload needs. NET_RAW forges packets (ARP/DNS spoofing on the project
     * network) and opens the raw sockets many kernel exploits start from; MKNOD creates device nodes; AUDIT_WRITE
     * writes to the host's kernel audit log. The rest of the default set stays, so stock images (nginx, postgres,
     * mysql, redis, mongo) can still switch to their own users and take ownership of their data directories.
     */
    static final List<String> TENANT_CAP_DROP = List.of("NET_RAW", "MKNOD", "AUDIT_WRITE");

    /** Caps process count so one tenant cannot fork-bomb the shared host. */
    static final String PIDS_LIMIT = "512";

    /** What the plan reserved for it: a busy app or database cannot take the host's memory or CPU from the others. */
    private static Map<String, Object> limits(ServiceEntity service) {
        return limits(service.getQuotaMemoryMb() + "M", String.valueOf(service.getQuotaCpuMilli() / 1000.0));
    }

    private static Map<String, Object> limits(String memory, String cpus) {
        return Map.of("resources", Map.of("limits", orderedMap("memory", memory, "cpus", cpus, "pids", PIDS_LIMIT)));
    }

    private static String watchtowerScope(ServiceEntity service) {
        return "cb-" + service.getId();
    }

    /**
     * Override image CMD with a validated exec-form start command (no shell).
     */
    private static List<String> startCommand(ServiceEntity service) {
        Map<String, Object> src = service.getSourceDetails() != null ? service.getSourceDetails() : Map.of();
        Object raw = src.get("startCommand");
        if (raw == null) {
            return List.of();
        }
        var validated = StartCommandValidator.validateOrNull(String.valueOf(raw));
        return validated == null ? List.of() : validated.argv();
    }

    /** Validated {@code name:tag}, or the name as given when it already carries a tag or digest. */
    static String imageReference(String imageName, String tag) {
        String name = ComposeInputValidator.requireImage(imageName.trim());
        boolean hasTagOrDigest = name.contains("@") || name.lastIndexOf(':') > name.lastIndexOf('/');
        return hasTagOrDigest ? name : name + ":" + ComposeInputValidator.requireImageTag(tag.trim());
    }

    /**
     * Reference env keys as ${KEY} so Portainer stack env supplies values at deploy time.
     * Concrete values are not baked into YAML (safer for secrets / redeploys).
     */
    private static Map<String, Object> envReferences(ServiceEntity service) {
        Map<String, Object> env = new LinkedHashMap<>();
        if (service.getEnvVars() != null) {
            service.getEnvVars().keySet().stream().sorted().forEach(key ->
                    env.put(ComposeInputValidator.requireEnvKey(key), "${" + key + "}"));
        }
        return env;
    }

    private static Map<String, Object> orderedMap(String... keyValues) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            m.put(keyValues[i], keyValues[i + 1]);
        }
        return m;
    }

    /** All compose text goes through the YAML serializer, which quotes/escapes every value it emits. */
    private static String toYaml(Map<String, Object> root) {
        DumperOptions options = new DumperOptions();
        options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
        options.setIndent(2);
        options.setIndicatorIndent(2);
        options.setIndentWithIndicator(true);
        options.setSplitLines(false);
        return new Yaml(options).dump(root);
    }

    private String resolveVolumePath(String userId, String projectId, String serviceId) {
        return volumeRoot() + "/" + userId + "/" + projectId + "/" + serviceId;
    }

    /** Keys in a database service's sourceDetails that pin its address and schema name at creation. */
    public static final String DB_NAME_KEY = "dbName";
    public static final String HOST_NAME_KEY = "hostName";
    private static final Pattern DB_NAME = Pattern.compile("^[a-z_][a-z0-9_]{0,62}$");
    private static final Pattern HOST_NAME = Pattern.compile("^[a-z0-9][a-z0-9-]{0,62}$");

    /**
     * The name other services in the project use to reach this one (the compose service key). Databases keep the
     * name they were created with, so renaming one never breaks the apps that connect to it.
     */
    public static String serviceHostName(ServiceEntity service) {
        Object pinned = service.getSourceDetails() == null ? null : service.getSourceDetails().get(HOST_NAME_KEY);
        if (service.getSourceType() == ServiceSourceType.DATABASE && pinned != null
                && HOST_NAME.matcher(String.valueOf(pinned)).matches()) {
            return String.valueOf(pinned);
        }
        return sanitizeName(service.getName());
    }

    /** Database (schema) name created inside a PostgreSQL/MySQL container, pinned at creation like the host name. */
    public static String databaseName(ServiceEntity service) {
        Object pinned = service.getSourceDetails() == null ? null : service.getSourceDetails().get(DB_NAME_KEY);
        if (pinned != null && DB_NAME.matcher(String.valueOf(pinned)).matches()) {
            return String.valueOf(pinned);
        }
        return sanitizeDbIdentifier(service.getName());
    }

    /** Compose service key / container-friendly slug (hyphens ok). */
    public static String sanitizeName(String name) {
        return name.toLowerCase().replaceAll("[^a-z0-9-]", "-");
    }

    /** Names a database server uses itself. A schema called "mysql", say, would put the customer's tables among its own. */
    private static final Set<String> SYSTEM_DATABASES = Set.of("mysql", "sys", "information_schema", "performance_schema",
            "template0", "template1", "admin", "config", "local");

    public static boolean isSystemDatabase(String name) {
        return SYSTEM_DATABASES.contains(name);
    }

    /** The database name of a new service. Existing ones keep theirs: their data is stored under it. */
    public static String newDatabaseName(String serviceName) {
        String name = sanitizeDbIdentifier(serviceName);
        return isSystemDatabase(name) ? name + "_db" : name;
    }

    /** MySQL/Postgres DB names cannot contain hyphens. */
    public static String sanitizeDbIdentifier(String name) {
        String s = name.toLowerCase().replaceAll("[^a-z0-9_]", "_").replaceAll("_+", "_");
        if (s.isBlank()) {
            return "appdb";
        }
        if (Character.isDigit(s.charAt(0))) {
            s = "db_" + s;
        }
        return s.length() > 63 ? s.substring(0, 63) : s;
    }

    private static String stringify(Object v) {
        if (v == null) return "";
        if (v instanceof Map<?, ?> m && m.containsKey("value")) {
            return String.valueOf(m.get("value"));
        }
        return String.valueOf(v);
    }
}
