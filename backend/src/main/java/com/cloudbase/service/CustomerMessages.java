package com.cloudbase.service;

import com.cloudbase.portainer.RegistryTrouble;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns a deploy failure into what the service owner sees (deployment page, notification, email). Raw errors stay in
 * the server log: they name internal hosts, ports, the container manager and its API paths, which help nobody fix
 * their app and tell an attacker how the platform is built. The owner gets what happened and what to do next.
 */
public final class CustomerMessages {

    static final String PLATFORM_UNREACHABLE =
            "CloudBase could not reach the server that runs your service. This is on our side, not in your app: "
                    + "try Redeploy in a few minutes.";
    static final String IMAGE_NOT_FOUND =
            "The image could not be downloaded. Check the image name and tag, and that the image is public "
                    + "(for GitHub services, that the build in GitHub Actions finished).";
    static final String REGISTRY_UNREACHABLE =
            "The registry that holds your image could not be reached, even after several tries. Try Redeploy in a few "
                    + "minutes; if it keeps failing, check the image name.";
    static final String PLATFORM_FAILED =
            "The deploy failed on our side while starting your service. Try Redeploy; if it keeps failing, "
                    + "contact support with the deployment id.";

    static final String APP_NOT_ANSWERING =
            "Your service started, but your app did not answer at its public address. Check that it listens on "
                    + "0.0.0.0 and on the container port set in Settings, then look at Logs.";

    /** "Container is exited (exit=1, ...)" from PortainerClient. */
    private static final Pattern STOPPED = Pattern.compile("container is (?:exited|dead|restarting)(?:.*?exit[= ](\\d+))?");

    private static final Pattern UNREACHABLE = Pattern.compile(
            "connection refused|getsockopt|connect timed out|read timed out|timeout|timed out|unknownhost|"
                    + "no route to host|connection reset|prematurely closed|prematureclose|broken pipe|"
                    // 52x and 530 are Cloudflare failing to reach the host (530 = tunnel down).
                    + "ssl|handshake|\\b5(?:2\\d|30)\\b|\\b50[234]\\b|bad gateway|service unavailable|gateway time");
    private static final Pattern IMAGE = Pattern.compile(
            "pull access denied|manifest unknown|manifest for .* not found|repository does not exist|"
                    + "no such image|image .* not found|failed to resolve reference .* not found|not found: manifest|requested access to the resource is denied|"
                    + "unauthorized: authentication required|invalid reference format");
    /** Traces of the platform's insides: URLs, IP:port, API paths, the container manager and proxy by name. */
    private static final Pattern INTERNAL = Pattern.compile(
            "https?://|\\b\\d{1,3}(?:\\.\\d{1,3}){3}\\b|\\[[0-9a-f:]+\\]|localhost|:\\d{2,5}\\b|/api/|portainer|"
                    + "\\bnpm\\b|nginx proxy manager|endpoint|stack|cb-proj-|getsockopt|exception|java\\.|reactor\\.",
            Pattern.CASE_INSENSITIVE);

    private CustomerMessages() {
    }

    /** @param previousRuns the version before the failed one was not touched and still serves the app */
    public static String deployFailure(String raw, boolean previousRuns) {
        String text = deployFailure(raw);
        return previousRuns ? text + " Your previous version is still running, so visitors did not notice." : text;
    }

    /** The owner-facing text for a failure with this raw message. */
    public static String deployFailure(String raw) {
        if (raw == null || raw.isBlank()) return PLATFORM_FAILED;
        // A link to the owner's own GitHub run is meant for them; it is neither internal nor an error code.
        String checked = raw.replaceAll("https://github\\.com/\\S+", "");
        String lower = checked.toLowerCase(Locale.ROOT);
        // The owner's app, not the platform: checked first, since an app answering 502 is not our outage.
        if (lower.startsWith("app ")) return APP_NOT_ANSWERING;
        Matcher stopped = STOPPED.matcher(lower);
        if (stopped.find()) {
            String code = stopped.group(1);
            return "Your service stopped right after starting" + (code != null ? " (exit code " + code + ")" : "")
                    + ". Open Logs to see what it printed, fix it, then Redeploy.";
        }
        if (RegistryTrouble.in(checked)) return REGISTRY_UNREACHABLE;
        if (IMAGE.matcher(lower).find()) return IMAGE_NOT_FOUND;
        if (UNREACHABLE.matcher(lower).find()) return PLATFORM_UNREACHABLE;
        // Messages CloudBase wrote for the owner pass through, without any "Details: <raw>" tail.
        String text = raw.replaceFirst("(?s)\\s*Details:.*$", "").trim();
        if (text.isEmpty() || INTERNAL.matcher(checked.replaceFirst("(?s)\\s*Details:.*$", "")).find()) return PLATFORM_FAILED;
        return text.length() > 400 ? text.substring(0, 400) + "…" : text;
    }
}
