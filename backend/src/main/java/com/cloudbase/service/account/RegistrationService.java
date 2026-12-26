package com.cloudbase.service.account;

import com.cloudbase.dto.AuthDtos.AuthResponse;
import com.cloudbase.dto.AuthDtos.MessageResponse;
import com.cloudbase.dto.AuthDtos.RegisterRequest;
import com.cloudbase.email.EmailRateLimiter;
import com.cloudbase.email.EmailService;
import com.cloudbase.entity.UserEntity;
import com.cloudbase.model.AccountStatus;
import com.cloudbase.model.GitHubConnection;
import com.cloudbase.model.NotificationPrefs;
import com.cloudbase.model.UserAccount;
import com.cloudbase.model.UserRole;
import com.cloudbase.repository.UserRepository;
import com.cloudbase.security.PasswordPolicy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/**
 * Signing up and proving the inbox is yours. With email on, no answer here says whether an address already has an
 * account: the visitor always sees the same thing and only the owner is told, by email.
 */
@Service
@Transactional
public class RegistrationService {

    private static final Logger log = LoggerFactory.getLogger(RegistrationService.class);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Duration CODE_LIFETIME = Duration.ofMinutes(15);
    private static final String CODE_SENT = "We sent a 6-digit verification code to your email. Enter it to confirm your address.";
    private static final String WRONG_CODE = "That code is incorrect or has expired. Check it or request a new code. "
            + "If this email is already verified, sign in.";

    private final UserDirectory directory;
    private final UserRepository users;
    private final PasswordEncoder passwords;
    private final EmailService email;
    private final EmailRateLimiter limiter;
    private final SessionIssuer sessions;

    RegistrationService(UserDirectory directory, UserRepository users, PasswordEncoder passwords, EmailService email,
                        EmailRateLimiter limiter, SessionIssuer sessions) {
        this.directory = directory;
        this.users = users;
        this.passwords = passwords;
        this.email = email;
        this.limiter = limiter;
        this.sessions = sessions;
    }

    public AuthResponse register(RegisterRequest request) {
        String address = UserDirectory.normalizeEmail(request.email());
        PasswordPolicy.require(request.password());
        boolean taken = users.existsByEmailIgnoreCase(address);
        if (!email.isEnabled()) {
            return registerWithoutEmail(request, address, taken);
        }
        limiter.acquireSend(EmailRateLimiter.Action.VERIFICATION, address);
        if (taken) {
            return answerForTakenAddress(request, address);
        }
        UserEntity user = newUser(request, address);
        String code = issueCode(user);
        users.save(user);
        sendCode(user, code);
        return new AuthResponse(null, AccountMapper.toAccount(user), CODE_SENT);
    }

    /** No inbox to ask, so the account works at once, and a taken address can only be refused openly. */
    private AuthResponse registerWithoutEmail(RegisterRequest request, String address, boolean taken) {
        if (taken) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Email already registered");
        }
        UserEntity user = newUser(request, address);
        user.setEmailVerified(true);
        user.setAccountStatus(AccountStatus.ACTIVE);
        users.save(user);
        return sessions.open(user, "Account created. An admin must enable Deploy before you ship apps.");
    }

    /** Looks and takes as long as a real sign-up, down to a random id in the same format. */
    private AuthResponse answerForTakenAddress(RegisterRequest request, String address) {
        passwords.encode(request.password());
        directory.findByEmail(address).ifPresent(owner -> {
            try {
                email.sendAccountAlreadyExists(owner.getEmail(), owner.getName());
            } catch (RuntimeException e) {
                log.warn("Account-exists notice failed for user {}: {}", owner.getId(), e.getMessage());
            }
        });
        UserAccount lookalike = new UserAccount(newUserId(), request.name(), address, UserRole.USER,
                AccountStatus.PENDING_ACTIVATION, false, false, GitHubConnection.disconnected(), false,
                new NotificationPrefs(true, true, false), false);
        return new AuthResponse(null, lookalike, CODE_SENT);
    }

    // noRollbackFor: throwing the code away after too many guesses must survive the refusal that reports it.
    @Transactional(noRollbackFor = ResponseStatusException.class)
    public MessageResponse verifyEmail(String address, String code) {
        UserEntity user = directory.lockByEmail(address).orElse(null);
        limiter.checkVerifyAllowed(address);
        // Unknown, already verified, expired and wrong are answered alike.
        if (user == null || !hasOpenCode(user) || !sameCode(user.getEmailVerificationCode(), code)) {
            refuseCode(address, user);
        }

        limiter.clearVerifyFailures(address);
        user.setEmailVerified(true);
        clearCode(user);
        // Activates a pending account; it never lifts an administrator's suspension.
        if (user.getAccountStatus() == AccountStatus.PENDING_ACTIVATION) {
            user.setAccountStatus(AccountStatus.ACTIVE);
        }
        user.setDeploymentEnabled(false);
        users.save(user);
        announce(user);
        return new MessageResponse("Email verified. You can sign in now. Deployment stays disabled until an admin enables it.");
    }

    /** Always throws; after too many wrong codes the stored one stops working too. */
    private void refuseCode(String address, UserEntity user) {
        if (!limiter.recordVerifyFailure(address)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, WRONG_CODE);
        }
        if (user != null && !user.isEmailVerified()) {
            clearCode(user);
            users.save(user);
        }
        throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                "Too many wrong codes. Request a new verification code.");
    }

    /** Courtesy emails: a failure here must not undo a verification that already succeeded. */
    private void announce(UserEntity user) {
        try {
            email.sendRegistrationPending(user.getEmail(), user.getName());
            email.notifyAdminNewRegistration(user.getName(), user.getEmail());
        } catch (RuntimeException e) {
            log.warn("Post-verification email failed for user {}: {}", user.getId(), e.getMessage());
        }
    }

    public MessageResponse resendCode(String address) {
        if (!email.isEnabled()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Email delivery is not configured. Ask an administrator to verify your account.");
        }
        UserEntity user = directory.lockByEmail(address).filter(u -> !u.isEmailVerified()).orElse(null);
        if (user == null) {
            limiter.noteUnknownInbox(EmailRateLimiter.Action.VERIFICATION, address);
        } else {
            limiter.acquireSend(EmailRateLimiter.Action.VERIFICATION, user.getEmail());
            String code = issueCode(user);
            users.save(user);
            sendCode(user, code);
            limiter.clearVerifyFailures(user.getEmail());
        }
        return new MessageResponse("If this account still needs verification, a new code was sent. "
                + "Check your inbox and spam folder.");
    }

    /** A provider failure becomes a clear 503; the transaction rolls back, so an earlier code stays valid. */
    private void sendCode(UserEntity user, String code) {
        try {
            email.sendEmailVerificationCode(user.getEmail(), user.getName(), code);
        } catch (IllegalStateException e) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "We could not send the email right now. Please try again in a minute.", e);
        }
    }

    private UserEntity newUser(RegisterRequest request, String address) {
        return UserEntity.builder()
                .id(newUserId())
                .name(request.name())
                .email(address)
                .passwordHash(passwords.encode(request.password()))
                .role(UserRole.USER)
                .accountStatus(AccountStatus.PENDING_ACTIVATION)
                .deploymentEnabled(false)
                .emailVerified(false)
                .build();
    }

    private static String newUserId() {
        return "u-" + UUID.randomUUID().toString().substring(0, 8);
    }

    private static String issueCode(UserEntity user) {
        String code = String.format("%06d", RANDOM.nextInt(1_000_000));
        user.setEmailVerificationCode(code);
        user.setEmailVerificationExpiresAt(Instant.now().plus(CODE_LIFETIME));
        return code;
    }

    private static void clearCode(UserEntity user) {
        user.setEmailVerificationCode(null);
        user.setEmailVerificationExpiresAt(null);
    }

    private static boolean hasOpenCode(UserEntity user) {
        return !user.isEmailVerified()
                && user.getEmailVerificationCode() != null
                && user.getEmailVerificationExpiresAt() != null
                && Instant.now().isBefore(user.getEmailVerificationExpiresAt());
    }

    /** Compared in constant time. */
    private static boolean sameCode(String expected, String given) {
        return given != null && MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                given.trim().getBytes(StandardCharsets.UTF_8));
    }
}
