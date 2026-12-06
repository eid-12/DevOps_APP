package com.cloudbase.security;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TwoFactorServiceTest {

    private static final TokenCipher CIPHER = new TokenCipher("test-secret-that-is-long-enough-for-hs512-signing-0123456789abcdef");
    /** RFC 6238 appendix B, SHA1 seed "12345678901234567890". */
    private static final String RFC_SECRET = TwoFactorService.base32("12345678901234567890".getBytes(StandardCharsets.US_ASCII));

    private static TwoFactorService at(long epochSecond) {
        return new TwoFactorService(CIPHER, Clock.fixed(Instant.ofEpochSecond(epochSecond), ZoneOffset.UTC));
    }

    @Test
    void codesMatchTheRfcTestVectors() {
        assertEquals("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ", RFC_SECRET);
        // RFC values are 8 digits; authenticator apps show the last 6.
        long[][] vectors = {{59, 287082}, {1111111109, 81804}, {1111111111, 50471}, {1234567890, 5924}, {2000000000, 279037}};
        for (long[] v : vectors) {
            TwoFactorService s = at(v[0]);
            String code = String.format("%06d", v[1]);
            assertEquals(v[0] / 30, s.acceptedStep(RFC_SECRET, code, 0), "t=" + v[0]);
        }
    }

    @Test
    void aCodeIsAcceptedOnceAndOnlyNearItsTime() {
        TwoFactorService s = at(1111111109);
        long step = s.acceptedStep(RFC_SECRET, "081804", 0);
        assertTrue(step > 0);
        assertEquals(-1, s.acceptedStep(RFC_SECRET, "081804", step), "replayed code");
        // One step of clock drift either way is fine; ten minutes later the same code is dead.
        assertEquals(step, at(1111111109 + 30).acceptedStep(RFC_SECRET, "081804", 0));
        assertEquals(-1, at(1111111109 + 600).acceptedStep(RFC_SECRET, "081804", 0));
    }

    @Test
    void malformedCodesAreRefusedAndSpacesAreForgiven() {
        TwoFactorService s = at(1111111109);
        for (String bad : List.of("", "12345", "1234567", "abcdef", "08180a", "000000")) {
            assertEquals(-1, s.acceptedStep(RFC_SECRET, bad, 0), bad);
        }
        assertTrue(s.acceptedStep(RFC_SECRET, "081 804", 0) > 0);
        assertEquals(-1, s.acceptedStep(null, "081804", 0));
    }

    @Test
    void secretsAreRandomStoredEncryptedAndRoundTrip() {
        TwoFactorService s = new TwoFactorService(CIPHER);
        String a = s.newSecret(), b = s.newSecret();
        assertNotEquals(a, b);
        assertEquals(32, a.length()); // 160 bits
        String sealed = s.seal(a);
        assertTrue(sealed.startsWith(TokenCipher.PREFIX));
        assertFalse(sealed.contains(a));
        assertEquals(a, s.open(sealed));
        assertNull(s.open(CIPHER.encrypt(a, "another-label")), "sealed for another purpose");
        assertTrue(s.otpauthUri("me@example.com", a).startsWith("otpauth://totp/CloudBase%3Ame%40example.com?secret=" + a + "&issuer=CloudBase"));
    }

    @Test
    void recoveryCodesWorkOnceEach() {
        TwoFactorService s = new TwoFactorService(CIPHER);
        List<String> codes = s.newRecoveryCodes();
        assertEquals(10, codes.size());
        assertEquals(10, new HashSet<>(codes).size());
        String stored = String.join(",", codes.stream().map(TwoFactorService::hashRecoveryCode).toList());
        assertFalse(stored.contains(codes.get(0)));
        String left = TwoFactorService.consumeRecoveryCode(stored, codes.get(3).toUpperCase().replace("-", " "));
        assertEquals(9, left.split(",").length);
        assertNull(TwoFactorService.consumeRecoveryCode(left, codes.get(3)), "second use");
        assertNull(TwoFactorService.consumeRecoveryCode(left, "not-a-code"));
        assertNull(TwoFactorService.consumeRecoveryCode("", codes.get(0)));
    }
}
