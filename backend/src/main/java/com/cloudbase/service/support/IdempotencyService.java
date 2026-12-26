package com.cloudbase.service.support;

import com.cloudbase.entity.IdempotencyKeyEntity;
import com.cloudbase.repository.IdempotencyKeyRepository;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Optional;
import java.util.function.Function;

/**
 * Makes "create" requests safe to repeat. Both calls belong to the caller's transaction, after it took the owner
 * lock, so concurrent repeats of one key see each other.
 */
@Service
@Transactional(propagation = Propagation.MANDATORY)
public class IdempotencyService {

    private static final Duration KEEP = Duration.ofDays(7);

    private final IdempotencyKeyRepository keys;

    public IdempotencyService(IdempotencyKeyRepository keys) {
        this.keys = keys;
    }

    /** The original resource when this key was already applied; a key reused for other input is refused. */
    public <T> Optional<T> findReplay(String ownerId, String key, String type, String input,
                                      Function<String, Optional<T>> load) {
        if (key == null) {
            return Optional.empty();
        }
        if (!key.matches("[A-Za-z0-9-]{8,64}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid Idempotency-Key");
        }
        var stored = keys.findById(new IdempotencyKeyEntity.Key(ownerId, key));
        if (stored.isEmpty()) {
            return Optional.empty();
        }
        if (!stored.get().getResourceType().equals(type) || !stored.get().getRequestHash().equals(hash(input))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This Idempotency-Key was used for a different request");
        }
        Optional<T> resource = load.apply(stored.get().getResourceId());
        if (resource.isEmpty()) {
            keys.delete(stored.get()); // deleted since: a new create is legitimate
            keys.flush();
        }
        return resource;
    }

    public void remember(String ownerId, String key, String type, String input, String resourceId) {
        if (key != null) {
            keys.save(new IdempotencyKeyEntity(ownerId, key, hash(input), type, resourceId, Instant.now()));
        }
    }

    /** Clients retry within minutes; a week is ample. */
    @Scheduled(cron = "0 40 3 * * *")
    @Transactional
    public void forgetOldKeys() {
        keys.deleteByCreatedAtBefore(Instant.now().minus(KEEP));
    }

    private static String hash(String input) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(String.valueOf(input).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
