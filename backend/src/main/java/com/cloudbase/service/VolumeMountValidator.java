package com.cloudbase.service;

import org.springframework.http.HttpStatus;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Validates container-side volume mount paths.
 * Host bind path is always platform-controlled ({@code volumeRoot/user/project/service});
 * users only choose where that volume appears inside their container.
 */
public final class VolumeMountValidator {

    private static final Pattern SAFE = Pattern.compile("^/[A-Za-z0-9._][A-Za-z0-9._/-]{0,198}$");

    /** Folders of the container's own system, with everything below them. */
    private static final List<String> SYSTEM = List.of(
            "/bin", "/boot", "/dev", "/etc", "/lib", "/lib64", "/proc", "/run", "/sbin", "/sys", "/usr", "/var/run"
    );

    /**
     * Where images keep an app's own files although a system folder is above: Nginx in /usr/share/nginx/html, Apache in
     * /usr/local/apache2/htdocs, many apps in /usr/src/app. Only a folder below these can be kept, never these.
     */
    private static final List<String> APP_FILES = List.of("/usr/share", "/usr/local", "/usr/src");

    /** Programs and libraries: an empty folder in their place stops the container from starting. */
    private static final List<String> PROGRAMS = List.of(
            "/usr/local/bin", "/usr/local/sbin", "/usr/local/lib", "/usr/local/lib64", "/usr/local/libexec"
    );

    private VolumeMountValidator() {
    }

    public static String normalizeAndValidate(String raw) {
        if (!StringUtils.hasText(raw)) {
            throw bad("Mount path is required when a volume is enabled.");
        }
        String path = raw.trim().replace('\\', '/');
        while (path.contains("//")) {
            path = path.replace("//", "/");
        }
        if (path.length() > 1 && path.endsWith("/")) {
            path = path.substring(0, path.length() - 1);
        }
        if (!path.startsWith("/")) {
            throw bad("Mount path must be absolute inside the container (start with /).");
        }
        if (path.contains("..") || path.contains(":") || path.contains(" ") || path.contains("\n") || path.contains("\t")) {
            throw bad("Mount path contains illegal characters.");
        }
        if (!SAFE.matcher(path).matches()) {
            throw bad("Mount path may only use letters, digits, '.', '_', '-', and '/'.");
        }

        String lower = path.toLowerCase(Locale.ROOT);
        if (lower.equals("/") || isIn("/root", lower) || isSystem(lower)) {
            throw bad(path + " belongs to the container's system and cannot be kept. "
                    + "Choose the folder your app writes its files to, for example /data.");
        }
        return path;
    }

    private static boolean isSystem(String path) {
        if (PROGRAMS.stream().anyMatch(folder -> isIn(folder, path))) {
            return true;
        }
        return SYSTEM.stream().anyMatch(folder -> isIn(folder, path))
                && APP_FILES.stream().noneMatch(folder -> path.startsWith(folder + "/"));
    }

    private static boolean isIn(String folder, String path) {
        return path.equals(folder) || path.startsWith(folder + "/");
    }

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
