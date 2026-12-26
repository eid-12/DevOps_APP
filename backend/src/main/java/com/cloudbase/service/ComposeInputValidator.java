package com.cloudbase.service;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Tenant-supplied values that are written into generated compose YAML (image name, image tag,
 * environment variable keys). Anything outside these grammars is rejected, so a value can never
 * break out of its YAML scalar and add keys such as host mounts or extra privileges.
 *
 * <p>Image grammar follows the Docker reference format: optional registry host[:port]/, lowercase
 * path components separated by '/', optional ':tag' and/or '@sha256:digest'.
 */
public final class ComposeInputValidator {

    private static final String COMPONENT = "[a-z0-9]+(?:(?:[._]|__|-+)[a-z0-9]+)*";
    private static final String REGISTRY = "(?:[a-zA-Z0-9](?:[a-zA-Z0-9-]*[a-zA-Z0-9])?(?:\\.[a-zA-Z0-9](?:[a-zA-Z0-9-]*[a-zA-Z0-9])?)*(?::[0-9]{1,5})?/)?";
    private static final String TAG = "[A-Za-z0-9_][A-Za-z0-9_.-]{0,127}";
    private static final String DIGEST = "sha256:[a-f0-9]{64}";

    private static final Pattern IMAGE = Pattern.compile(
            "^" + REGISTRY + COMPONENT + "(?:/" + COMPONENT + ")*(?::" + TAG + ")?(?:@" + DIGEST + ")?$");
    private static final Pattern IMAGE_TAG = Pattern.compile("^" + TAG + "$");
    private static final Pattern ENV_KEY = Pattern.compile("^[A-Za-z_][A-Za-z0-9_]{0,127}$");
    private static final int MAX_IMAGE_LENGTH = 255;

    private ComposeInputValidator() {
    }

    /** Image reference such as {@code nginx}, {@code nginx:1.27-alpine} or {@code ghcr.io/org/app:v1}. */
    public static String requireImage(String image) {
        if (image == null || image.length() > MAX_IMAGE_LENGTH || !IMAGE.matcher(image).matches()) {
            throw new IllegalArgumentException("Invalid image name: use a Docker reference like nginx:1.27 or org/app:v1");
        }
        requireExternalRegistryName(registryHost(image));
        return image;
    }

    // ── Registry address ──────────────────────────────────────
    // The host's Docker daemon pulls the image, so the registry part of a reference is a request the platform host
    // makes on a tenant's behalf. Docker sends plain HTTP to loopback registries and, without a dot, resolves names
    // on the host, so "127.0.0.1:9000/x" or "portainer:9000/x" would reach host-only admin ports (Portainer, NPM).
    // Only public registries are accepted: Docker Hub (no registry part), a DNS name under a real top-level domain,
    // or a public IPv4 address.

    private static final Pattern DOTTED_QUAD = Pattern.compile(
            "^(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)(\\.(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)){3}$");
    private static final Pattern TOP_LEVEL_DOMAIN = Pattern.compile("^[a-z]{2,63}$");
    private static final List<String> INTERNAL_SUFFIXES = List.of(
            "localhost", "local", "localdomain", "internal", "intranet", "lan", "home", "corp", "arpa", "test",
            "invalid", "example");
    private static final String PRIVATE_REGISTRY =
            "Images must come from a public registry (Docker Hub, ghcr.io or another public host), not a local or private address";

    /**
     * The registry host of an image reference (lowercase, without port), or null for Docker Hub. Docker reads the
     * first path component as a registry only when it holds a '.' or ':' or is "localhost".
     */
    public static String registryHost(String image) {
        int slash = image == null ? -1 : image.indexOf('/');
        if (slash < 0) return null;
        String first = image.substring(0, slash);
        if (!first.contains(".") && !first.contains(":") && !first.equals("localhost")) return null;
        int colon = first.indexOf(':');
        return (colon >= 0 ? first.substring(0, colon) : first).toLowerCase(Locale.ROOT);
    }

    /**
     * Rejects registry names that point inside the host's networks without a DNS lookup. Anything that is not a
     * dotted-quad IPv4 must end in an alphabetic top-level domain, so resolver shorthands such as "127.1",
     * "0x7f.1" or "2130706433" (all loopback to the C resolver) are refused too.
     */
    static void requireExternalRegistryName(String host) {
        if (host == null) return;
        if (DOTTED_QUAD.matcher(host).matches()) {
            if (!isPublicAddress(literal(host))) throw new IllegalArgumentException(PRIVATE_REGISTRY);
            return;
        }
        int dot = host.lastIndexOf('.');
        String tld = dot < 0 ? "" : host.substring(dot + 1);
        if (dot < 0 || !TOP_LEVEL_DOMAIN.matcher(tld).matches() || INTERNAL_SUFFIXES.contains(tld)) {
            throw new IllegalArgumentException(PRIVATE_REGISTRY);
        }
    }

    /** Resolves names to addresses; the default is the system resolver. Replaceable in tests. */
    @FunctionalInterface
    public interface Resolver {
        InetAddress[] resolve(String host) throws UnknownHostException;
    }

    /**
     * Null when the image's registry resolves only to public addresses (or is Docker Hub), otherwise the reason.
     * Catches public names that point inside, such as "127.0.0.1.nip.io". A name that does not resolve passes:
     * the pull fails on its own. Checked when an image is saved and again right before each deploy.
     */
    public static String privateRegistryProblem(String image, Resolver resolver) {
        String host;
        try {
            requireImage(image);
            host = registryHost(image);
        } catch (IllegalArgumentException e) {
            return e.getMessage();
        }
        if (host == null || DOTTED_QUAD.matcher(host).matches()) return null;
        try {
            for (InetAddress address : resolver.resolve(host)) {
                if (!isPublicAddress(address)) return PRIVATE_REGISTRY;
            }
        } catch (UnknownHostException e) {
            return null;
        }
        return null;
    }

    public static String privateRegistryProblem(String image) {
        return privateRegistryProblem(image, InetAddress::getAllByName);
    }

    /** False for loopback, private, link-local, carrier-grade NAT, multicast and other reserved ranges. */
    static boolean isPublicAddress(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
                || address.isSiteLocalAddress() || address.isMulticastAddress()) {
            return false;
        }
        byte[] b = address.getAddress();
        if (b.length == 4) {
            int a0 = b[0] & 0xff, a1 = b[1] & 0xff, a2 = b[2] & 0xff;
            return !(a0 == 0                                   // "this" network
                    || (a0 == 100 && a1 >= 64 && a1 <= 127)   // carrier-grade NAT
                    || (a0 == 192 && a1 == 0 && a2 == 0)      // IETF protocol assignments
                    || (a0 == 198 && (a1 == 18 || a1 == 19))  // benchmarking
                    || a0 >= 240);                            // reserved and broadcast
        }
        return (b[0] & 0xfe) != 0xfc;                         // IPv6 unique local fc00::/7
    }

    private static InetAddress literal(String dottedQuad) {
        try {
            return InetAddress.getByName(dottedQuad); // a numeric literal: no lookup is made
        } catch (UnknownHostException e) {
            throw new IllegalArgumentException(PRIVATE_REGISTRY);
        }
    }

    /** A port number a container can listen on. */
    public static int requireContainerPort(Object value) {
        if (!(value instanceof Number n) || n.doubleValue() != n.intValue() || n.intValue() < 1 || n.intValue() > 65535) {
            throw new IllegalArgumentException("Container port must be a whole number between 1 and 65535");
        }
        return n.intValue();
    }

    public static String requireImageTag(String tag) {
        if (tag == null || !IMAGE_TAG.matcher(tag).matches()) {
            throw new IllegalArgumentException("Invalid image tag: letters, digits, '_', '.', '-' (max 128)");
        }
        return tag;
    }

    /** Docker treats a 0 memory/CPU limit as "unlimited", so a limit must always be a real, bounded value. */
    public static final int MIN_MEMORY_MB = 32;
    public static final int MAX_MEMORY_MB = 32_768;
    public static final int MIN_CPU_MILLI = 10;
    public static final int MAX_CPU_MILLI = 16_000;
    public static final int MAX_STORAGE_GB = 1_024;

    public static void requireResourceLimits(int memoryMb, int cpuMilli, int storageGb) {
        if (memoryMb < MIN_MEMORY_MB || memoryMb > MAX_MEMORY_MB) {
            throw new IllegalArgumentException("Memory must be between " + MIN_MEMORY_MB + " and " + MAX_MEMORY_MB + " MB");
        }
        if (cpuMilli < MIN_CPU_MILLI || cpuMilli > MAX_CPU_MILLI) {
            throw new IllegalArgumentException("CPU must be between " + MIN_CPU_MILLI + " and " + MAX_CPU_MILLI + " millicores");
        }
        if (storageGb < 0 || storageGb > MAX_STORAGE_GB) {
            throw new IllegalArgumentException("Storage must be between 0 and " + MAX_STORAGE_GB + " GB");
        }
    }

    public static String requireEnvKey(String key) {
        if (key == null || !ENV_KEY.matcher(key).matches()) {
            throw new IllegalArgumentException("Invalid environment variable name: letters, digits and '_', not starting with a digit");
        }
        return key;
    }
}
