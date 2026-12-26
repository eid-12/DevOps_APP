package com.cloudbase.portainer;

import com.cloudbase.http.HttpTimeouts;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Images on the Docker host: pulling them, and removing the ones nothing uses. */
@Component
public class ImageClient {

    private static final Logger log = LoggerFactory.getLogger(ImageClient.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final ParameterizedTypeReference<List<DockerImage>> IMAGES = new ParameterizedTypeReference<>() {
    };
    private static final ParameterizedTypeReference<List<Registry>> REGISTRIES = new ParameterizedTypeReference<>() {
    };

    private final PortainerConnection portainer;

    public ImageClient(PortainerConnection portainer) {
        this.portainer = portainer;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Registry(@JsonProperty("URL") String url) {
    }

    public Mono<List<DockerImage>> list() {
        return portainer.http().get()
                .uri("/api/endpoints/{eid}/docker/images/json", portainer.endpointId())
                .retrieve()
                .bodyToMono(IMAGES)
                .doOnError(e -> log.warn("Image list failed: {}", e.getMessage()));
    }

    /** Pulls a public image; no credentials are sent. */
    Mono<Void> pull(String image, String tag) {
        return pull(image, tag, null);
    }

    /**
     * Pulls with a one-off registry credential in the {@code X-Registry-Auth} header; Portainer never stores it.
     */
    public Mono<Void> pullWithCredential(String image, String tag, String username, String token, String registry) {
        try {
            byte[] credential = JSON.writeValueAsBytes(
                    Map.of("username", username, "password", token, "serveraddress", registry));
            return pull(image, tag, Base64.getUrlEncoder().encodeToString(credential));
        } catch (JsonProcessingException e) {
            return Mono.error(new IllegalStateException("Registry credential could not be encoded", e));
        }
    }

    private Mono<Void> pull(String image, String tag, String credential) {
        return portainer.http().post()
                .uri(uri -> uri.path("/api/endpoints/{eid}/docker/images/create")
                        .queryParam("fromImage", image)
                        .queryParam("tag", tag)
                        .build(portainer.endpointId()))
                .headers(headers -> {
                    if (credential != null) {
                        headers.set("X-Registry-Auth", credential);
                    }
                })
                .httpRequest(HttpTimeouts.slow())
                .retrieve()
                .bodyToMono(String.class)
                .defaultIfEmpty("")
                .flatMap(answer -> {
                    String error = pullError(answer);
                    return error == null ? Mono.<Void>empty() : Mono.<Void>error(new IllegalStateException(error));
                })
                .retryWhen(RegistryTrouble.retry(StackClient.REGISTRY_WAIT));
    }

    /** Docker answers 200 even when a pull fails and says so in the stream: its first error, or null on success. */
    static String pullError(String stream) {
        boolean completed = false;
        for (String line : stream.split("\n")) {
            if (line.isBlank()) {
                continue;
            }
            JsonNode event;
            try {
                event = JSON.readTree(line);
            } catch (JsonProcessingException e) {
                return "image pull failed (unreadable response)";
            }
            if (event.hasNonNull("error")) {
                return event.get("error").asText();
            }
            if (event.path("errorDetail").hasNonNull("message")) {
                return event.path("errorDetail").path("message").asText();
            }
            String status = event.path("status").asText("");
            completed |= status.startsWith("Status: Downloaded newer image for ")
                    || status.startsWith("Status: Image is up to date for ");
        }
        return completed ? null : "image pull failed (completion not confirmed)";
    }

    /** Whether Portainer holds a credential for this registry; every tenant's pulls could then use it. */
    public Mono<Boolean> hasRegistryFor(String host) {
        return portainer.http().get()
                .uri("/api/registries")
                .retrieve()
                .bodyToMono(REGISTRIES)
                .map(registries -> registries.stream()
                        .anyMatch(registry -> String.valueOf(registry.url()).toLowerCase(Locale.ROOT).contains(host)));
    }

    /**
     * Never forced, so Docker itself refuses while any container, running or stopped, still uses the image.
     *
     * @return whether it was removed
     */
    public Mono<Boolean> removeIfUnused(String idOrReference) {
        return portainer.http().delete()
                .uri(uri -> uri.path("/api/endpoints/{eid}/docker/images/{name}")
                        .queryParam("force", "false")
                        .build(portainer.endpointId(), idOrReference))
                .exchangeToMono(response -> response.releaseBody().thenReturn(response.statusCode().is2xxSuccessful()));
    }

    /** Removes untagged images no container uses, such as what re-pulling a moving tag leaves behind. */
    public Mono<Void> pruneDangling() {
        return portainer.http().post()
                .uri(uri -> uri.path("/api/endpoints/{eid}/docker/images/prune")
                        .queryParam("filters", "{filters}")
                        .build(portainer.endpointId(), "{\"dangling\":[\"true\"]}"))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{}")
                .retrieve()
                .toBodilessEntity()
                .then()
                .doOnError(e -> log.warn("Dangling image prune failed: {}", e.getMessage()));
    }
}
