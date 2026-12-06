package com.cloudbase.security;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Caps deploys, rollbacks and restarts per user. Each one pulls images and recreates containers on the one shared
 * Mini PC, so an endless loop from one account (a script, or different tags to dodge the "join the running deploy"
 * rule) would load the host for everyone. Webhook deploys from git pushes are not counted.
 * Sliding window: at most {@value #MAX_PER_WINDOW} in any {@link #WINDOW}.
 */
@Component
public class DeployRateLimiter {

    static final int MAX_PER_WINDOW = 12;
    static final Duration WINDOW = Duration.ofMinutes(10);

    private final Clock clock;
    private final Map<String, Deque<Instant>> byUser = new ConcurrentHashMap<>();

    public DeployRateLimiter() {
        this(Clock.systemUTC());
    }

    DeployRateLimiter(Clock clock) {
        this.clock = clock;
    }

    public void acquire(String userId) {
        Instant now = clock.instant();
        Instant cutoff = now.minus(WINDOW);
        Deque<Instant> hits = byUser.computeIfAbsent(userId, k -> new ArrayDeque<>());
        synchronized (hits) {
            while (!hits.isEmpty() && !hits.peekFirst().isAfter(cutoff)) {
                hits.pollFirst();
            }
            if (hits.size() >= MAX_PER_WINDOW) {
                long waitMin = Math.max(1, Duration.between(now, hits.peekFirst().plus(WINDOW)).toMinutes() + 1);
                throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                        "Too many deploys in a short time. Try again in about " + waitMin + " minute" + (waitMin == 1 ? "" : "s") + ".");
            }
            hits.addLast(now);
        }
    }
}
