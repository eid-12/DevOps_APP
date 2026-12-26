package com.cloudbase.email;

import com.cloudbase.dto.EmailDtos.DnsRecord;
import com.cloudbase.dto.EmailDtos.EmailDomainResponse;
import com.cloudbase.dto.EmailDtos.EmailPreviewResponse;
import com.resend.Resend;
import com.resend.core.exception.ResendException;
import com.resend.services.domains.model.CreateDomainOptions;
import com.resend.services.domains.model.CreateDomainResponse;
import com.resend.services.emails.model.CreateEmailOptions;
import com.resend.services.emails.model.CreateEmailResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** CloudBase's emails, sent through Resend. Without an API key nothing is sent, and sign-up works without codes. */
@Service
public class ResendEmailService implements EmailService {

    private static final Logger log = LoggerFactory.getLogger(ResendEmailService.class);

    private static final DateTimeFormatter ALERT_TIME =
            DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm 'UTC'", Locale.ENGLISH).withZone(ZoneOffset.UTC);

    private final ResendProperties properties;
    private final ObjectProvider<Resend> resendProvider;

    public ResendEmailService(ResendProperties properties, ObjectProvider<Resend> resendProvider) {
        this.properties = properties;
        this.resendProvider = resendProvider;
    }

    @Override
    public boolean isEnabled() {
        return properties.isReady() && resendProvider.getIfAvailable() != null;
    }

    @Override
    public void sendRegistrationPending(String toEmail, String name) {
        send(toEmail, "CloudBase - email verified", EmailPage.titled("Your email is verified")
                .text("Hi " + name + ", you can sign in to CloudBase now.")
                .text("An administrator still has to approve your account before you can create and deploy projects. "
                        + "We'll email you as soon as that happens.")
                .button("Sign in", link("/auth?mode=login")));
    }

    @Override
    public void notifyAdminNewRegistration(String userName, String userEmail) {
        String admin = properties.adminNotify();
        if (admin.isBlank()) {
            log.info("Nobody told about a new account: resend.admin-notify is empty");
            return;
        }
        send(admin, "CloudBase - new user awaiting approval", EmailPage.titled("A new account waits for approval")
                .point(userName, " (" + userEmail + ") verified their email and would like to deploy.")
                .button("Review in Admin", link("/admin")));
    }

    @Override
    public void sendAccountActivated(String toEmail, String name) {
        send(toEmail, "CloudBase - account activated", EmailPage.titled("Your account is active")
                .text("Hi " + name + ", an administrator activated your CloudBase account. You can sign in now.")
                .button("Sign in", link("/auth?mode=login")));
    }

    @Override
    public void sendDeploymentEnabled(String toEmail, String name) {
        send(toEmail, "CloudBase - you're ready to deploy", EmailPage.titled("You can deploy now")
                .text("Hi " + name + ", your account is approved. Create a project, add a service and put it online.")
                .note("The Free plan limits memory, CPU and storage. Billing shows what you use.")
                .button("Open CloudBase", link("/dashboard")));
    }

    @Override
    public void sendPasswordReset(String toEmail, String name, String resetUrl) {
        send(toEmail, "CloudBase - reset your password", EmailPage.titled("Reset your password")
                .text("Hi " + name + ", someone asked to reset the password of your CloudBase account.")
                .button("Choose a new password", resetUrl)
                .note("The link works once, for 30 minutes. If you did not ask for it, ignore this email: "
                        + "your password stays as it is."));
    }

    @Override
    public void sendSecurityAlert(String toEmail, String name, String what, String detail, String fromIp) {
        boolean known = fromIp != null && !fromIp.isBlank() && !"unknown".equals(fromIp);
        send(toEmail, "CloudBase security alert: " + what, EmailPage.titled(what)
                .text("Hi " + name + ". " + detail)
                .note(ALERT_TIME.format(Instant.now()) + (known ? " from IP address " + fromIp : "") + ".")
                .point("If this was you", ", there is nothing to do.")
                .point("If it was not", ", reset your password now, then turn on two-step sign-in and sign out "
                        + "everywhere in your account's Security settings.")
                .button("Reset my password", link("/auth?mode=forgot")));
    }

    @Override
    public void sendAccountAlreadyExists(String toEmail, String name) {
        send(toEmail, "CloudBase - you already have an account", EmailPage.titled("You already have an account")
                .text("Hi " + name + ", someone tried to sign up to CloudBase with this email address, but it already "
                        + "has an account. Sign in instead, or reset your password if you forgot it.")
                .button("Sign in", link("/auth?mode=login"))
                .note("If this was not you, ignore this email. Nothing about your account has changed."));
    }

    @Override
    public void sendDeployResult(String toEmail, String name, String serviceName, boolean success, String detail,
                                 String relativePath) {
        EmailPage page = EmailPage.titled(success ? "Your deploy is live" : "Your deploy failed")
                .text("Hi " + name + ", the deploy of " + serviceName + (success ? " succeeded." : " failed."));
        if (detail != null && !detail.isBlank()) {
            page.note(detail);
        }
        String path = relativePath == null || relativePath.isBlank() ? "/dashboard" : relativePath;
        send(toEmail, "CloudBase - deploy " + (success ? "succeeded" : "failed") + ": " + serviceName,
                page.button("Open the service", link(path.startsWith("/") ? path : "/" + path)));
    }

    @Override
    public void sendEmailVerificationCode(String toEmail, String name, String code) {
        send(toEmail, "CloudBase - your verification code", EmailPage.titled("Confirm your email address")
                .text("Hi " + name + ", enter this code to finish creating your CloudBase account:")
                .code(code)
                .note("It works for 15 minutes. If you did not sign up, ignore this email."));
    }

    @Override
    public EmailPreviewResponse sendPreviewTemplates(String toEmail) {
        String target = toEmail == null || toEmail.isBlank() ? properties.adminNotify() : toEmail.trim();
        if (target == null || target.isBlank()) {
            throw new IllegalArgumentException("No destination email - pass ?to= or set resend.admin-notify");
        }
        String demoUrl = properties.appBaseUrl() + "/auth/reset-password?token=preview-demo-token";
        List<String> sent = new ArrayList<>();

        sendPasswordReset(target, "Sam", demoUrl);
        sent.add("password-reset");

        sendEmailVerificationCode(target, "Sam", "482913");
        sent.add("verification-code");

        sendRegistrationPending(target, "Sam");
        sent.add("welcome-verified");

        sendAccountActivated(target, "Sam");
        sent.add("account-activated");

        sendDeploymentEnabled(target, "Sam");
        sent.add("deployment-enabled");

        notifyAdminNewRegistration("Sam Example", target);
        sent.add("admin-new-registration");

        sendSecurityAlert(target, "Sam", "Two-step sign-in was turned off",
                "Signing in to your CloudBase account no longer asks for a code from your authenticator app.", "203.0.113.7");
        sent.add("security-alert");

        return new EmailPreviewResponse(target, sent, sent.size());
    }

    @Override
    public EmailDomainResponse createDomain() {
        Resend resend = requireClient();
        try {
            CreateDomainOptions params = CreateDomainOptions.builder()
                    .name(properties.domain())
                    .build();
            CreateDomainResponse domain = resend.domains().create(params);
            log.info("Resend domain created: {} ({})", domain.getName(), domain.getId());
            List<DnsRecord> records = domain.getRecords() == null ? List.of() : domain.getRecords().stream()
                    .map(r -> new DnsRecord(r.getRecord(), r.getName(), r.getType(), r.getTtl(), r.getStatus(),
                            r.getValue(), r.getPriority()))
                    .toList();
            return new EmailDomainResponse(domain.getId(), domain.getName(), domain.getStatus(), domain.getRegion(), records);
        } catch (ResendException e) {
            throw new IllegalStateException("Failed to create Resend domain: " + e.getMessage(), e);
        }
    }

    private String link(String path) {
        return properties.appBaseUrl() + path;
    }

    private void send(String to, String subject, EmailPage page) {
        if (!isEnabled()) {
            log.info("Email skipped (Resend disabled): to={} subject={}", to, subject);
            return;
        }
        Resend resend = requireClient();
        try {
            CreateEmailOptions params = CreateEmailOptions.builder()
                    .from(properties.from())
                    .to(to)
                    .subject(subject)
                    .html(page.html())
                    .build();
            CreateEmailResponse data = resend.emails().send(params);
            log.info("Email sent via Resend id={} to={}", data.getId(), to);
        } catch (ResendException e) {
            log.error("Resend send failed to={}: {}", to, e.getMessage());
            throw new IllegalStateException("Failed to send email: " + e.getMessage(), e);
        }
    }

    private Resend requireClient() {
        Resend resend = resendProvider.getIfAvailable();
        if (resend == null || !properties.isReady()) {
            throw new IllegalStateException("Resend is not configured. Set resend.api-key and resend.enabled=true");
        }
        return resend;
    }
}
