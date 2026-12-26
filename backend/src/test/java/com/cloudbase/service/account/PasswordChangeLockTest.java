package com.cloudbase.service.account;

import com.cloudbase.security.SecurityAlerts;
import com.cloudbase.email.EmailRateLimiter;
import com.cloudbase.email.EmailService;
import com.cloudbase.email.ResendProperties;
import com.cloudbase.entity.UserEntity;
import com.cloudbase.model.UserRole;
import com.cloudbase.repository.UserRepository;
import com.cloudbase.security.JwtService;
import com.cloudbase.security.LoginRateLimiter;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Password change and reset read the user under the row lock, so concurrent requests serialize (one wins). */
class PasswordChangeLockTest {

    private final UserRepository users = mock(UserRepository.class);
    private final PasswordEncoder encoder = new BCryptPasswordEncoder(4);
    private final JwtService jwt = new JwtService("test-secret-that-is-long-enough-for-hs512-signing-0123456789abcdef", 3_600_000L);
    private final SecurityAlerts alerts = mock(SecurityAlerts.class);
    private final PasswordService auth = passwords(mock(LoginRateLimiter.class));
    private final UserEntity user = new UserEntity();

    private PasswordService passwords(LoginRateLimiter limiter) {
        return new PasswordService(new UserDirectory(users), users, jwt, encoder, mock(EmailService.class),
                mock(EmailRateLimiter.class), limiter, mock(ResendProperties.class), new SessionIssuer(jwt), alerts);
    }

    PasswordChangeLockTest() {
        user.setId("u1");
        user.setRole(UserRole.USER);
        user.setPasswordHash(encoder.encode("Old-Password!1"));
        when(users.lockById("u1")).thenReturn(Optional.of(user));
        when(users.save(any(UserEntity.class))).thenAnswer(i -> i.getArgument(0));
    }

    @Test
    void changePasswordReadsTheUserUnderTheLockAndBumpsTheVersion() {
        auth.change(user, "Old-Password!1", "New-Password!2");
        verify(users).lockById("u1");
        verify(users, never()).findById(anyString());
        assertEquals(1, user.getSessionVersion());
    }

    @Test
    void wrongCurrentPasswordsLockOutLikeSignIn() {
        PasswordService limited = passwords(new LoginRateLimiter());
        user.setEmail("owner@example.com");
        for (int i = 0; i < 8; i++) {
            ResponseStatusException wrong = assertThrows(ResponseStatusException.class,
                    () -> limited.change(user, "Guess-" + Math.random(), "New-Password!2"));
            assertEquals(400, wrong.getStatusCode().value());
        }
        // Locked now, even for the right password: the guessing stops here.
        ResponseStatusException locked = assertThrows(ResponseStatusException.class,
                () -> limited.change(user, "Old-Password!1", "New-Password!2"));
        assertEquals(429, locked.getStatusCode().value());
        assertEquals(0, user.getSessionVersion());
    }

    @Test
    void signOutEverywhereRevokesEveryEarlierTokenAndResetLink() {
        String session = jwt.generateToken("u1", "USER", 0);
        String link = jwt.generatePasswordResetToken("u1", 0);
        new SignInService(new UserDirectory(users), users, jwt, encoder, new LoginRateLimiter(),
                new SessionIssuer(jwt), alerts).signOutEverywhere(user);
        verify(users).lockById("u1");
        assertEquals(1, user.getSessionVersion());
        // The filter accepts a token only at the current version: this one, and the open reset link, are dead.
        assertEquals(false, jwt.isCurrentSession(jwt.parseToken(session), user.getSessionVersion()));
        assertThrows(ResponseStatusException.class, () -> auth.reset(link, "Reset-Password!3"));
    }

    @Test
    void resetReadsTheUserUnderTheLockAndIsSingleUse() {
        String link = jwt.generatePasswordResetToken("u1", 0);
        auth.reset(link, "Reset-Password!3");
        verify(users).lockById("u1");
        verify(users, never()).findById(anyString());
        assertEquals(1, user.getSessionVersion());
        assertThrows(ResponseStatusException.class, () -> auth.reset(link, "Reset-Again!4"));
    }
}
