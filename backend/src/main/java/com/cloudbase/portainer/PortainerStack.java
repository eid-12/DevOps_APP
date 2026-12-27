package com.cloudbase.portainer;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.util.List;

/** A Compose stack as Portainer lists it. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record PortainerStack(
        @JsonProperty("Id") Integer id,
        @JsonProperty("Name") String name,
        @JsonProperty("EndpointId") Integer endpointId,
        @JsonProperty("CreationDate") Long createdSeconds,
        @JsonProperty("Status") Integer status,
        @JsonProperty("DeploymentStatus") List<Step> steps
) {
    private static final int DEPLOYING = 3;
    private static final int FAILED = 4;

    /** One entry of what Portainer did with the stack so far; the message is there when it failed. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Step(@JsonProperty("Status") Integer status, @JsonProperty("Message") String message) {
    }

    /** Portainer accepted the stack and is still pulling its images or replacing its containers. */
    boolean isDeploying() {
        return status != null && status == DEPLOYING;
    }

    /** Why the last deploy of the stack failed, or null when it did not. */
    String failure() {
        if (status == null || status != FAILED) {
            return null;
        }
        String last = steps == null || steps.isEmpty() ? null : steps.get(steps.size() - 1).message();
        return last == null || last.isBlank() ? "no reason given" : last;
    }

    /** Null when Portainer did not say. */
    public Instant created() {
        return createdSeconds == null ? null : Instant.ofEpochSecond(createdSeconds);
    }
}
