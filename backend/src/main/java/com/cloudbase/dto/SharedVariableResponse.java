package com.cloudbase.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;
import java.util.Map;

/** A variable a project shares with the services it lists. */
public record SharedVariableResponse(
        String id,
        String key,
        String value,
        @JsonProperty("isSecret") boolean isSecret,
        List<String> serviceIds,
        String updatedAt
) {
    /** From the form it is stored in on the project. */
    public static SharedVariableResponse from(Map<String, Object> stored) {
        List<String> services = stored.get("serviceIds") instanceof List<?> ids
                ? ids.stream().map(String::valueOf).toList() : List.of();
        return new SharedVariableResponse(text(stored, "id"), text(stored, "key"), text(stored, "value"),
                Boolean.TRUE.equals(stored.get("isSecret")), services, text(stored, "updatedAt"));
    }

    private static String text(Map<String, Object> stored, String field) {
        Object value = stored.get(field);
        return value == null ? null : String.valueOf(value);
    }
}
