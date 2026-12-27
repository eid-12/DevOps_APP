package com.cloudbase.entity;

import com.cloudbase.model.AccountStatus;
import com.cloudbase.model.UserRole;
import com.cloudbase.security.GitHubTokenConverter;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.Instant;

@Entity
@DynamicUpdate // only changed columns: concurrent writers do not undo each other's fields
@Table(name = "users")
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class UserEntity {

    @Id
    @Column(length = 36)
    private String id;

    @Column(nullable = false)
    private String name;

    @Column(nullable = false, unique = true)
    private String email;

    @Column(nullable = false)
    private String passwordHash;

    /** Incremented on password change/reset; session tokens and reset links issued earlier stop working. */
    @Column(name = "session_version", nullable = false)
    @Builder.Default
    private int sessionVersion = 0;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private UserRole role;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private AccountStatus accountStatus;

    @Column(nullable = false)
    private boolean deploymentEnabled;

    @Column(nullable = false)
    @Builder.Default
    private boolean emailVerified = false;

    /** 6-digit signup code (cleared after verify). */
    @Column(length = 20)
    private String emailVerificationCode;

    private Instant emailVerificationExpiresAt;

    /** Step 1 GitHub link - OAuth token arrives in Step 2 */
    private String githubUsername;
    private String githubAvatarUrl;
    private String githubDisplayName;
    private Instant githubConnectedAt;
    /** Comma-separated scopes, e.g. read:user,repo */
    private String githubScopes;
    /** Encrypted at rest (AES-GCM); plain here. See {@link com.cloudbase.security.TokenCipher}. */
    @Column(length = 2048)
    @Convert(converter = GitHubTokenConverter.class)
    private String githubAccessToken;

    @Column(nullable = false)
    @Builder.Default
    private boolean onboardingDismissed = false;

    @Column(nullable = false)
    @Builder.Default
    private boolean notifyEmailDeployments = true;

    @Column(nullable = false)
    @Builder.Default
    private boolean notifyEmailFailures = true;

    @Column(nullable = false)
    @Builder.Default
    private boolean notifyEmailWeeklyUsage = false;

    /**
     * Optional vanity slug on the platform base domain (one per account),
     * e.g. "acme" → acme.{baseDomain}. Null means user has not claimed one.
     */
    @Column(length = 63)
    private String vanitySlug;

    /** Service currently holding the vanity FQDN as its platform subdomain. */
    @Column(length = 36)
    private String vanityServiceId;

    /** Authenticator secret, encrypted (see TwoFactorService); set while enrolling, active once totpEnabled. */
    @Column(name = "totp_secret", length = 512)
    private String totpSecret;

    @Column(name = "totp_enabled", nullable = false)
    @Builder.Default
    private boolean totpEnabled = false;

    /** Last accepted 30-second step: a code is never accepted twice. */
    @Column(name = "totp_last_step", nullable = false)
    @Builder.Default
    private long totpLastStep = 0;

    /** SHA-256 hashes of unused one-time recovery codes, comma separated. */
    @Column(name = "totp_recovery_codes", columnDefinition = "TEXT")
    private String totpRecoveryCodes;

    @CreationTimestamp
    private Instant createdAt;

    @UpdateTimestamp
    private Instant updatedAt;
}
