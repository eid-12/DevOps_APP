package com.cloudbase.service.domain;

import java.net.IDN;
import java.util.Locale;
import java.util.regex.Pattern;

/** Syntax rules for hostnames that users bring. No state, no I/O. */
public final class Hostnames {

    private static final Pattern DNS_LABEL = Pattern.compile("^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?$");
    private static final Pattern TOP_LABEL = Pattern.compile("^([a-z]{2,63}|xn--[a-z0-9-]{1,59})$");

    private Hostnames() {
    }

    /**
     * What people paste (a URL, a trailing dot, capitals, an Arabic or other international name) becomes the plain
     * ASCII hostname that DNS and the proxy use. Other characters are kept, so validation names the problem instead
     * of silently saving a different domain.
     */
    public static String normalize(String domain) {
        String raw = domain == null ? "" : domain.trim();
        raw = raw.replaceFirst("(?i)^https?://", "");
        raw = raw.replaceAll("[/?#].*$", "");
        if (raw.endsWith(".")) raw = raw.substring(0, raw.length() - 1); // fully-qualified form
        if (raw.length() > 253) return raw.toLowerCase(Locale.ROOT); // too long either way; validation says so
        try {
            raw = IDN.toASCII(raw, IDN.USE_STD3_ASCII_RULES);
        } catch (IllegalArgumentException notAHostname) {
            // left as typed; problem() explains what is wrong
        }
        return raw.toLowerCase(Locale.ROOT);
    }

    /** What is wrong with this hostname (after {@link #normalize}); null when it is a public hostname. */
    public static String problem(String host) {
        if (host.length() > 253) {
            return "That hostname is too long (253 characters at most)";
        }
        if (host.contains(":")) {
            return "Enter the hostname without a port, like app.example.com";
        }
        if (host.startsWith("*")) {
            return "Wildcard domains are not supported. Enter one hostname, like app.example.com";
        }
        if (!host.matches("^[a-z0-9.-]+$")) {
            return "Hostnames may only use letters, digits, dots and hyphens (no spaces or symbols)";
        }
        String[] labels = host.split("\\.", -1);
        if (labels.length < 2) {
            return "Enter a full hostname like app.example.com";
        }
        for (String label : labels) {
            if (!DNS_LABEL.matcher(label).matches()) {
                return "Each part between dots must be 1-63 letters, digits or hyphens, and cannot start or end with a hyphen";
            }
        }
        if (!TOP_LABEL.matcher(labels[labels.length - 1]).matches()) {
            return "Enter a hostname under a real domain ending, like app.example.com";
        }
        return null;
    }
}
