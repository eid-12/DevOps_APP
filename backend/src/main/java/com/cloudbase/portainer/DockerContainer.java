package com.cloudbase.portainer;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** One line of the Docker host's container list. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record DockerContainer(
        @JsonProperty("Id") String id,
        @JsonProperty("Names") List<String> names,
        @JsonProperty("ImageID") String imageId,
        @JsonProperty("State") String state,
        @JsonProperty("Created") Long createdSeconds,
        @JsonProperty("Labels") Map<String, String> labels
) {
    public DockerContainer {
        names = names == null ? List.of() : List.copyOf(names);
        labels = labels == null ? Map.of() : labels;
    }

    /** The first name without Docker's leading slash; empty when there is none. */
    public String name() {
        return names.isEmpty() ? "" : withoutSlash(names.get(0));
    }

    public boolean isNamed(String wanted) {
        return names.stream().anyMatch(name -> withoutSlash(name).equalsIgnoreCase(wanted));
    }

    public boolean isRunning() {
        return "running".equalsIgnoreCase(state);
    }

    /** Null when the host did not say. */
    public Instant created() {
        return createdSeconds == null ? null : Instant.ofEpochSecond(createdSeconds);
    }

    static String withoutSlash(String name) {
        return name.startsWith("/") ? name.substring(1) : name;
    }
}
