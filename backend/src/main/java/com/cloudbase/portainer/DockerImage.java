package com.cloudbase.portainer;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;
import java.util.stream.Stream;

/** An image on the Docker host. Docker lists missing names as {@code <none>}. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record DockerImage(
        @JsonProperty("Id") String id,
        @JsonProperty("RepoTags") List<String> tags,
        @JsonProperty("RepoDigests") List<String> digests
) {
    public DockerImage {
        tags = tags == null ? List.of() : List.copyOf(tags);
        digests = digests == null ? List.of() : List.copyOf(digests);
    }

    /** Every name it goes by. */
    public List<String> references() {
        return Stream.concat(tags.stream(), digests.stream()).filter(name -> !name.startsWith("<none>")).toList();
    }
}
