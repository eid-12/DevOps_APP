package com.cloudbase.service.account;

import com.cloudbase.entity.UserEntity;
import com.cloudbase.repository.UserRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

/** Finds users by email or session, with or without the row lock. */
@Component
class UserDirectory {

    private final UserRepository users;

    UserDirectory(UserRepository users) {
        this.users = users;
    }

    /** New accounts are stored trimmed and in lower case, so one inbox is one account. */
    static String normalizeEmail(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }

    /**
     * An exact match first (old rows may be in mixed case), then one that ignores case, but only when it is the only
     * one: "Alice@X.com" finds "alice@x.com" without guessing between old duplicates.
     */
    Optional<UserEntity> findByEmail(String email) {
        String wanted = trim(email);
        return users.findByEmail(wanted).or(() -> onlyOne(users.findAllByEmailIgnoreCase(wanted)));
    }

    /** Like {@link #findByEmail}, holding the row until the transaction ends. */
    Optional<UserEntity> lockByEmail(String email) {
        String wanted = trim(email);
        return users.lockByEmail(wanted).or(() -> onlyOne(users.lockAllByEmailIgnoreCase(wanted)));
    }

    /** The signed-in user as stored now; the one in the security context was read when the request came in. */
    UserEntity current(UserEntity caller) {
        return users.findById(caller.getId()).orElseThrow(UserDirectory::unknownUser);
    }

    /**
     * Like {@link #current}, holding the row until the transaction ends. Everything that changes the password or the
     * session version goes through it, so two such changes queue up instead of overwriting each other.
     */
    UserEntity lockCurrent(UserEntity caller) {
        return users.lockById(caller.getId()).orElseThrow(UserDirectory::unknownUser);
    }

    private static Optional<UserEntity> onlyOne(List<UserEntity> matches) {
        return matches.size() == 1 ? Optional.of(matches.get(0)) : Optional.empty();
    }

    private static String trim(String email) {
        return email == null ? "" : email.trim();
    }

    private static ResponseStatusException unknownUser() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User not found");
    }
}
