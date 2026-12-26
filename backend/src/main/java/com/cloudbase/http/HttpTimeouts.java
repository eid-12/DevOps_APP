package com.cloudbase.http;

import org.springframework.http.client.reactive.ClientHttpRequest;
import reactor.netty.http.client.HttpClientRequest;

import java.time.Duration;
import java.util.function.Consumer;

/**
 * Limits for calls to other systems (Portainer, the proxy manager, GitHub, email). Without them one silent server
 * would hold a thread, and the user's request, forever.
 */
public final class HttpTimeouts {

    public static final Duration CONNECT = Duration.ofSeconds(10);
    /** Longest silence while waiting for a normal answer. */
    public static final Duration RESPONSE = Duration.ofSeconds(30);
    /** Pulling an image or starting a stack, which answers only when it is done. */
    public static final Duration SLOW_RESPONSE = Duration.ofMinutes(9);

    private HttpTimeouts() {
    }

    /** For one request: {@code webClient.post()...httpRequest(HttpTimeouts.slow())}. */
    public static Consumer<ClientHttpRequest> slow() {
        return request -> {
            Object nativeRequest = request.getNativeRequest();
            if (nativeRequest instanceof HttpClientRequest netty) {
                netty.responseTimeout(SLOW_RESPONSE);
            }
        };
    }
}
