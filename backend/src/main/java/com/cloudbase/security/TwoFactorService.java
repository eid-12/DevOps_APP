package com.cloudbase.security;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayOutputStream;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

/**
 * Authenticator-app codes (TOTP, RFC 6238: HMAC-SHA1, 6 digits, 30-second steps), as every authenticator app
 * (Google Authenticator, Microsoft Authenticator, 1Password, Authy) expects. Written here instead of pulled from a
 * package: it is short, and it handles sign-in secrets.
 *
 * <p>Secrets are stored encrypted with {@link TokenCipher} under their own label. A code is accepted for the
 * current step and one step either side (clock drift), never for a step at or before the last one accepted, so a
 * code seen over someone's shoulder cannot be replayed. Recovery codes are stored only as SHA-256 hashes (they are
 * long random values, so a plain hash is enough) and each works once.
 */
@Component
public class TwoFactorService {

    public static final int DIGITS = 6;
    public static final long STEP_SECONDS = 30;
    private static final String LABEL = "cloudbase/totp-secret";
    private static final String BASE32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final TokenCipher cipher;
    private final Clock clock;

    @Autowired
    public TwoFactorService(TokenCipher cipher) {
        this(cipher, Clock.systemUTC());
    }

    TwoFactorService(TokenCipher cipher, Clock clock) {
        this.cipher = cipher;
        this.clock = clock;
    }

    /** A new 160-bit secret, Base32 as authenticator apps show and accept it. */
    public String newSecret() {
        byte[] raw = new byte[20];
        RANDOM.nextBytes(raw);
        return base32(raw);
    }

    public String seal(String base32Secret) {
        return cipher.encrypt(base32Secret, LABEL);
    }

    /** The Base32 secret, or null when it cannot be read (e.g. JWT_SECRET rotated). */
    public String open(String stored) {
        return stored == null ? null : cipher.decrypt(stored, LABEL);
    }

    /** otpauth:// link: scanned as a QR code, or opened on a phone, it adds the account to an authenticator app. */
    public String otpauthUri(String accountEmail, String base32Secret) {
        String label = enc("CloudBase:" + accountEmail);
        return "otpauth://totp/" + label + "?secret=" + base32Secret + "&issuer=CloudBase&algorithm=SHA1&digits="
                + DIGITS + "&period=" + STEP_SECONDS;
    }

    /**
     * The 30-second step this code belongs to, or -1 when it is wrong or not newer than {@code lastStep}.
     * The caller stores the returned step as the new last step.
     */
    public long acceptedStep(String base32Secret, String code, long lastStep) {
        if (base32Secret == null || code == null) return -1;
        String digits = code.replaceAll("[\\s-]", "");
        if (!digits.matches("\\d{" + DIGITS + "}")) return -1;
        byte[] key = unbase32(base32Secret);
        long now = clock.instant().getEpochSecond() / STEP_SECONDS;
        long found = -1;
        for (long step = now - 1; step <= now + 1; step++) {
            // Every candidate is computed and compared, so timing does not reveal which window matched.
            boolean match = MessageDigest.isEqual(
                    hotp(key, step).getBytes(StandardCharsets.US_ASCII), digits.getBytes(StandardCharsets.US_ASCII));
            if (match && step > lastStep && found < 0) found = step;
        }
        return found;
    }

    /** Ten one-time recovery codes like {@code k7q2-9xmd-4hpa}, shown to the user once. */
    public List<String> newRecoveryCodes() {
        List<String> codes = new ArrayList<>();
        String alphabet = "abcdefghjkmnpqrstuvwxyz23456789"; // no 0/o, 1/l/i
        for (int i = 0; i < 10; i++) {
            StringBuilder sb = new StringBuilder();
            for (int j = 0; j < 12; j++) {
                if (j > 0 && j % 4 == 0) sb.append('-');
                sb.append(alphabet.charAt(RANDOM.nextInt(alphabet.length())));
            }
            codes.add(sb.toString());
        }
        return codes;
    }

    public static String hashRecoveryCode(String code) {
        String normalized = code == null ? "" : code.trim().toLowerCase(Locale.ROOT).replaceAll("[\\s-]", "");
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(("cloudbase-recovery:" + normalized).getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * The stored hash list without the code that was used, or null when the code is not one of them.
     * Compared in constant time against every entry.
     */
    public static String consumeRecoveryCode(String storedHashes, String code) {
        if (storedHashes == null || storedHashes.isBlank() || code == null) return null;
        byte[] want = hashRecoveryCode(code).getBytes(StandardCharsets.US_ASCII);
        List<String> left = new ArrayList<>();
        boolean used = false;
        for (String h : storedHashes.split(",")) {
            boolean match = MessageDigest.isEqual(h.getBytes(StandardCharsets.US_ASCII), want);
            if (match && !used) used = true;
            else if (!h.isBlank()) left.add(h);
        }
        return used ? String.join(",", left) : null;
    }

    String hotp(byte[] key, long counter) {
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(key, "HmacSHA1"));
            byte[] h = mac.doFinal(ByteBuffer.allocate(8).putLong(counter).array());
            int o = h[h.length - 1] & 0x0f;
            int bin = ((h[o] & 0x7f) << 24) | ((h[o + 1] & 0xff) << 16) | ((h[o + 2] & 0xff) << 8) | (h[o + 3] & 0xff);
            return String.format("%0" + DIGITS + "d", bin % 1_000_000);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    static String base32(byte[] data) {
        StringBuilder sb = new StringBuilder();
        int buffer = 0, bits = 0;
        for (byte b : data) {
            buffer = (buffer << 8) | (b & 0xff);
            bits += 8;
            while (bits >= 5) {
                sb.append(BASE32.charAt((buffer >> (bits - 5)) & 31));
                bits -= 5;
            }
        }
        if (bits > 0) sb.append(BASE32.charAt((buffer << (5 - bits)) & 31));
        return sb.toString();
    }

    static byte[] unbase32(String text) {
        String s = text.toUpperCase(Locale.ROOT).replaceAll("[\\s=]", "");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int buffer = 0, bits = 0;
        for (char c : s.toCharArray()) {
            int v = BASE32.indexOf(c);
            if (v < 0) throw new IllegalArgumentException("Not Base32");
            buffer = (buffer << 5) | v;
            bits += 5;
            if (bits >= 8) {
                out.write((buffer >> (bits - 8)) & 0xff);
                bits -= 8;
            }
        }
        return out.toByteArray();
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
