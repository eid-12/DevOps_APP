package com.cloudbase.service.support;

import com.cloudbase.dto.ProjectDtos;
import com.cloudbase.model.EnvironmentVariable;
import com.cloudbase.service.ComposeInputValidator;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The stored shape of a service's variables: key -> {value, isSecret[, fromShared]}. */
public final class EnvVars {

    /** Marks a variable that is a copy of a project shared variable (and not the service's own). */
    private static final String SHARED_MARKER = "fromShared";

    private EnvVars() {
    }

    /** Validated map of what a user submitted. */
    public static Map<String, Object> fromRequest(List<EnvironmentVariable> submitted) {
        Map<String, Object> env = new LinkedHashMap<>();
        if (submitted == null) return env;
        for (EnvironmentVariable variable : submitted) {
            if (variable == null || variable.key() == null || variable.key().isBlank()) continue;
            String value = variable.value() == null ? "" : variable.value();
            if (value.length() > ProjectDtos.MAX_ENV_VALUE) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Environment variable values are limited to 32 KB");
            }
            env.put(ComposeInputValidator.requireEnvKey(variable.key().trim()),
                    Map.of("value", value, "isSecret", variable.isSecret()));
        }
        return env;
    }

    /** What to store when {@code next} replaces {@code previous}: a shared copy saved back unchanged stays shared. */
    public static Map<String, Object> keepSharedCopies(Map<String, Object> previous, Map<String, Object> next) {
        Map<String, Object> out = new LinkedHashMap<>(next);
        out.replaceAll((key, value) -> {
            Object old = previous == null ? null : previous.get(key);
            return isSharedCopy(old) && plainValue(old).equals(plainValue(value))
                    ? sharedCopy(plainValue(value), isSecret(value))
                    : value;
        });
        return out;
    }

    public static Map<String, Object> sharedCopy(String value, boolean isSecret) {
        Map<String, Object> copy = new LinkedHashMap<>();
        copy.put("value", value);
        copy.put("isSecret", isSecret);
        copy.put(SHARED_MARKER, true);
        return copy;
    }

    public static boolean isSharedCopy(Object stored) {
        return stored instanceof Map<?, ?> m && Boolean.TRUE.equals(m.get(SHARED_MARKER));
    }

    /** The value itself, whatever shape it was stored in; empty when there is none. */
    public static String plainValue(Object stored) {
        Object value = stored instanceof Map<?, ?> m ? m.get("value") : stored;
        return value == null ? "" : String.valueOf(value);
    }

    private static boolean isSecret(Object stored) {
        return stored instanceof Map<?, ?> m && Boolean.TRUE.equals(m.get("isSecret"));
    }
}
