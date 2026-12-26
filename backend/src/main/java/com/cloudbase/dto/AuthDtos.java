package com.cloudbase.dto;

import com.cloudbase.model.UserAccount;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

public final class AuthDtos {

    private AuthDtos() {
    }

    public record LoginRequest(
            @Email @NotBlank @Size(max = 254) String email,
            @NotBlank @Size(max = 1024) String password
    ) {
    }

    public record RegisterRequest(
            @NotBlank @Size(max = 120) String name,
            @Email @NotBlank @Size(max = 254) String email,
            @NotBlank @Size(max = 1024) String password
    ) {
    }

    public record AuthResponse(
            String token,
            UserAccount user,
            String message,
            /** ISO-8601 absolute expiry of the access token; null when no token issued. */
            String expiresAt,
            /** Seconds until expiry at issue time; 0 when no token. */
            long expiresInSeconds,
            /** True when the password was right but the account's authenticator code is still needed. */
            boolean twoFactorRequired,
            /** Short-lived proof of the password step, sent back with the code; null otherwise. */
            String twoFactorToken
    ) {
        public AuthResponse(String token, UserAccount user, String message) {
            this(token, user, message, null, 0L, false, null);
        }

        public AuthResponse(String token, UserAccount user, String message, String expiresAt, long expiresInSeconds) {
            this(token, user, message, expiresAt, expiresInSeconds, false, null);
        }

        public static AuthResponse twoFactorChallenge(String twoFactorToken) {
            return new AuthResponse(null, null, "Enter the 6-digit code from your authenticator app.", null, 0L, true,
                    twoFactorToken);
        }
    }

    public record TwoFactorLoginRequest(
            @NotBlank @Size(max = 2048) String twoFactorToken,
            @NotBlank @Size(max = 32) String code
    ) {
    }

    /** Turning two-step sign-in on needs the password too, so a stolen session cannot lock the owner out. */
    public record TwoFactorEnableRequest(
            @NotBlank @Size(max = 1024) String password,
            @NotBlank @Size(max = 32) String code
    ) {
    }

    public record TwoFactorDisableRequest(
            @NotBlank @Size(max = 1024) String password,
            @NotBlank @Size(max = 32) String code
    ) {
    }

    /** Shown once while enrolling: the secret (for typing in) and the otpauth link (for the QR code). */
    public record TwoFactorSetupResponse(String secret, String otpauthUri) {
    }

    /** Recovery codes are shown exactly once; the session is new because enabling signs out every other one. */
    public record TwoFactorEnabledResponse(List<String> recoveryCodes, AuthResponse session) {
    }

    /** Frontend sends the OAuth ?code= here; secret stays on the server. */
    public record ExchangeGitHubCodeRequest(
            @NotBlank String code
    ) {
    }

    public record GitHubProfileResponse(
            String username,
            String displayName,
            String avatarUrl,
            List<String> scopes
    ) {
    }

    public record GitHubRepoResponse(
            String fullName,
            String name,
            String htmlUrl,
            boolean isPrivate,
            String defaultBranch
    ) {
    }

    public record ForgotPasswordRequest(
            @Email @NotBlank String email
    ) {
    }

    public record MessageResponse(String message) {
    }

    public record ResetPasswordRequest(
            @NotBlank String token,
            @NotBlank String password
    ) {
    }

    public record VerifyEmailRequest(
            @Email @NotBlank String email,
            @NotBlank String code
    ) {
    }

    public record ResendVerificationRequest(
            @Email @NotBlank String email
    ) {
    }

    public record UpdateProfileRequest(
            @NotBlank String name
    ) {
    }

    public record ChangePasswordRequest(
            @NotBlank String currentPassword,
            @NotBlank String newPassword
    ) {
    }

    public record NotificationPrefsRequest(
            boolean emailDeployments,
            boolean emailFailures,
            boolean emailWeeklyUsage
    ) {
    }
}
