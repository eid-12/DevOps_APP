package com.cloudbase.portainer;

import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** One hiccup of a registry must not fail a deploy; an image that does not exist must fail at once. */
class RegistryTroubleTest {

    private static final String HICCUP = "failed to do request: Head \"https://registry-1.docker.io/v2/library/nginx\": EOF";
    private final AtomicInteger tries = new AtomicInteger();

    private Mono<String> pull(int failures, String message) {
        return Mono.defer(() -> tries.incrementAndGet() <= failures
                        ? Mono.<String>error(new IllegalStateException(message)) : Mono.just("pulled"))
                .retryWhen(RegistryTrouble.retry(Duration.ofMillis(1)));
    }

    @Test
    void aHiccupIsTriedAgain() {
        assertEquals("pulled", pull(2, HICCUP).block());
        assertEquals(3, tries.get());
    }

    @Test
    void itStopsAfterThreeTriesWithTheReason() {
        assertEquals(HICCUP, assertThrows(IllegalStateException.class, () -> pull(9, HICCUP).block()).getMessage());
        assertEquals(3, tries.get());
    }

    @Test
    void aMissingImageIsNotTriedAgain() {
        assertThrows(IllegalStateException.class, () -> pull(9, "manifest for nginx:nope not found: manifest unknown").block());
        assertEquals(1, tries.get());
    }
}
