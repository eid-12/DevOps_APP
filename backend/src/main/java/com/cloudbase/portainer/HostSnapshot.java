package com.cloudbase.portainer;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/** The Docker host as Portainer last saw it. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record HostSnapshot(
        @JsonProperty("Id") Integer endpointId,
        @JsonProperty("Name") String name,
        @JsonProperty("Snapshots") List<Counts> snapshots
) {
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Counts(
            @JsonProperty("RunningContainerCount") int runningContainers,
            @JsonProperty("ContainerCount") int containers,
            @JsonProperty("HealthyContainerCount") int healthyContainers,
            @JsonProperty("UnhealthyContainerCount") int unhealthyContainers,
            @JsonProperty("StackCount") int stacks,
            @JsonProperty("ImageCount") int images,
            @JsonProperty("VolumeCount") int volumes,
            @JsonProperty("TotalCPU") Integer cpus,
            @JsonProperty("TotalMemory") Long memoryBytes,
            @JsonProperty("DockerVersion") String dockerVersion
    ) {
        static final Counts NONE = new Counts(0, 0, 0, 0, 0, 0, 0, null, null, null);
    }

    /** All zero until Portainer has taken its first snapshot. */
    public Counts latest() {
        return snapshots == null || snapshots.isEmpty() ? Counts.NONE : snapshots.get(0);
    }
}
