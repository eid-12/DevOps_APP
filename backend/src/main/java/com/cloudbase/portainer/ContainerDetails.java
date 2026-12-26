package com.cloudbase.portainer;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** What Docker's inspect says about one container, as far as CloudBase uses it. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ContainerDetails(
        @JsonProperty("Image") String imageId,
        @JsonProperty("State") State state,
        @JsonProperty("Config") Config config,
        @JsonProperty("NetworkSettings") NetworkSettings networkSettings,
        @JsonProperty("Mounts") List<Mount> mounts
) {
    public ContainerDetails {
        mounts = mounts == null ? List.of() : List.copyOf(mounts);
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record State(
            @JsonProperty("Status") String status,
            @JsonProperty("Running") boolean running,
            @JsonProperty("ExitCode") Integer exitCode,
            @JsonProperty("Error") String error
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Config(@JsonProperty("Labels") Map<String, String> labels) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record NetworkSettings(@JsonProperty("Networks") Map<String, Network> networks) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Network(@JsonProperty("IPAddress") String ipAddress) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Mount(@JsonProperty("Type") String type, @JsonProperty("Name") String name) {
    }

    public boolean isRunning() {
        return state != null && state.running();
    }

    /** Docker's word for it: running, exited, restarting… or unknown. */
    public String status() {
        return state == null || state.status() == null ? "unknown" : state.status();
    }

    /** Why it ended, for example "exit=1, no such file"; empty when Docker does not say. */
    public String exitDetail() {
        if (state == null) {
            return "";
        }
        return Stream.of(state.exitCode() == null ? "" : "exit=" + state.exitCode(), state.error() == null ? "" : state.error())
                .filter(part -> !part.isBlank())
                .collect(Collectors.joining(", "));
    }

    /** Null when the container does not carry the label. */
    public String label(String key) {
        return config == null || config.labels() == null ? null : config.labels().get(key);
    }

    /** Its address on one network, or null when it is not on it. */
    public String addressOn(String network) {
        if (networkSettings == null || networkSettings.networks() == null) {
            return null;
        }
        Network joined = networkSettings.networks().get(network);
        return joined == null ? null : joined.ipAddress();
    }
}
