package com.cloudbase.portainer;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;
import java.util.Map;

/** A Docker network and the containers on it. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record DockerNetwork(
        @JsonProperty("Id") String id,
        @JsonProperty("Name") String name,
        @JsonProperty("IPAM") Ipam ipam,
        @JsonProperty("Containers") Map<String, Member> containers
) {
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Ipam(@JsonProperty("Config") List<Range> config) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Range(@JsonProperty("Subnet") String subnet) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Member(@JsonProperty("Name") String name) {
    }

    /** Names of the containers on it. */
    public List<String> members() {
        return containers == null ? List.of() : containers.values().stream().map(Member::name).toList();
    }

    /** Its first address range, or null when Docker assigned none. */
    public String subnet() {
        return ipam == null || ipam.config() == null || ipam.config().isEmpty() ? null : ipam.config().get(0).subnet();
    }
}
