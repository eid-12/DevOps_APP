package com.cloudbase.security;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DeployRateLimiterTest {

    /** A clock the test moves forward. */
    private static final class MovableClock extends Clock {
        Instant now = Instant.parse("2026-12-06T10:00:00Z");
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }

    @Test
    void aBurstIsCappedPerUserAndRecoversWithTime() {
        MovableClock clock = new MovableClock();
        DeployRateLimiter limiter = new DeployRateLimiter(clock);
        for (int i = 0; i < DeployRateLimiter.MAX_PER_WINDOW; i++) {
            limiter.acquire("u1");
        }
        ResponseStatusException e = assertThrows(ResponseStatusException.class, () -> limiter.acquire("u1"));
        assertEquals(429, e.getStatusCode().value());
        assertTrue(e.getReason().contains("minute"), e.getReason());
        // Another account is not affected.
        assertDoesNotThrow(() -> limiter.acquire("u2"));
        // Once the window has passed, deploys work again.
        clock.now = clock.now.plus(DeployRateLimiter.WINDOW).plus(Duration.ofSeconds(1));
        assertDoesNotThrow(() -> limiter.acquire("u1"));
    }
}
