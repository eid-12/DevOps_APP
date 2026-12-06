package com.cloudbase.security;

import com.cloudbase.email.EmailService;
import com.cloudbase.entity.UserEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Emails the account owner about sensitive changes, so a change they did not make (a stolen session or password)
 * does not go unnoticed. Sent only after the change is committed, never blocks or fails the change itself, and skipped
 * quietly when email is not configured.
 */
@Component
public class SecurityAlerts {

    private static final Logger log = LoggerFactory.getLogger(SecurityAlerts.class);

    public enum Event {
        PASSWORD_CHANGED("Your password was changed",
                "The password of your CloudBase account was changed, and every other session was signed out."),
        PASSWORD_RESET("Your password was reset",
                "The password of your CloudBase account was reset with an emailed link, and every session was signed out."),
        TWO_FACTOR_ON("Two-step sign-in was turned on",
                "Signing in to your CloudBase account now asks for a code from an authenticator app. Other sessions were signed out."),
        TWO_FACTOR_OFF("Two-step sign-in was turned off",
                "Signing in to your CloudBase account no longer asks for a code from your authenticator app."),
        TWO_FACTOR_RESET("An administrator turned off your two-step sign-in",
                "A CloudBase administrator turned off two-step sign-in on your account (usually after a lost phone) and ended your sessions."),
        RECOVERY_CODE_USED("A recovery code was used to sign in",
                "Someone signed in to your CloudBase account with one of your two-step recovery codes."),
        SIGNED_OUT_EVERYWHERE("You were signed out on every device",
                "Every session of your CloudBase account was ended with Sign out everywhere."),
        HOSTING_CHANGED("Platform hosting settings were changed",
                "Admin > Hosting holds the Portainer, NPM, GitHub and Cloudflare connections; every administrator is told when it changes."),
        ADMINS_CHANGED("The list of CloudBase administrators changed",
                "Every administrator is told when someone gains or loses administrator rights, so an unexpected admin stands out.");

        final String what;
        final String detail;

        Event(String what, String detail) {
            this.what = what;
            this.detail = detail;
        }
    }

    private final EmailService email;

    public SecurityAlerts(EmailService email) {
        this.email = email;
    }

    public void send(UserEntity user, Event event) {
        send(user, event, null);
    }

    /** {@code extra} is appended to the event's text (e.g. how many recovery codes are left). */
    public void send(UserEntity user, Event event, String extra) {
        if (user == null || user.getEmail() == null || user.getEmail().isBlank()) return;
        String to = user.getEmail();
        String name = user.getName() == null ? "there" : user.getName();
        String detail = extra == null ? event.detail : event.detail + " " + extra;
        String ip = ClientIpResolver.current(); // read now, on the request thread
        Runnable deliver = () -> {
            try {
                if (email.isEnabled()) email.sendSecurityAlert(to, name, event.what, detail, ip);
            } catch (RuntimeException e) {
                log.warn("Security alert {} could not be emailed to user {}: {}", event, user.getId(), e.getMessage());
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    deliver.run();
                }
            });
        } else {
            deliver.run();
        }
    }
}
