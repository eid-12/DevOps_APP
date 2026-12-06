package com.cloudbase.service.impl;

import com.cloudbase.dto.AuthDtos.AuthResponse;
import com.cloudbase.dto.AuthDtos.TwoFactorEnabledResponse;
import com.cloudbase.dto.AuthDtos.TwoFactorSetupResponse;
import com.cloudbase.entity.UserEntity;
import com.cloudbase.model.AccountStatus;
import com.cloudbase.model.AuditAction;
import com.cloudbase.model.UserAccount;
import com.cloudbase.repository.UserRepository;
import com.cloudbase.security.JwtService;
import com.cloudbase.security.LoginRateLimiter;
import com.cloudbase.security.TwoFactorService;
import com.cloudbase.service.AuditService;
import io.jsonwebtoken.Claims;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

/**
 * Two-step sign-in with an authenticator app: enrolling, the code step of sign-in, turning it off, and an admin
 * reset for a lost phone. Every step reads the user under its row lock, so a code or recovery code can only be used
 * once even by concurrent requests, and code guesses count against the same lockout as passwords.
 */
@Service
@Transactional
public class TwoFactorAuthService {

    private static final Logger log = LoggerFactory.getLogger(TwoFactorAuthService.class);
    private static final String EXPIRED = "Your sign-in timed out. Enter your email and password again.";
    private static final String WRONG_CODE = "That code is not right. Check your authenticator app and try again.";

    private final UserRepository users;
    private final JwtService jwt;
    private final TwoFactorService totp;
    private final PasswordEncoder passwords;
    private final LoginRateLimiter limiter;
    private final AuditService audit;
    private final com.cloudbase.security.SecurityAlerts alerts;

    public TwoFactorAuthService(UserRepository users, JwtService jwt, TwoFactorService totp, PasswordEncoder passwords,
                                LoginRateLimiter limiter, AuditService audit, com.cloudbase.security.SecurityAlerts alerts) {
        this.alerts = alerts;
        this.users = users;
        this.jwt = jwt;
        this.totp = totp;
        this.passwords = passwords;
        this.limiter = limiter;
        this.audit = audit;
    }

    /** Second step of sign-in: the password step's token plus an authenticator or recovery code. */
    public AuthResponse completeSignIn(String twoFactorToken, String code) {
        Claims claims;
        try {
            claims = jwt.parseTwoFactorToken(twoFactorToken);
        } catch (RuntimeException e) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, EXPIRED);
        }
        UserEntity user = users.lockById(claims.getSubject())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, EXPIRED));
        if (!jwt.isCurrentSession(claims, user.getSessionVersion()) || !user.isTotpEnabled()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, EXPIRED);
        }
        if (user.getAccountStatus() != AccountStatus.ACTIVE || !user.isEmailVerified()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Account is not active. Contact an administrator.");
        }
        limiter.checkAllowed(user.getEmail());
        boolean recovery = !acceptCode(user, code);
        if (recovery && !acceptRecoveryCode(user, code)) {
            limiter.recordFailure(user.getEmail());
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, WRONG_CODE);
        }
        limiter.clearFailures(user.getEmail());
        users.save(user);
        String message = "Login successful";
        if (recovery) {
            int left = countRecoveryCodes(user);
            message = "Signed in with a recovery code. " + left + " left" + (left <= 2 ? ": set up two-step sign-in again soon." : ".");
            log.info("User {} signed in with a recovery code ({} left)", user.getId(), left);
            alerts.send(user, com.cloudbase.security.SecurityAlerts.Event.RECOVERY_CODE_USED, left + " recovery codes are left.");
        }
        return session(user, message);
    }

    /** Starts enrolling: a new secret, not active until a code from it is confirmed. */
    public TwoFactorSetupResponse setup(UserEntity caller) {
        UserEntity user = locked(caller);
        if (user.isTotpEnabled()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Two-step sign-in is already on. Turn it off first to move it to a new phone.");
        }
        String secret = totp.newSecret();
        user.setTotpSecret(totp.seal(secret));
        users.save(user);
        return new TwoFactorSetupResponse(secret, totp.otpauthUri(user.getEmail(), secret));
    }

    /** Confirms enrolment with a first code; signs out every other session and returns the recovery codes once. */
    public TwoFactorEnabledResponse enable(UserEntity caller, String password, String code) {
        UserEntity user = locked(caller);
        if (user.isTotpEnabled()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Two-step sign-in is already on.");
        }
        String secret = totp.open(user.getTotpSecret());
        if (secret == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Start the setup again to get a new QR code.");
        }
        limiter.checkAllowed(user.getEmail());
        // The password as well as a code: someone holding only a stolen session must not be able to enrol their own
        // phone and lock the owner out of the account.
        if (password == null || !passwords.matches(password, user.getPasswordHash())) {
            limiter.recordFailure(user.getEmail());
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The password is not right.");
        }
        long step = totp.acceptedStep(secret, code, user.getTotpLastStep());
        if (step < 0) {
            limiter.recordFailure(user.getEmail());
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, WRONG_CODE);
        }
        limiter.clearFailures(user.getEmail());
        List<String> recoveryCodes = totp.newRecoveryCodes();
        user.setTotpEnabled(true);
        user.setTotpLastStep(step);
        user.setTotpRecoveryCodes(String.join(",", recoveryCodes.stream().map(TwoFactorService::hashRecoveryCode).toList()));
        user.setSessionVersion(user.getSessionVersion() + 1); // anyone else signed in must now pass the code too
        users.save(user);
        log.info("User {} turned on two-step sign-in", user.getId());
        alerts.send(user, com.cloudbase.security.SecurityAlerts.Event.TWO_FACTOR_ON);
        return new TwoFactorEnabledResponse(recoveryCodes,
                session(user, "Two-step sign-in is on. Other sessions were signed out."));
    }

    /** Turns it off; needs the password and a current (or recovery) code, so a stolen session alone cannot. */
    public UserAccount disable(UserEntity caller, String password, String code) {
        UserEntity user = locked(caller);
        if (!user.isTotpEnabled()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Two-step sign-in is already off.");
        }
        limiter.checkAllowed(user.getEmail());
        boolean ok = passwords.matches(password, user.getPasswordHash()) && (acceptCode(user, code) || acceptRecoveryCode(user, code));
        if (!ok) {
            limiter.recordFailure(user.getEmail());
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The password or the code is not right.");
        }
        limiter.clearFailures(user.getEmail());
        clear(user);
        users.save(user);
        log.info("User {} turned off two-step sign-in", user.getId());
        alerts.send(user, com.cloudbase.security.SecurityAlerts.Event.TWO_FACTOR_OFF);
        return AuthServiceImpl.toModel(user);
    }

    /** For a lost phone: another admin turns it off and ends the user's sessions. */
    public UserAccount adminReset(UserEntity admin, String userId) {
        if (admin != null && admin.getId().equals(userId)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "You cannot reset your own two-step sign-in. Use a recovery code or ask another admin.");
        }
        UserEntity user = users.lockById(userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));
        if (!user.isTotpEnabled() && user.getTotpSecret() == null) {
            return AuthServiceImpl.toModel(user);
        }
        clear(user);
        user.setSessionVersion(user.getSessionVersion() + 1);
        users.save(user);
        audit.record(admin, AuditAction.TWO_FACTOR_RESET, user.getName(),
                "Two-step sign-in turned off for " + user.getEmail() + "; sessions ended");
        alerts.send(user, com.cloudbase.security.SecurityAlerts.Event.TWO_FACTOR_RESET);
        return AuthServiceImpl.toModel(user);
    }

    private boolean acceptCode(UserEntity user, String code) {
        long step = totp.acceptedStep(totp.open(user.getTotpSecret()), code, user.getTotpLastStep());
        if (step < 0) return false;
        user.setTotpLastStep(step);
        return true;
    }

    private boolean acceptRecoveryCode(UserEntity user, String code) {
        String left = TwoFactorService.consumeRecoveryCode(user.getTotpRecoveryCodes(), code);
        if (left == null) return false;
        user.setTotpRecoveryCodes(left);
        return true;
    }

    private static int countRecoveryCodes(UserEntity user) {
        String s = user.getTotpRecoveryCodes();
        return s == null || s.isBlank() ? 0 : s.split(",").length;
    }

    private static void clear(UserEntity user) {
        user.setTotpEnabled(false);
        user.setTotpSecret(null);
        user.setTotpRecoveryCodes(null);
        user.setTotpLastStep(0);
    }

    private UserEntity locked(UserEntity caller) {
        return users.lockById(caller.getId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User not found"));
    }

    private AuthResponse session(UserEntity user, String message) {
        String token = jwt.generateToken(user.getId(), user.getRole().name(), user.getSessionVersion());
        return new AuthResponse(token, AuthServiceImpl.toModel(user), message,
                jwt.getExpiration(token).toInstant().toString(), jwt.getExpiresInSeconds());
    }
}
