package com.cloudbase.service.account;

import com.cloudbase.dto.AuthDtos.AuthResponse;
import com.cloudbase.dto.AuthDtos.MessageResponse;
import com.cloudbase.email.EmailRateLimiter;
import com.cloudbase.email.EmailService;
import com.cloudbase.email.ResendProperties;
import com.cloudbase.entity.UserEntity;
import com.cloudbase.repository.UserRepository;
import com.cloudbase.security.JwtService;
import com.cloudbase.security.LoginRateLimiter;
import com.cloudbase.security.PasswordPolicy;
import com.cloudbase.security.SecurityAlerts;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.UriComponentsBuilder;

/** Changing a password, and resetting a forgotten one by emailed link. Either ends every other session. */
@Service
@Transactional
public class PasswordService {

    private final UserDirectory directory;
    private final UserRepository users;
    private final JwtService jwt;
    private final PasswordEncoder passwords;
    private final EmailService email;
    private final EmailRateLimiter emailLimiter;
    private final LoginRateLimiter loginLimiter;
    private final ResendProperties mail;
    private final SessionIssuer sessions;
    private final SecurityAlerts alerts;

    PasswordService(UserDirectory directory, UserRepository users, JwtService jwt, PasswordEncoder passwords,
                    EmailService email, EmailRateLimiter emailLimiter, LoginRateLimiter loginLimiter,
                    ResendProperties mail, SessionIssuer sessions, SecurityAlerts alerts) {
        this.directory = directory;
        this.users = users;
        this.jwt = jwt;
        this.passwords = passwords;
        this.email = email;
        this.emailLimiter = emailLimiter;
        this.loginLimiter = loginLimiter;
        this.mail = mail;
        this.sessions = sessions;
        this.alerts = alerts;
    }

    /** The answer never says whether the address has an account. */
    public MessageResponse forgot(String address) {
        requireEmail("Email delivery is not configured. Ask an administrator to reset your password.");
        directory.findByEmail(address).ifPresentOrElse(user -> {
            emailLimiter.acquireSend(EmailRateLimiter.Action.PASSWORD_RESET, user.getEmail());
            sendLink(user);
        }, () -> emailLimiter.noteUnknownInbox(EmailRateLimiter.Action.PASSWORD_RESET, address));
        return new MessageResponse("If an account exists for that email, a reset link has been sent.");
    }

    /** For an administrator helping a user; not held back by the user's own send limit. */
    public void sendResetLink(UserEntity user) {
        requireEmail("Email delivery is not configured. Add a Resend API key under Hosting, then try again.");
        sendLink(user);
    }

    public MessageResponse reset(String link, String newPassword) {
        PasswordPolicy.require(newPassword);
        // Held until commit: a second use of the same link waits here, then sees the version it no longer matches.
        UserEntity user = users.lockById(userIdOf(link)).orElseThrow(PasswordService::badLink);
        if (!jwt.isPasswordResetTokenCurrent(link, user.getSessionVersion())) {
            throw badLink();
        }
        store(user, newPassword);
        alerts.send(user, SecurityAlerts.Event.PASSWORD_RESET);
        return new MessageResponse("Password updated. You can sign in now.");
    }

    public AuthResponse change(UserEntity caller, String currentPassword, String newPassword) {
        UserEntity user = directory.lockCurrent(caller);
        if (!StringUtils.hasText(currentPassword) || !StringUtils.hasText(newPassword)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Current and new password are required");
        }
        PasswordPolicy.require(newPassword);
        // The same lockout as signing in: a stolen session must not become unlimited guesses at the real password,
        // which would let the thief change it and lock the owner out.
        loginLimiter.checkAllowed(user.getEmail());
        if (!passwords.matches(currentPassword, user.getPasswordHash())) {
            loginLimiter.recordFailure(user.getEmail());
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Current password is incorrect");
        }
        loginLimiter.clearFailures(user.getEmail());
        store(user, newPassword);
        alerts.send(user, SecurityAlerts.Event.PASSWORD_CHANGED);
        // Every earlier session is over; this browser gets a new one so it stays signed in.
        return sessions.open(user, "Password changed. Other sessions were signed out.");
    }

    /** The new session version ends every session and any reset link still open. */
    private void store(UserEntity user, String newPassword) {
        user.setPasswordHash(passwords.encode(newPassword));
        user.setSessionVersion(user.getSessionVersion() + 1);
        users.save(user);
    }

    private void sendLink(UserEntity user) {
        String url = UriComponentsBuilder.fromUriString(mail.appBaseUrl())
                .path("/auth")
                .queryParam("mode", "reset")
                .queryParam("token", jwt.generatePasswordResetToken(user.getId(), user.getSessionVersion()))
                .build()
                .toUriString();
        email.sendPasswordReset(user.getEmail(), user.getName(), url);
    }

    private String userIdOf(String link) {
        try {
            return jwt.parsePasswordResetUserId(link);
        } catch (RuntimeException e) {
            throw badLink();
        }
    }

    private void requireEmail(String otherwise) {
        if (!email.isEnabled()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, otherwise);
        }
    }

    private static ResponseStatusException badLink() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid or expired reset token");
    }
}
