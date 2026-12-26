package com.cloudbase.email;

import com.cloudbase.dto.EmailDtos.EmailDomainResponse;
import com.cloudbase.dto.EmailDtos.EmailPreviewResponse;

public interface EmailService {
    void sendRegistrationPending(String toEmail, String name);

    void notifyAdminNewRegistration(String userName, String userEmail);

    void sendAccountActivated(String toEmail, String name);

    /** Admin enabled deployment for this user. */
    void sendDeploymentEnabled(String toEmail, String name);

    void sendPasswordReset(String toEmail, String name, String resetUrl);

    /** Someone tried to sign up with an address that already has an account (sign-up does not reveal that). */
    void sendAccountAlreadyExists(String toEmail, String name);

    /** Optional deploy outcome mail (honours user notification prefs in the caller). */
    void sendDeployResult(String toEmail, String name, String serviceName, boolean success, String detail, String relativePath);

    /**
     * A sensitive change on the account (password, two-step sign-in, recovery code, sign-out everywhere), so its owner
     * notices one they did not make. {@code fromIp} may be null.
     */
    void sendSecurityAlert(String toEmail, String name, String what, String detail, String fromIp);

    /** 6-digit code to prove the user owns the inbox. */
    void sendEmailVerificationCode(String toEmail, String name, String code);

    /**
     * Send every transactional email template to {@code toEmail} for design QA.
     * @return summary of what was sent
     */
    EmailPreviewResponse sendPreviewTemplates(String toEmail);

    /** One-time Resend domain registration (DNS records returned). */
    EmailDomainResponse createDomain();

    boolean isEnabled();
}
