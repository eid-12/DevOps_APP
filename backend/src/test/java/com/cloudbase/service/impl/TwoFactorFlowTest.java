package com.cloudbase.service.impl;

import com.cloudbase.dto.AuthDtos.AuthResponse;
import com.cloudbase.dto.AuthDtos.LoginRequest;
import com.cloudbase.dto.AuthDtos.TwoFactorEnabledResponse;
import com.cloudbase.dto.AuthDtos.TwoFactorSetupResponse;
import com.cloudbase.email.EmailRateLimiter;
import com.cloudbase.email.EmailService;
import com.cloudbase.email.ResendProperties;
import com.cloudbase.entity.UserEntity;
import com.cloudbase.github.GitHubOAuthClient;
import com.cloudbase.github.GitHubOAuthProperties;
import com.cloudbase.github.GitHubOAuthService;
import com.cloudbase.model.AccountStatus;
import com.cloudbase.model.UserRole;
import com.cloudbase.repository.UserRepository;
import com.cloudbase.security.JwtService;
import com.cloudbase.security.LoginRateLimiter;
import com.cloudbase.security.TokenCipher;
import com.cloudbase.security.TwoFactorService;
import com.cloudbase.service.AuditService;
import com.cloudbase.service.PlanQuotaService;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.web.server.ResponseStatusException;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Enrol, sign in in two steps, replay, recovery codes, turn off, admin reset: through the real services. */
class TwoFactorFlowTest {

    private final UserRepository users = mock(UserRepository.class);
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(4);
    private final JwtService jwt = new JwtService("test-secret-that-is-long-enough-for-hs512-signing-0123456789abcdef", 3_600_000L);
    private final TwoFactorService totp = new TwoFactorService(new TokenCipher("test-secret-that-is-long-enough-for-hs512-signing-0123456789abcdef"));
    private final AuthServiceImpl auth = new AuthServiceImpl(users, jwt, encoder, mock(GitHubOAuthClient.class),
            mock(GitHubOAuthService.class), mock(GitHubOAuthProperties.class), mock(EmailService.class),
            mock(EmailRateLimiter.class), new LoginRateLimiter(), mock(ResendProperties.class), mock(PlanQuotaService.class));
    private final com.cloudbase.security.SecurityAlerts alerts = mock(com.cloudbase.security.SecurityAlerts.class);
    private final TwoFactorAuthService twoFactor = new TwoFactorAuthService(users, jwt, totp, encoder, new LoginRateLimiter(), mock(AuditService.class), alerts);
    private final UserEntity user = new UserEntity();

    TwoFactorFlowTest() {
        user.setId("u1");
        user.setName("Owner");
        user.setEmail("owner@example.com");
        user.setRole(UserRole.USER);
        user.setAccountStatus(AccountStatus.ACTIVE);
        user.setEmailVerified(true);
        user.setPasswordHash(encoder.encode("Owner-Pass!1"));
        when(users.lockById("u1")).thenReturn(Optional.of(user));
        when(users.findById("u1")).thenReturn(Optional.of(user));
        when(users.findByEmail(anyString())).thenReturn(Optional.of(user));
        when(users.save(any(UserEntity.class))).thenAnswer(i -> i.getArgument(0));
    }

    /** The code an authenticator app shows now (independent HOTP implementation). */
    private static String appCode(String base32, long stepOffset) throws Exception {
        String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
        java.io.ByteArrayOutputStream key = new java.io.ByteArrayOutputStream();
        int buffer = 0, bits = 0;
        for (char c : base32.toCharArray()) {
            buffer = (buffer << 5) | alphabet.indexOf(c);
            bits += 5;
            if (bits >= 8) { key.write((buffer >> (bits - 8)) & 0xff); bits -= 8; }
        }
        Mac mac = Mac.getInstance("HmacSHA1");
        mac.init(new SecretKeySpec(key.toByteArray(), "HmacSHA1"));
        byte[] h = mac.doFinal(ByteBuffer.allocate(8).putLong(System.currentTimeMillis() / 1000 / 30 + stepOffset).array());
        int o = h[h.length - 1] & 0xf;
        int bin = ((h[o] & 0x7f) << 24) | ((h[o + 1] & 0xff) << 16) | ((h[o + 2] & 0xff) << 8) | (h[o + 3] & 0xff);
        return String.format("%06d", bin % 1_000_000);
    }

    private TwoFactorEnabledResponse enrol() throws Exception {
        TwoFactorSetupResponse setup = twoFactor.setup(user);
        assertFalse(user.isTotpEnabled(), "not active before a code confirms it");
        return twoFactor.enable(user, "Owner-Pass!1", appCode(setup.secret(), 0)); // current window: still valid if the clock ticks over
    }

    @Test
    void everySensitiveChangeAlertsTheOwner() throws Exception {
        TwoFactorEnabledResponse on = enrol();
        org.mockito.Mockito.verify(alerts).send(user, com.cloudbase.security.SecurityAlerts.Event.TWO_FACTOR_ON);
        AuthResponse first = auth.login(new LoginRequest("owner@example.com", "Owner-Pass!1"));
        twoFactor.completeSignIn(first.twoFactorToken(), on.recoveryCodes().get(0));
        org.mockito.Mockito.verify(alerts).send(org.mockito.ArgumentMatchers.eq(user),
                org.mockito.ArgumentMatchers.eq(com.cloudbase.security.SecurityAlerts.Event.RECOVERY_CODE_USED),
                org.mockito.ArgumentMatchers.contains("9 recovery codes"));
        twoFactor.disable(user, "Owner-Pass!1", on.recoveryCodes().get(1));
        org.mockito.Mockito.verify(alerts).send(user, com.cloudbase.security.SecurityAlerts.Event.TWO_FACTOR_OFF);
    }

    @Test
    void enrollingNeedsARealCodeAndEndsOtherSessions() throws Exception {
        TwoFactorSetupResponse setup = twoFactor.setup(user);
        assertThrows(ResponseStatusException.class, () -> twoFactor.enable(user, "Owner-Pass!1", "000000"));
        String before = jwt.generateToken("u1", "USER", user.getSessionVersion());
        TwoFactorEnabledResponse on = twoFactor.enable(user, "Owner-Pass!1", appCode(setup.secret(), 0));
        assertTrue(user.isTotpEnabled());
        assertEquals(10, on.recoveryCodes().size());
        assertNotNull(on.session().token());
        assertFalse(jwt.isCurrentSession(jwt.parseToken(before), user.getSessionVersion()), "older sessions ended");
        assertTrue(on.session().user().twoFactorEnabled());
    }

    @Test
    void aStolenSessionCannotEnrolItsOwnPhone() throws Exception {
        TwoFactorSetupResponse setup = twoFactor.setup(user);
        String code = appCode(setup.secret(), 0);
        assertThrows(ResponseStatusException.class, () -> twoFactor.enable(user, "wrong-password", code));
        assertThrows(ResponseStatusException.class, () -> twoFactor.enable(user, null, code));
        assertFalse(user.isTotpEnabled());
    }

    @Test
    void signInNeedsTheCodeAfterThePassword() throws Exception {
        enrol();
        String secret = totp.open(user.getTotpSecret());
        AuthResponse first = auth.login(new LoginRequest("owner@example.com", "Owner-Pass!1"));
        assertTrue(first.twoFactorRequired());
        assertNull(first.token(), "no session from the password alone");
        assertNull(first.user(), "nothing about the account before the code");
        // The challenge token is no session: the API filter and the WebSocket refuse tokens with a purpose.
        assertEquals("two_factor", jwt.parseToken(first.twoFactorToken()).get("purpose", String.class));

        assertThrows(ResponseStatusException.class, () -> twoFactor.completeSignIn(first.twoFactorToken(), "123456"));
        AuthResponse done = twoFactor.completeSignIn(first.twoFactorToken(), appCode(secret, 1));
        assertNotNull(done.token());
        // The same code again (e.g. read over a shoulder) is refused.
        assertThrows(ResponseStatusException.class, () -> twoFactor.completeSignIn(first.twoFactorToken(), appCode(secret, 1)));
        // A forged or other-purpose token never works.
        assertThrows(ResponseStatusException.class, () -> twoFactor.completeSignIn(done.token(), appCode(secret, 1)));
        assertThrows(ResponseStatusException.class,
                () -> twoFactor.completeSignIn(jwt.generatePasswordResetToken("u1", user.getSessionVersion()), appCode(secret, 1)));
    }

    @Test
    void guessingCodesLocksOut() throws Exception {
        enrol();
        String secret = totp.open(user.getTotpSecret());
        // A code that is wrong in every window the server accepts (never a lucky match).
        java.util.Set<String> valid = new java.util.HashSet<>();
        for (int k = -2; k <= 2; k++) valid.add(appCode(secret, k));
        String wrong = "000000";
        for (int n = 0; valid.contains(wrong); n++) wrong = String.format("%06d", n);
        final String guess = wrong;
        AuthResponse first = auth.login(new LoginRequest("owner@example.com", "Owner-Pass!1"));
        int locked = 0;
        for (int i = 0; i < 9; i++) {
            ResponseStatusException e = assertThrows(ResponseStatusException.class,
                    () -> twoFactor.completeSignIn(first.twoFactorToken(), guess));
            if (e.getStatusCode().value() == 429) locked++;
        }
        assertTrue(locked >= 1, "locked after repeated wrong codes");
    }

    @Test
    void aRecoveryCodeWorksOnceInsteadOfThePhone() throws Exception {
        TwoFactorEnabledResponse on = enrol();
        String code = on.recoveryCodes().get(0);
        AuthResponse first = auth.login(new LoginRequest("owner@example.com", "Owner-Pass!1"));
        AuthResponse done = twoFactor.completeSignIn(first.twoFactorToken(), code);
        assertNotNull(done.token());
        assertTrue(done.message().contains("9 left"), done.message());
        AuthResponse again = auth.login(new LoginRequest("owner@example.com", "Owner-Pass!1"));
        assertThrows(ResponseStatusException.class, () -> twoFactor.completeSignIn(again.twoFactorToken(), code));
    }

    @Test
    void turningItOffNeedsPasswordAndCode() throws Exception {
        enrol();
        String secret = totp.open(user.getTotpSecret());
        assertThrows(ResponseStatusException.class, () -> twoFactor.disable(user, "wrong", appCode(secret, 1)));
        assertThrows(ResponseStatusException.class, () -> twoFactor.disable(user, "Owner-Pass!1", "000000"));
        assertTrue(user.isTotpEnabled());
        twoFactor.disable(user, "Owner-Pass!1", appCode(secret, 1));
        assertFalse(user.isTotpEnabled());
        assertNull(user.getTotpSecret());
        assertNotNull(auth.login(new LoginRequest("owner@example.com", "Owner-Pass!1")).token(), "password alone again");
    }

    @Test
    void anotherAdminCanResetALostPhoneButNotTheirOwn() throws Exception {
        enrol();
        UserEntity admin = new UserEntity();
        admin.setId("admin-1");
        admin.setRole(UserRole.ADMIN);
        int sv = user.getSessionVersion();
        twoFactor.adminReset(admin, "u1");
        assertFalse(user.isTotpEnabled());
        assertEquals(sv + 1, user.getSessionVersion(), "the user's sessions end");
        UserEntity self = new UserEntity();
        self.setId("u1");
        assertThrows(ResponseStatusException.class, () -> twoFactor.adminReset(self, "u1"));
    }
}
