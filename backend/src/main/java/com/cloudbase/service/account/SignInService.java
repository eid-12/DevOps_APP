package com.cloudbase.service.account;

import com.cloudbase.dto.AuthDtos.AuthResponse;
import com.cloudbase.dto.AuthDtos.LoginRequest;
import com.cloudbase.dto.AuthDtos.MessageResponse;
import com.cloudbase.entity.UserEntity;
import com.cloudbase.model.AccountStatus;
import com.cloudbase.repository.UserRepository;
import com.cloudbase.security.JwtService;
import com.cloudbase.security.LoginRateLimiter;
import com.cloudbase.security.SecurityAlerts;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

/** The password step of signing in, and ending every session at once. */
@Service
@Transactional
public class SignInService {

    private static final Logger log = LoggerFactory.getLogger(SignInService.class);

    private final UserDirectory directory;
    private final UserRepository users;
    private final JwtService jwt;
    private final PasswordEncoder passwords;
    private final LoginRateLimiter limiter;
    private final SessionIssuer sessions;
    private final SecurityAlerts alerts;

    /** A real hash at the encoder's cost factor; it matches no password anyone can send. */
    private final String unknownUserHash;

    SignInService(UserDirectory directory, UserRepository users, JwtService jwt, PasswordEncoder passwords,
                  LoginRateLimiter limiter, SessionIssuer sessions, SecurityAlerts alerts) {
        this.directory = directory;
        this.users = users;
        this.jwt = jwt;
        this.passwords = passwords;
        this.limiter = limiter;
        this.sessions = sessions;
        this.alerts = alerts;
        this.unknownUserHash = passwords.encode(UUID.randomUUID().toString());
    }

    public AuthResponse signIn(LoginRequest request) {
        // Before any password work, so a locked-out attacker cannot keep guessing.
        limiter.checkAllowed(request.email());
        UserEntity user = directory.findByEmail(request.email()).orElse(null);
        // An unknown email still costs one password check, so the response time does not reveal which accounts exist.
        boolean passwordOk = passwords.matches(request.password(), user != null ? user.getPasswordHash() : unknownUserHash);
        if (user == null || !passwordOk) {
            limiter.recordFailure(request.email());
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid email or password");
        }
        requireUsable(user);

        if (user.isTotpEnabled()) {
            // The password is right; the session comes only after the authenticator code (TwoFactorAuthService). Failures
            // are not forgotten yet: whoever knows the password could otherwise reset the count between code guesses.
            return AuthResponse.twoFactorChallenge(jwt.generateTwoFactorToken(user.getId(), user.getSessionVersion()));
        }
        limiter.clearFailures(request.email());
        return sessions.open(user, "Login successful");
    }

    /** Ends every session of this account, the caller's included, and any unused password-reset link. */
    public MessageResponse signOutEverywhere(UserEntity caller) {
        UserEntity user = directory.lockCurrent(caller);
        user.setSessionVersion(user.getSessionVersion() + 1);
        users.save(user);
        log.info("User {} signed out of every session", user.getId());
        alerts.send(user, SecurityAlerts.Event.SIGNED_OUT_EVERYWHERE);
        return new MessageResponse("Signed out on every device. Sign in again to continue.");
    }

    private static void requireUsable(UserEntity user) {
        if (!user.isEmailVerified()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Email not verified. Enter the 6-digit code we sent, or request a new one.");
        }
        if (user.getAccountStatus() == AccountStatus.SUSPENDED) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Account has been suspended. Contact an administrator.");
        }
        if (user.getAccountStatus() != AccountStatus.ACTIVE) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Account is not active. Contact an administrator.");
        }
    }
}
