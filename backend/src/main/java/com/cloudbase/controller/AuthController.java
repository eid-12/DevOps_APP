package com.cloudbase.controller;

import com.cloudbase.dto.AuthDtos.AuthResponse;
import com.cloudbase.dto.AuthDtos.ChangePasswordRequest;
import com.cloudbase.dto.AuthDtos.ExchangeGitHubCodeRequest;
import com.cloudbase.dto.AuthDtos.ForgotPasswordRequest;
import com.cloudbase.dto.AuthDtos.GitHubProfileResponse;
import com.cloudbase.dto.AuthDtos.GitHubRepoResponse;
import com.cloudbase.dto.AuthDtos.LoginRequest;
import com.cloudbase.dto.AuthDtos.MessageResponse;
import com.cloudbase.dto.AuthDtos.NotificationPrefsRequest;
import com.cloudbase.dto.AuthDtos.RegisterRequest;
import com.cloudbase.dto.AuthDtos.ResendVerificationRequest;
import com.cloudbase.dto.AuthDtos.ResetPasswordRequest;
import com.cloudbase.dto.AuthDtos.TwoFactorDisableRequest;
import com.cloudbase.dto.AuthDtos.TwoFactorEnableRequest;
import com.cloudbase.dto.AuthDtos.TwoFactorEnabledResponse;
import com.cloudbase.dto.AuthDtos.TwoFactorLoginRequest;
import com.cloudbase.dto.AuthDtos.TwoFactorSetupResponse;
import com.cloudbase.dto.AuthDtos.UpdateProfileRequest;
import com.cloudbase.dto.AuthDtos.VerifyEmailRequest;
import com.cloudbase.dto.PlanDtos.PlanResponse;
import com.cloudbase.dto.PlanDtos.UsageResponse;
import com.cloudbase.entity.UserEntity;
import com.cloudbase.model.UserAccount;
import com.cloudbase.service.PlanQuotaService;
import com.cloudbase.service.account.GitHubAccountService;
import com.cloudbase.service.account.PasswordService;
import com.cloudbase.service.account.ProfileService;
import com.cloudbase.service.account.RegistrationService;
import com.cloudbase.service.account.SignInService;
import com.cloudbase.service.account.TwoFactorAuthService;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Accounts: signing up and in, and what people manage about their own account. */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final SignInService signIn;
    private final RegistrationService registration;
    private final PasswordService passwords;
    private final TwoFactorAuthService twoFactor;
    private final ProfileService profiles;
    private final GitHubAccountService github;
    private final PlanQuotaService plans;

    public AuthController(SignInService signIn, RegistrationService registration, PasswordService passwords,
                          TwoFactorAuthService twoFactor, ProfileService profiles, GitHubAccountService github,
                          PlanQuotaService plans) {
        this.signIn = signIn;
        this.registration = registration;
        this.passwords = passwords;
        this.twoFactor = twoFactor;
        this.profiles = profiles;
        this.github = github;
        this.plans = plans;
    }

    /** Second step of sign-in for accounts with two-step sign-in on (public: there is no session yet). */
    @PostMapping("/login/two-factor")
    public AuthResponse loginTwoFactor(@Valid @RequestBody TwoFactorLoginRequest request) {
        return twoFactor.completeSignIn(request.twoFactorToken(), request.code());
    }

    @PostMapping("/two-factor/setup")
    public TwoFactorSetupResponse twoFactorSetup(@AuthenticationPrincipal UserEntity user) {
        return twoFactor.setup(user);
    }

    @PostMapping("/two-factor/enable")
    public TwoFactorEnabledResponse twoFactorEnable(
            @AuthenticationPrincipal UserEntity user,
            @Valid @RequestBody TwoFactorEnableRequest request
    ) {
        return twoFactor.enable(user, request.password(), request.code());
    }

    @PostMapping("/two-factor/disable")
    public UserAccount twoFactorDisable(
            @AuthenticationPrincipal UserEntity user,
            @Valid @RequestBody TwoFactorDisableRequest request
    ) {
        return twoFactor.disable(user, request.password(), request.code());
    }

    @PostMapping("/login")
    public AuthResponse login(@Valid @RequestBody LoginRequest request) {
        return signIn.signIn(request);
    }

    @PostMapping("/register")
    public AuthResponse register(@Valid @RequestBody RegisterRequest request) {
        return registration.register(request);
    }

    @PostMapping("/forgot-password")
    public MessageResponse forgotPassword(
            @Valid @RequestBody ForgotPasswordRequest request
    ) {
        return passwords.forgot(request.email());
    }

    @PostMapping("/reset-password")
    public MessageResponse resetPassword(
            @Valid @RequestBody ResetPasswordRequest request
    ) {
        return passwords.reset(request.token(), request.password());
    }

    @PostMapping("/verify-email")
    public MessageResponse verifyEmail(
            @Valid @RequestBody VerifyEmailRequest request
    ) {
        return registration.verifyEmail(request.email(), request.code());
    }

    @PostMapping("/resend-verification")
    public MessageResponse resendVerification(
            @Valid @RequestBody ResendVerificationRequest request
    ) {
        return registration.resendCode(request.email());
    }

    @GetMapping("/me")
    public UserAccount me(@AuthenticationPrincipal UserEntity user) {
        return profiles.get(user);
    }

    @GetMapping("/plan")
    public PlanResponse plan() {
        return plans.plan();
    }

    @GetMapping("/usage")
    public UsageResponse usage(@AuthenticationPrincipal UserEntity user) {
        return plans.usageOf(user);
    }

    @PutMapping("/profile")
    public UserAccount updateProfile(
            @AuthenticationPrincipal UserEntity user,
            @Valid @RequestBody UpdateProfileRequest request
    ) {
        return profiles.rename(user, request.name());
    }

    @PostMapping("/change-password")
    public AuthResponse changePassword(
            @AuthenticationPrincipal UserEntity user,
            @Valid @RequestBody ChangePasswordRequest request
    ) {
        return passwords.change(user, request.currentPassword(), request.newPassword());
    }

    /** Ends every session of this account, on all devices, including this one. */
    @PostMapping("/sign-out-everywhere")
    public MessageResponse signOutEverywhere(@AuthenticationPrincipal UserEntity user) {
        return signIn.signOutEverywhere(user);
    }

    @PostMapping("/onboarding/dismiss")
    public UserAccount dismissOnboarding(@AuthenticationPrincipal UserEntity user) {
        return profiles.dismissOnboarding(user);
    }

    @PutMapping("/notifications")
    public UserAccount updateNotifications(
            @AuthenticationPrincipal UserEntity user,
            @RequestBody NotificationPrefsRequest request
    ) {
        return profiles.updateNotifications(user, request);
    }

    // GitHub is linked only through POST /github/exchange: the SPA checks the OAuth state against the browser that
    // started the flow, and the code is stored on the signed-in caller. There is deliberately no unauthenticated
    // callback here: one would link whichever browser followed the link to whoever generated the state.

    @DeleteMapping("/github")
    public UserAccount disconnectGitHub(@AuthenticationPrincipal UserEntity user) {
        return github.disconnect(user);
    }

    /** Links the GitHub account that gave the web app this one-time code to the signed-in account. */
    @PostMapping("/github/exchange")
    public GitHubProfileResponse exchangeGitHubCode(
            @AuthenticationPrincipal UserEntity user,
            @Valid @RequestBody ExchangeGitHubCodeRequest request
    ) {
        return github.connect(user, request.code());
    }

    /** Repositories for the connected GitHub account (uses stored access token). */
    @GetMapping("/github/repos")
    public List<GitHubRepoResponse> listGitHubRepos(
            @AuthenticationPrincipal UserEntity user
    ) {
        return github.repositories(user);
    }
}
