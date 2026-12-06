package com.cloudbase.security;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class WebhookReplayGuardTest {

    private static final Instant NOW = Instant.parse("2026-12-06T09:00:00Z");
    private final WebhookReplayGuard guard = new WebhookReplayGuard(Clock.fixed(NOW, ZoneOffset.UTC));

    private static Map<String, Object> run(long id, int attempt, Instant updated) {
        Map<String, Object> run = new HashMap<>();
        run.put("id", id);
        run.put("run_attempt", attempt);
        run.put("updated_at", updated.toString());
        return run;
    }

    @Test
    void aFreshEventPassesOnceAndItsCopiesAreRefused() {
        Map<String, Object> run = run(42, 1, NOW.minusSeconds(5));
        assertNull(guard.reject(run, "completed"));
        assertEquals("duplicate_event", guard.reject(run, "completed"));
        assertEquals("duplicate_event", guard.reject(run(42, 1, NOW), "completed"));
    }

    @Test
    void otherActionsAndReRunsOfTheSameRunAreNewEvents() {
        assertNull(guard.reject(run(7, 1, NOW), "requested"));
        assertNull(guard.reject(run(7, 1, NOW), "in_progress"));
        assertNull(guard.reject(run(7, 1, NOW), "completed"));
        assertNull(guard.reject(run(7, 2, NOW), "completed")); // "Re-run jobs" on GitHub
    }

    @Test
    void oldCapturedDeliveriesAreRefused() {
        assertEquals("stale_event", guard.reject(run(9, 1, NOW.minus(WebhookReplayGuard.MAX_AGE).minusSeconds(1)), "completed"));
        assertEquals("stale_event", guard.reject(run(9, 1, NOW.plusSeconds(3600)), "completed"));
        assertNull(guard.reject(run(9, 1, NOW.minus(WebhookReplayGuard.MAX_AGE).plusSeconds(60)), "completed"));
    }

    @Test
    void eventsWithoutSignedIdentityAreRefused() {
        Map<String, Object> noId = run(1, 1, NOW);
        noId.remove("id");
        assertEquals("missing_run_id", guard.reject(noId, "completed"));
        Map<String, Object> noTime = run(1, 1, NOW);
        noTime.remove("updated_at");
        assertEquals("missing_run_time", guard.reject(noTime, "completed"));
        assertEquals(0, guard.remembered());
    }
}
