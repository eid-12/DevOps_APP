package com.cloudbase.service.admin;

import com.cloudbase.dto.AuthDtos.MessageResponse;
import com.cloudbase.email.EmailService;
import com.cloudbase.entity.UserEntity;
import com.cloudbase.model.AccountStatus;
import com.cloudbase.model.AuditAction;
import com.cloudbase.model.UserAccount;
import com.cloudbase.model.UserRole;
import com.cloudbase.repository.UserRepository;
import com.cloudbase.security.SecurityAlerts;
import com.cloudbase.service.AuditService;
import com.cloudbase.service.account.AccountMapper;
import com.cloudbase.service.account.PasswordService;
import com.cloudbase.service.deploy.RuntimeRevocationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.BiConsumer;

/** What an administrator can do to other accounts. Every change is written to the audit trail. */
@Service
@Transactional
public class UserAdministrationService {

    private static final Logger log = LoggerFactory.getLogger(UserAdministrationService.class);

    private final UserRepository users;
    private final AuditService audit;
    private final EmailService email;
    private final PasswordService passwords;
    private final RuntimeRevocationService runtimes;
    private final SecurityAlerts alerts;

    UserAdministrationService(UserRepository users, AuditService audit, EmailService email, PasswordService passwords,
                              RuntimeRevocationService runtimes, SecurityAlerts alerts) {
        this.users = users;
        this.audit = audit;
        this.email = email;
        this.passwords = passwords;
        this.runtimes = runtimes;
        this.alerts = alerts;
    }

    @Transactional(readOnly = true)
    public List<UserAccount> list() {
        return users.findAll().stream()
                .sorted(Comparator.comparing(UserEntity::getName))
                .map(AccountMapper::toAccount)
                .toList();
    }

    /** Taking Deploy away also removes the user's running containers; their data stays. */
    public UserAccount setDeployAccess(UserEntity actor, String userId, boolean enabled) {
        UserEntity user = require(userId);
        boolean changed = user.isDeploymentEnabled() != enabled;
        user.setDeploymentEnabled(enabled);
        users.save(user);
        audit.record(actor, enabled ? AuditAction.DEPLOY_ACCESS_ENABLED : AuditAction.DEPLOY_ACCESS_DISABLED, user.getName(),
                enabled ? "Deployment access enabled" : "Deployment access disabled — all containers revoked");
        if (changed && enabled) {
            tell(user, email::sendDeploymentEnabled);
        } else if (changed) {
            runtimes.revokeAfterCommit(user.getId(), "deployment access disabled");
        }
        return AccountMapper.toAccount(user);
    }

    /** An account that stops being active also loses Deploy and its running containers; its data stays. */
    public UserAccount setStatus(UserEntity actor, String userId, AccountStatus status) {
        requireNotSelf(actor, userId, "change your own account status");
        if (status == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Account status is required");
        }
        UserEntity user = require(userId);
        if (status == AccountStatus.ACTIVE && !user.isEmailVerified()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Cannot activate account until the user verifies their email.");
        }
        boolean wasActive = user.getAccountStatus() == AccountStatus.ACTIVE;
        boolean isActive = status == AccountStatus.ACTIVE;
        boolean revoked = wasActive && !isActive;
        user.setAccountStatus(status);
        if (revoked) {
            user.setDeploymentEnabled(false);
        }
        users.save(user);
        audit.record(actor,
                status == AccountStatus.SUSPENDED ? AuditAction.ACCOUNT_SUSPENDED : AuditAction.ACCOUNT_ACTIVATED,
                user.getName(),
                "Account set to " + status.name() + (revoked ? " — all containers revoked" : ""));
        if (revoked) {
            runtimes.revokeAfterCommit(user.getId(), "account " + status.name().toLowerCase(Locale.ROOT));
        } else if (isActive && !wasActive) {
            tell(user, email::sendAccountActivated);
        }
        return AccountMapper.toAccount(user);
    }

    public UserAccount setRole(UserEntity actor, String userId, UserRole role) {
        requireNotSelf(actor, userId, "change your own role");
        if (role == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Role is required");
        }
        UserEntity user = require(userId);
        boolean wasAdmin = user.getRole() == UserRole.ADMIN;
        user.setRole(role);
        users.save(user);
        audit.record(actor, AuditAction.ROLE_CHANGED, user.getName(), "Role changed to " + role.name());
        if (wasAdmin != (role == UserRole.ADMIN)) {
            tellAdminsChanged(actor, user, !wasAdmin);
        }
        return AccountMapper.toAccount(user);
    }

    /** For someone who cannot get the emailed code. */
    public UserAccount verifyEmail(UserEntity actor, String userId) {
        UserEntity user = require(userId);
        if (user.isEmailVerified() && user.getAccountStatus() == AccountStatus.ACTIVE) {
            return AccountMapper.toAccount(user);
        }
        user.setEmailVerified(true);
        user.setEmailVerificationCode(null);
        user.setEmailVerificationExpiresAt(null);
        if (user.getAccountStatus() == AccountStatus.PENDING_ACTIVATION) {
            user.setAccountStatus(AccountStatus.ACTIVE);
        }
        users.save(user);
        audit.record(actor, AuditAction.ACCOUNT_ACTIVATED, user.getName(), "Email marked verified by admin");
        return AccountMapper.toAccount(user);
    }

    public MessageResponse sendPasswordReset(UserEntity actor, String userId) {
        UserEntity user = require(userId);
        passwords.sendResetLink(user);
        audit.record(actor, AuditAction.PASSWORD_RESET_SENT, user.getName(), "Password reset link sent to " + user.getEmail());
        return new MessageResponse("Password reset email sent to " + user.getEmail());
    }

    /** Every admin hears about it, the new one and the one who did it included: an admin added from a stolen session stands out. */
    private void tellAdminsChanged(UserEntity actor, UserEntity user, boolean nowAdmin) {
        String change = user.getName() + " (" + user.getEmail() + ") "
                + (nowAdmin ? "is now an administrator" : "is no longer an administrator")
                + ", changed by " + (actor != null ? actor.getEmail() : "an administrator") + ".";
        List<UserEntity> admins = users.findAllByRole(UserRole.ADMIN);
        admins.forEach(admin -> alerts.send(admin, SecurityAlerts.Event.ADMINS_CHANGED, change));
        if (admins.stream().noneMatch(admin -> admin.getId().equals(user.getId()))) {
            alerts.send(user, SecurityAlerts.Event.ADMINS_CHANGED, change);
        }
    }

    /** A courtesy: a failed email never undoes what the administrator did. */
    private static void tell(UserEntity user, BiConsumer<String, String> mail) {
        try {
            mail.accept(user.getEmail(), user.getName());
        } catch (RuntimeException e) {
            log.warn("Account email failed for user {}: {}", user.getId(), e.getMessage());
        }
    }

    /** Another admin has to do it, so a misclick never leaves the platform without one. */
    private static void requireNotSelf(UserEntity actor, String userId, String what) {
        if (actor != null && actor.getId().equals(userId)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "You cannot " + what + ". Ask another admin.");
        }
    }

    private UserEntity require(String userId) {
        return users.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));
    }
}
