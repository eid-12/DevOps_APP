package com.cloudbase.controller;

import com.cloudbase.dto.AdminDtos.AccountStatusRequest;
import com.cloudbase.dto.AdminDtos.AuditLogEntry;
import com.cloudbase.dto.AdminDtos.DeploymentAccessRequest;
import com.cloudbase.dto.AdminDtos.HostingSettingsResponse;
import com.cloudbase.dto.AdminDtos.HostingSettingsUpdateRequest;
import com.cloudbase.dto.AdminDtos.InfrastructureOverview;
import com.cloudbase.dto.AdminDtos.RoleChangeRequest;
import com.cloudbase.dto.AuthDtos.MessageResponse;
import com.cloudbase.dto.EmailDtos.EmailDomainResponse;
import com.cloudbase.dto.EmailDtos.EmailPreviewResponse;
import com.cloudbase.dto.EmailDtos.EmailStatusResponse;
import com.cloudbase.email.EmailService;
import com.cloudbase.entity.UserEntity;
import com.cloudbase.model.UserAccount;
import com.cloudbase.service.AuditService;
import com.cloudbase.service.account.TwoFactorAuthService;
import com.cloudbase.service.admin.HostingSettingsService;
import com.cloudbase.service.admin.PlatformOverviewService;
import com.cloudbase.service.admin.UserAdministrationService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** The administration area. Only administrators get this far (see SecurityConfig). */
@RestController
@RequestMapping("/api/admin")
public class AdminController {

    private final UserAdministrationService users;
    private final TwoFactorAuthService twoFactor;
    private final HostingSettingsService hosting;
    private final PlatformOverviewService platform;
    private final AuditService audit;
    private final EmailService email;

    public AdminController(UserAdministrationService users, TwoFactorAuthService twoFactor,
                           HostingSettingsService hosting, PlatformOverviewService platform, AuditService audit,
                           EmailService email) {
        this.users = users;
        this.twoFactor = twoFactor;
        this.hosting = hosting;
        this.platform = platform;
        this.audit = audit;
        this.email = email;
    }

    @GetMapping("/users")
    public List<UserAccount> users() {
        return users.list();
    }

    @PatchMapping("/users/{userId}/deployment-access")
    public UserAccount updateDeploymentAccess(
            @AuthenticationPrincipal UserEntity admin,
            @PathVariable String userId,
            @RequestBody DeploymentAccessRequest request
    ) {
        return users.setDeployAccess(admin, userId, request.enabled());
    }

    @PatchMapping("/users/{userId}/account-status")
    public UserAccount updateAccountStatus(
            @AuthenticationPrincipal UserEntity admin,
            @PathVariable String userId,
            @RequestBody AccountStatusRequest request
    ) {
        return users.setStatus(admin, userId, request.accountStatus());
    }

    @PatchMapping("/users/{userId}/role")
    public UserAccount updateRole(
            @AuthenticationPrincipal UserEntity admin,
            @PathVariable String userId,
            @RequestBody RoleChangeRequest request
    ) {
        return users.setRole(admin, userId, request.role());
    }

    /** Lost phone: turns off the user's two-step sign-in and ends their sessions (another admin only). */
    @PostMapping("/users/{userId}/two-factor/reset")
    public UserAccount resetTwoFactor(
            @AuthenticationPrincipal UserEntity admin,
            @PathVariable String userId
    ) {
        return twoFactor.adminReset(admin, userId);
    }

    @PostMapping("/users/{userId}/verify-email")
    public UserAccount verifyUserEmail(
            @AuthenticationPrincipal UserEntity admin,
            @PathVariable String userId
    ) {
        return users.verifyEmail(admin, userId);
    }

    @GetMapping("/infrastructure")
    public InfrastructureOverview infrastructure() {
        return platform.overview();
    }

    @GetMapping("/audit-logs")
    public List<AuditLogEntry> auditLogs() {
        return audit.list();
    }

    @GetMapping("/hosting-settings")
    public HostingSettingsResponse hostingSettings() {
        return hosting.get();
    }

    @PutMapping("/hosting-settings")
    public HostingSettingsResponse updateHostingSettings(
            @AuthenticationPrincipal UserEntity admin,
            @RequestBody HostingSettingsUpdateRequest request
    ) {
        return hosting.update(admin, request);
    }

    @PostMapping("/users/{userId}/password-reset")
    public MessageResponse sendPasswordReset(
            @AuthenticationPrincipal UserEntity admin,
            @PathVariable String userId
    ) {
        return users.sendPasswordReset(admin, userId);
    }

    /**
     * One-time: register sending domain in Resend (e.g. mawrid.cloudbase.website).
     * Returns DNS records to add in Cloudflare.
     */
    @PostMapping("/email/domain")
    public EmailDomainResponse createEmailDomain() {
        return email.createDomain();
    }

    @GetMapping("/email/status")
    public EmailStatusResponse emailStatus() {
        return new EmailStatusResponse(email.isEnabled());
    }

    /** Send all branded email templates to an inbox for visual QA. */
    @PostMapping("/email/preview")
    public EmailPreviewResponse previewEmails(@RequestParam(required = false) String to) {
        return email.sendPreviewTemplates(to);
    }
}
