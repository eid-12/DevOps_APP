package com.cloudbase.portainer;

import com.cloudbase.service.PlatformSettingsService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

/** Where Portainer is and how to sign in to it, following Admin > Hosting without a restart. */
@Component
public class PortainerConnection {

    private static final Logger log = LoggerFactory.getLogger(PortainerConnection.class);
    private static final String LOCAL_PORTAINER = "http://localhost:9000";

    private final WebClient.Builder builder;
    private final PlatformSettingsService settings;
    private volatile Target target;

    /** Both change together, so a call never sends one server's endpoint id to another. */
    private record Target(WebClient http, int endpointId) {
    }

    public PortainerConnection(PlatformSettingsService settings, WebClient.Builder builder) {
        this.settings = settings;
        this.builder = builder;
        reload();
        settings.addChangeListener(this::reload);
    }

    private void reload() {
        String url = settings.get(PlatformSettingsService.PORTAINER_URL);
        String apiKey = settings.get(PlatformSettingsService.PORTAINER_API_KEY);
        int endpointId = settings.getInt(PlatformSettingsService.PORTAINER_ENDPOINT_ID, 1);
        // Cloned, so repeated reloads do not pile up default headers on the shared builder.
        WebClient http = builder.clone()
                .baseUrl(url == null || url.isBlank() ? LOCAL_PORTAINER : url)
                .defaultHeader("X-API-Key", apiKey == null ? "" : apiKey)
                .defaultHeaders(headers -> settings.cloudflareAccessHeaders().forEach(headers::set))
                .build();
        target = new Target(http, endpointId);
        log.info("Portainer connection loaded (endpointId={})", endpointId);
    }

    WebClient http() {
        return target.http();
    }

    /** The Docker host this platform deploys to. */
    int endpointId() {
        return target.endpointId();
    }

    /** For deletes: already gone counts as done, anything else that is not a success fails with Portainer's answer. */
    static Mono<Void> removed(String what, ClientResponse response) {
        int status = response.statusCode().value();
        if (status == 404 || response.statusCode().is2xxSuccessful()) {
            return response.releaseBody();
        }
        return response.bodyToMono(String.class).defaultIfEmpty("").flatMap(body ->
                Mono.error(new IllegalStateException("Portainer " + what + " remove HTTP " + status + ": " + body)));
    }

    /** For lookups: empty when it does not exist. */
    static <T> Mono<T> found(String what, ClientResponse response, Class<T> type) {
        if (response.statusCode().value() == 404) {
            return response.releaseBody().then(Mono.empty());
        }
        if (response.statusCode().is2xxSuccessful()) {
            return response.bodyToMono(type);
        }
        return response.releaseBody().then(Mono.error(new IllegalStateException(
                "Portainer " + what + " inspect HTTP " + response.statusCode().value())));
    }
}
