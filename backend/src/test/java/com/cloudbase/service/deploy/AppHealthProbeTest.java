package com.cloudbase.service.deploy;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import reactor.core.publisher.Mono;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AppHealthProbeTest {

    private final List<String> asked = new ArrayList<>();

    /** Answers https with each status in turn (the last one repeats); http always redirects, as the proxy does. */
    private AppHealthProbe answering(String body, int... statuses) {
        int[] next = {0};
        return new AppHealthProbe(WebClient.builder().exchangeFunction(request -> {
            asked.add(request.url().getScheme());
            int status = request.url().getScheme().equals("http") ? 301 : statuses[Math.min(next[0]++, statuses.length - 1)];
            if (status == 0) {
                return Mono.error(new WebClientRequestException(new IOException("no certificate yet"), HttpMethod.GET,
                        URI.create("https://app.test/"), HttpHeaders.EMPTY));
            }
            return Mono.just(ClientResponse.create(HttpStatus.valueOf(status)).body(body).build());
        }), Duration.ofMillis(1));
    }

    @Test
    void anyAnswerOfTheAppCounts() {
        for (int status : new int[]{200, 302, 401, 404}) {
            assertDoesNotThrow(() -> answering("{}", status).requireAnswering("app.test"));
        }
    }

    @Test
    void waitsWhileTheAppStarts() {
        assertDoesNotThrow(() -> answering("ok", 502, 503, 200).requireAnswering("app.test"));
        assertEquals(List.of("https", "https", "https"), asked);
    }

    /** The proxy redirects http to https, which must not make a broken app look healthy. */
    @Test
    void aBrokenAppIsNotRescuedByTheHttpRedirect() {
        assertTrue(assertThrows(IllegalStateException.class, () -> answering("", 502).requireAnswering("app.test"))
                .getMessage().startsWith("App not reachable"));
        assertThrows(RuntimeException.class, () -> answering("", 500).requireAnswering("app.test"));
        assertTrue(asked.stream().allMatch("https"::equals));
    }

    @Test
    void plainHttpIsUsedOnlyUntilThereIsACertificate() {
        assertDoesNotThrow(() -> answering("", 0).requireAnswering("app.test"));
        assertEquals(List.of("https", "http"), asked);
    }

    @Test
    void aDemoPageIsNotTheApp() {
        assertThrows(DeployRefusedException.class, () -> answering("<html>nginxdemos/hello</html>", 200).requireAnswering("app.test"));
    }
}
