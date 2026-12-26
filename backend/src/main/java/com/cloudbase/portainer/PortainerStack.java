package com.cloudbase.portainer;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;

/** A Compose stack as Portainer lists it. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record PortainerStack(
        @JsonProperty("Id") Integer id,
        @JsonProperty("Name") String name,
        @JsonProperty("EndpointId") Integer endpointId,
        @JsonProperty("CreationDate") Long createdSeconds
) {
    /** Null when Portainer did not say. */
    public Instant created() {
        return createdSeconds == null ? null : Instant.ofEpochSecond(createdSeconds);
    }
}
