package com.cloudbase.service.deploy;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import reactor.core.publisher.Mono;
import reactor.util.retry.Retry;

import java.time.Duration;
import java.util.Locale;

/**
 * Opens a freshly deployed app at its public address, the way a visitor would. Any answer of the app's own counts,
 * also a 401 or 404: an API has no page at "/". A gateway error means it is still starting.
 */
@Component
class AppHealthProbe {

    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(12);
    private static final Duration TOTAL_TIMEOUT = Duration.ofMinutes(3);
    private static final Duration DEFAULT_RETRY_DELAY = Duration.ofSeconds(3);
    private static final int RETRIES = 8;
    /** The edge's answer for a hostname it has no route for yet. */
    private static final int NO_ROUTE = 421;

    private final WebClient http;
    private final Duration retryDelay;

    @Autowired
    AppHealthProbe(WebClient.Builder http) {
        this(http, DEFAULT_RETRY_DELAY);
    }

    AppHealthProbe(WebClient.Builder http, Duration retryDelay) {
        this.http = http.build();
        this.retryDelay = retryDelay;
    }

    /** Returns once the app answers; throws when it does not, or when a demo page is running instead of the app. */
    void requireAnswering(String host) {
        if (host == null || host.isBlank()) {
            throw new IllegalStateException("No public hostname assigned for app verification");
        }
        fetch("https://" + host + "/")
                // No TLS yet (certificate not issued): plain HTTP. An HTTP error is the app's answer, never bypassed:
                // the proxy redirects http to https, so a broken app would look healthy.
                .onErrorResume(WebClientRequestException.class, e -> fetch("http://" + host + "/"))
                .retryWhen(Retry.fixedDelay(RETRIES, retryDelay)
                        .filter(e -> !(e instanceof AppBrokenException))
                        .onRetryExhaustedThrow((spec, signal) -> new IllegalStateException(
                                "App not reachable (" + signal.failure().getMessage() + ")", signal.failure())))
                .doOnNext(AppHealthProbe::refuseDemoPage)
                .block(TOTAL_TIMEOUT);
    }

    /** The app itself answered with an error: waiting longer does not help. */
    private static final class AppBrokenException extends RuntimeException {
        AppBrokenException(int code) {
            super("App returned HTTP " + code);
        }
    }

    private Mono<String> fetch(String url) {
        return http.get()
                .uri(url)
                .exchangeToMono(res -> {
                    int code = res.statusCode().value();
                    if (code == 500 || code == 501) {
                        return res.releaseBody().then(Mono.error(new AppBrokenException(code)));
                    }
                    if (code > 501 || code == NO_ROUTE) {
                        return res.releaseBody().then(Mono.error(new IllegalStateException("HTTP " + code)));
                    }
                    return res.bodyToMono(String.class).defaultIfEmpty("");
                })
                .timeout(REQUEST_TIMEOUT);
    }

    private static void refuseDemoPage(String body) {
        if (isDemoPage(body)) {
            throw new DeployRefusedException("Deploy rejected: site is serving a demo/nginx test page, not your application. "
                    + "Build and push your real image (reconnect GitHub with workflow scope), then redeploy.");
        }
    }

    static boolean isDemoPage(String html) {
        String page = html.toLowerCase(Locale.ROOT);
        return page.contains("nginxdemos") || page.contains("part of f5")
                || page.contains("server address:") && page.contains("server name:")
                && (page.contains("auto refresh") || page.contains("uri:"));
    }
}
