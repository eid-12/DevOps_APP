package com.cloudbase.security;

import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Stops a captured GitHub delivery from being sent again. The HMAC proves GitHub wrote the body, not that this is
 * the first time it arrives: anyone holding an old signed "workflow succeeded" delivery (a repository admin can copy
 * one from the webhook's delivery log) could otherwise resend it later and roll a service back to that old commit.
 *
 * <p>Only signed body fields are used: the delivery-id header is not covered by the signature, so it could simply be
 * changed. A workflow run event is identified by run id, attempt and action, and must be recent.
 */
@Component
public class WebhookReplayGuard {

    /** GitHub delivers within seconds; a backlog after an outage can take a few minutes. */
    static final Duration MAX_AGE = Duration.ofMinutes(30);
    /** Keep seen events longer than they stay acceptable, so an accepted one can never be accepted twice. */
    static final Duration REMEMBER = MAX_AGE.plusMinutes(30);
    private static final int PRUNE_AT = 10_000;

    private final Map<String, Instant> seen = new ConcurrentHashMap<>();
    private final Clock clock;

    public WebhookReplayGuard() {
        this(Clock.systemUTC());
    }

    WebhookReplayGuard(Clock clock) {
        this.clock = clock;
    }

    /**
     * Null when this workflow_run event is new and recent (it is then remembered), otherwise why it is ignored.
     *
     * @param run    the payload's {@code workflow_run} object
     * @param action the payload's {@code action}
     */
    public String reject(Map<?, ?> run, String action) {
        Object id = run.get("id");
        if (!(id instanceof Number)) {
            return "missing_run_id";
        }
        Object attempt = run.get("run_attempt");
        Instant updated;
        try {
            updated = Instant.parse(String.valueOf(run.get("updated_at")));
        } catch (DateTimeParseException e) {
            return "missing_run_time";
        }
        Instant now = clock.instant();
        if (updated.isBefore(now.minus(MAX_AGE)) || updated.isAfter(now.plus(Duration.ofMinutes(5)))) {
            return "stale_event";
        }
        if (seen.size() > PRUNE_AT) {
            seen.values().removeIf(at -> at.isBefore(now.minus(REMEMBER)));
        }
        String key = ((Number) id).longValue() + ":" + (attempt instanceof Number n ? n.longValue() : 1) + ":" + action;
        return seen.putIfAbsent(key, now) == null ? null : "duplicate_event";
    }

    int remembered() {
        return seen.size();
    }
}
