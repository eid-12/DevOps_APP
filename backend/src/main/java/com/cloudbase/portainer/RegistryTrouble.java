package com.cloudbase.portainer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.util.retry.Retry;

import java.time.Duration;
import java.util.regex.Pattern;

/**
 * A registry the host could not reach, or that broke off a download, in Docker's words. That usually passes within
 * seconds, so it must not fail a deploy at once. A registry that answers "no such image" is not trouble.
 */
public final class RegistryTrouble {

    private static final Logger log = LoggerFactory.getLogger(RegistryTrouble.class);
    private static final int TRIES_MORE = 2;
    private static final Pattern WORDS = Pattern.compile("failed to do request|failed to copy: |httpreadseeker|"
            + "tls handshake timeout|(?:registry|/v2/|\\bpull).*(?:context deadline exceeded|i/o timeout|unexpected eof|"
            + "connection reset by peer|client\\.timeout exceeded)", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    private RegistryTrouble() {
    }

    public static boolean in(String message) {
        return message != null && WORDS.matcher(message).find();
    }

    /** Tries again after a wait, then after twice that; the last failure is passed on as it is. */
    static Retry retry(Duration wait) {
        return Retry.backoff(TRIES_MORE, wait).jitter(0)
                .filter(error -> in(error.getMessage()))
                .doBeforeRetry(signal -> log.warn("Registry trouble, trying again: {}", signal.failure().getMessage()))
                .onRetryExhaustedThrow((spec, signal) -> signal.failure());
    }
}
