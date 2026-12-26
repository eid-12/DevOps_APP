package com.cloudbase.service.admin;

import org.springframework.http.HttpStatus;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

import static com.cloudbase.service.PlatformSettingsService.BASE_DOMAIN;
import static com.cloudbase.service.PlatformSettingsService.CF_ACCESS_CLIENT_SECRET;
import static com.cloudbase.service.PlatformSettingsService.NPM_PASSWORD;
import static com.cloudbase.service.PlatformSettingsService.NPM_URL;
import static com.cloudbase.service.PlatformSettingsService.PORTAINER_API_KEY;
import static com.cloudbase.service.PlatformSettingsService.PORTAINER_URL;
import static com.cloudbase.service.PlatformSettingsService.PUBLIC_API_URL;
import static com.cloudbase.service.PlatformSettingsService.VOLUME_ROOT;

/** What an administrator may not save: values that would damage the host or hand its credentials to someone else. */
final class HostingSettingsRules {

    private static final Pattern SAFE_FOLDER = Pattern.compile("^(/[A-Za-z0-9._-]+)+$");
    private static final Pattern DOT_SEGMENT = Pattern.compile("/\\.{1,2}(/|$)");
    private static final List<String> SYSTEM_FOLDERS = List.of("/bin", "/boot", "/dev", "/etc", "/lib", "/lib64", "/proc",
            "/root", "/run", "/sbin", "/sys", "/usr", "/var/run", "/var/lib/docker", "/var/lib/containerd", "/home");
    private static final Pattern HOSTNAME = Pattern.compile("^([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,63}$");
    private static final Pattern HTTPS_URL =
            Pattern.compile("^https://[A-Za-z0-9.-]+(:[0-9]{1,5})?(/[A-Za-z0-9._~/-]*)?$");
    private static final Pattern LOCAL_URL =
            Pattern.compile("^http://(localhost|127\\.0\\.0\\.1)(:[0-9]{1,5})?(/.*)?$");

    private HostingSettingsRules() {
    }

    /** @param current reads the value in use of a setting */
    static void check(Map<String, String> changes, UnaryOperator<String> current) {
        requireSafeValues(changes);
        requireCredentialsForNewDestinations(changes, current);
    }

    private static void requireSafeValues(Map<String, String> changes) {
        String folder = changes.get(VOLUME_ROOT);
        if (folder != null && !isSafeFolder(folder)) {
            throw refused("Volume root must be a dedicated absolute folder such as /var/lib/cloudbase/users, not a system path.");
        }
        String domain = changes.get(BASE_DOMAIN);
        if (domain != null && !HOSTNAME.matcher(domain.toLowerCase(Locale.ROOT)).matches()) {
            throw refused("Base domain must be a hostname such as cloudbase.website.");
        }
        String api = changes.get(PUBLIC_API_URL);
        if (api != null && !HTTPS_URL.matcher(api).matches() && !LOCAL_URL.matcher(api).matches()) {
            throw refused("Public API URL must be an https:// address.");
        }
    }

    private static boolean isSafeFolder(String folder) {
        return SAFE_FOLDER.matcher(folder).matches() && !DOT_SEGMENT.matcher(folder).find()
                && SYSTEM_FOLDERS.stream().noneMatch(system -> folder.equals(system) || folder.startsWith(system + "/"));
    }

    /**
     * The API sends its credentials to whatever address is configured. Changing an address therefore needs them typed
     * again in the same save: someone holding only a stolen admin session cannot have them sent to a server of
     * their own.
     */
    private static void requireCredentialsForNewDestinations(Map<String, String> changes, UnaryOperator<String> current) {
        boolean portainerMoves = moves(PORTAINER_URL, changes, current);
        boolean npmMoves = moves(NPM_URL, changes, current);
        if (portainerMoves && isKept(PORTAINER_API_KEY, changes, current)) {
            throw refused("Re-enter the Portainer API key when you change the Portainer URL.");
        }
        if (npmMoves && isKept(NPM_PASSWORD, changes, current)) {
            throw refused("Re-enter the NPM password when you change the NPM URL.");
        }
        if ((portainerMoves || npmMoves) && isKept(CF_ACCESS_CLIENT_SECRET, changes, current)) {
            throw refused("Re-enter the Cloudflare Access client secret when you change the Portainer or NPM URL.");
        }
    }

    private static boolean moves(String url, Map<String, String> changes, UnaryOperator<String> current) {
        return changes.containsKey(url) && !comparable(changes.get(url)).equals(comparable(current.apply(url)));
    }

    private static boolean isKept(String secret, Map<String, String> changes, UnaryOperator<String> current) {
        return !changes.containsKey(secret) && StringUtils.hasText(current.apply(secret));
    }

    private static String comparable(String url) {
        return StringUtils.trimTrailingCharacter(url.trim().toLowerCase(Locale.ROOT), '/');
    }

    private static ResponseStatusException refused(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
