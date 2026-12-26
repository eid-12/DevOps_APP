package com.cloudbase.npm;

import com.cloudbase.service.PlatformSettingsService;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Tokens of the proxy manager expire; the client must sign in again instead of failing until a restart. */
class NpmClientTokenTest {

    private final AtomicInteger signIns = new AtomicInteger();
    private volatile String accepted = "token-1";

    private NpmClient client(boolean hostExists) {
        PlatformSettingsService settings = mock(PlatformSettingsService.class);
        when(settings.get(PlatformSettingsService.NPM_URL)).thenReturn("http://npm.test");
        when(settings.get(PlatformSettingsService.NPM_EMAIL)).thenReturn("robot@example.test");
        when(settings.get(PlatformSettingsService.NPM_PASSWORD)).thenReturn("synthetic");
        when(settings.getBoolean(PlatformSettingsService.NPM_ENABLED)).thenReturn(true);
        return new NpmClient(settings, WebClient.builder().exchangeFunction(request -> {
            String path = request.url().getPath();
            if (path.equals("/api/tokens")) {
                return json(HttpStatus.OK, "{\"token\":\"token-" + signIns.incrementAndGet() + "\"}");
            }
            if (!("Bearer " + accepted).equals(request.headers().getFirst(HttpHeaders.AUTHORIZATION))) {
                return json(HttpStatus.UNAUTHORIZED, "{}");
            }
            return path.matches(".*/\\d+") && !hostExists ? json(HttpStatus.NOT_FOUND, "{}")
                    : json(HttpStatus.OK, "{\"id\":" + (path.matches(".*/\\d+") ? 5 : 9) + "}");
        }));
    }

    private static Mono<ClientResponse> json(HttpStatus status, String body) {
        return Mono.just(ClientResponse.create(status)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE).body(body).build());
    }

    private static Integer upsert(NpmClient client) {
        return client.upsertProxyHost(5, List.of("app.example.test"), "edge", 80).block();
    }

    @Test
    void anExpiredTokenIsReplacedAndTheCallRepeated() {
        NpmClient client = client(true);
        assertEquals(5, upsert(client));
        accepted = "token-2"; // the first one expired
        assertEquals(5, upsert(client));
        assertEquals(2, signIns.get());
    }

    @Test
    void refusedCredentialsAreNotRetriedForever() {
        NpmClient client = client(true);
        accepted = "none";
        assertThrows(RuntimeException.class, () -> upsert(client));
        assertEquals(2, signIns.get());
    }

    @Test
    void aProxyHostDeletedByHandIsCreatedAgain() {
        assertEquals(9, upsert(client(false)));
    }
}
