package com.cloudbase.service.deploy;

import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.portainer.ComposeGenerator;
import com.cloudbase.model.DatabaseType;
import com.cloudbase.repository.ServiceRepository;
import com.cloudbase.service.support.EnvVars;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Works out the environment a container starts with: own variables, project shared ones, references, passwords. */
@Component
public class ServiceVariableResolver {

    /** {@code ${{Project.KEY}}} or {@code ${{service-name.KEY}}}, as offered by the Variables tab's reference picker. */
    private static final Pattern REFERENCE = Pattern.compile(
            "\\$\\{\\{\\s*([^.{}]+?)\\s*\\.\\s*([A-Za-z_][A-Za-z0-9_]*)\\s*}}");

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final char[] PASSWORD_CHARS =
            "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789".toCharArray();

    private final ServiceRepository services;

    public ServiceVariableResolver(ServiceRepository services) {
        this.services = services;
    }

    /** The container's variables and the references that named nothing (left as written). */
    public record Resolved(List<Map<String, String>> env, List<String> unresolved) {
    }

    /** Gives a database the passwords it does not have yet. Changes the entity; the caller saves it. */
    public void ensureDatabaseSecrets(ServiceEntity service) {
        Map<String, Object> env = copyOf(service.getEnvVars());
        for (String key : databaseSecrets(service)) {
            if (EnvVars.plainValue(env.get(key)).isBlank()) {
                env.put(key, Map.of("value", generatePassword(), "isSecret", true));
            }
        }
        service.setEnvVars(env);
    }

    /** The passwords the compose file of its engine asks for. */
    private static List<String> databaseSecrets(ServiceEntity service) {
        Map<String, Object> details = service.getSourceDetails() == null ? Map.of() : service.getSourceDetails();
        return switch (DatabaseType.valueOf(String.valueOf(details.getOrDefault("dbType", "POSTGRESQL")))) {
            case POSTGRESQL -> List.of("DB_PASSWORD");
            case MYSQL -> List.of("DB_PASSWORD", "DB_ROOT_PASSWORD");
            case REDIS -> List.of("REDIS_PASSWORD");
            case MONGODB -> List.of("MONGO_PASSWORD");
        };
    }

    /**
     * Copies the project's shared variables into this service (the compose file references every service variable),
     * marked as shared copies so they stay in step with the project on every deploy:
     * <ul>
     *   <li>a shared variable removed from the project or unassigned from this service disappears from it;</li>
     *   <li>a changed value is picked up;</li>
     *   <li>a variable the service defines itself with the same key wins over the shared one.</li>
     * </ul>
     * Copies made before the marker existed are adopted when their value still equals the shared value.
     * Changes the entity; the caller saves it.
     */
    public void mergeSharedVariables(ServiceEntity service) {
        Map<String, Object> env = copyOf(service.getEnvVars());
        Map<String, Map<String, Object>> assigned = sharedVariablesFor(service);

        boolean changed = env.entrySet().removeIf(e ->
                EnvVars.isSharedCopy(e.getValue()) && !assigned.containsKey(e.getKey()));
        for (Map.Entry<String, Map<String, Object>> shared : assigned.entrySet()) {
            Object existing = env.get(shared.getKey());
            String value = EnvVars.plainValue(shared.getValue());
            boolean ownValue = existing != null && !EnvVars.isSharedCopy(existing)
                    && !value.equals(EnvVars.plainValue(existing));
            if (ownValue) {
                continue; // the service's own variable overrides the project-wide one
            }
            Map<String, Object> copy = EnvVars.sharedCopy(value, Boolean.TRUE.equals(shared.getValue().get("isSecret")));
            if (!copy.equals(existing)) {
                env.put(shared.getKey(), copy);
                changed = true;
            }
        }
        if (changed) {
            service.setEnvVars(env);
        }
    }

    private static Map<String, Map<String, Object>> sharedVariablesFor(ServiceEntity service) {
        Map<String, Map<String, Object>> assigned = new LinkedHashMap<>();
        for (Map<String, Object> variable : projectVariables(service)) {
            if (!(variable.get("serviceIds") instanceof List<?> ids)
                    || ids.stream().noneMatch(id -> service.getId().equals(String.valueOf(id)))) {
                continue;
            }
            String key = String.valueOf(variable.getOrDefault("key", "")).trim();
            if (!key.isBlank()) assigned.put(key, variable);
        }
        return assigned;
    }

    /**
     * Replaces variable references with values from the same project only: a shared variable, or a variable of
     * another service (for example a database's generated DB_PASSWORD). One pass, no nesting, so a value can never
     * pull in more than it names.
     */
    public Resolved resolveReferences(ServiceEntity service, List<Map<String, String>> env) {
        if (env.stream().noneMatch(e -> hasReference(e.get("value")))) {
            return new Resolved(env, List.of());
        }
        Map<String, String> projectVars = new HashMap<>();
        projectVariables(service).forEach(v -> {
            if (v.get("key") != null) projectVars.put(String.valueOf(v.get("key")).trim(), EnvVars.plainValue(v));
        });
        Map<String, Map<String, String>> serviceVars = siblingVariables(service);

        List<String> unresolved = new ArrayList<>();
        List<Map<String, String>> out = new ArrayList<>(env.size());
        for (Map<String, String> entry : env) {
            if (!hasReference(entry.get("value"))) {
                out.add(entry);
                continue;
            }
            Matcher m = REFERENCE.matcher(entry.get("value"));
            String value = m.replaceAll(match -> {
                String scope = match.group(1).trim();
                String found = "project".equalsIgnoreCase(scope)
                        ? projectVars.get(match.group(2))
                        : serviceVars.getOrDefault(scope.toLowerCase(Locale.ROOT), Map.of()).get(match.group(2));
                if (found == null) {
                    unresolved.add(entry.get("name") + " → " + match.group());
                    found = match.group();
                }
                return Matcher.quoteReplacement(found);
            });
            out.add(Map.of("name", entry.get("name"), "value", value));
        }
        return new Resolved(out, unresolved);
    }

    /**
     * Variables of the project's other services, reachable by display name (what the reference picker inserts) and by
     * host name, which stays the same when a database is renamed. Host names go last, so a display name never
     * shadows one.
     */
    private Map<String, Map<String, String>> siblingVariables(ServiceEntity service) {
        Map<String, Map<String, String>> byName = new HashMap<>();
        Map<String, Map<String, String>> byHost = new HashMap<>();
        if (service.getProject() == null) {
            return byName;
        }
        for (ServiceEntity other : services.findByProject_Id(service.getProject().getId())) {
            if (other.getId().equals(service.getId()) || other.getEnvVars() == null) continue;
            Map<String, String> vars = new HashMap<>();
            other.getEnvVars().forEach((key, value) -> vars.put(key, EnvVars.plainValue(value)));
            byName.put(other.getName().trim().toLowerCase(Locale.ROOT), vars);
            byHost.put(ComposeGenerator.serviceHostName(other), vars);
        }
        byName.putAll(byHost);
        return byName;
    }

    private static List<Map<String, Object>> projectVariables(ServiceEntity service) {
        List<Map<String, Object>> shared = service.getProject() == null ? null : service.getProject().getSharedVariables();
        return shared == null ? List.of() : shared.stream().filter(Objects::nonNull).toList();
    }

    private static boolean hasReference(String value) {
        return value != null && value.contains("${{");
    }

    private static Map<String, Object> copyOf(Map<String, Object> env) {
        return env == null ? new LinkedHashMap<>() : new LinkedHashMap<>(env);
    }

    /** 32 characters from a 57-letter alphabet (~186 bits); URL- and shell-safe, so connection strings never break. */
    static String generatePassword() {
        char[] out = new char[32];
        for (int i = 0; i < out.length; i++) out[i] = PASSWORD_CHARS[RANDOM.nextInt(PASSWORD_CHARS.length)];
        return new String(out);
    }
}
