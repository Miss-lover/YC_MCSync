package com.mcsync.validator;

import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

public class PathValidator {

    private static final List<String> FORBIDDEN_ROOT_DIRS = List.of(
            "saves/",
            "logs/",
            "crash-reports/",
            "screenshots/",
            "replay_recordings/",
            "flashback/",
            "essential/",
            "yc_mcsync/",
            "mc-sync/",
            "assets/",
            "libraries/",
            "versions/",
            "natives/",
            "runtime/",
            "jre/",
            "pcl/",
            "hmcl/"
    );

    private static final List<String> FORBIDDEN_FRAGMENTS = List.of(
            "launcher_accounts",
            "launcher_profiles",
            "usercache.json",
            "usernamecache.json",
            "realms_persistence",
            "command_history.txt",
            ".token",
            ".auth",
            "customskinloader/caches/",
            "/caches/",
            "/cache/"
    );

    private static final List<String> FORBIDDEN_EXTENSIONS = List.of(
            ".lock",
            ".lck",
            ".tmp",
            ".log"
    );

    public static boolean isSafeSyncRelativePath(String rawRelativePath) {
        if (rawRelativePath == null || rawRelativePath.isBlank()) {
            return false;
        }
        String normalized = rawRelativePath.replace('\\', '/');
        if (normalized.startsWith("/") || normalized.contains("..") || normalized.contains(":")) {
            return false;
        }
        // Skip hidden system/launcher directories like .fabric/, .mixin.out/, .git/
        if (normalized.startsWith(".")) {
            return false;
        }

        String lower = normalized.toLowerCase(Locale.ROOT);
        for (String dir : FORBIDDEN_ROOT_DIRS) {
            if (lower.startsWith(dir)) {
                return false;
            }
        }
        for (String fragment : FORBIDDEN_FRAGMENTS) {
            if (lower.contains(fragment)) {
                return false;
            }
        }
        for (String ext : FORBIDDEN_EXTENSIONS) {
            if (lower.endsWith(ext)) {
                return false;
            }
        }
        return true;
    }

    public static Path resolveSafeZipTarget(Path targetRoot, String entryName) {
        String normalizedEntry = entryName.replace('\\', '/');
        if (!isSafeSyncRelativePath(normalizedEntry)) {
            throw new SecurityException("Blocked unsafe or disallowed zip entry: " + entryName);
        }
        Path root = targetRoot.toAbsolutePath().normalize();
        Path resolved = root.resolve(normalizedEntry).normalize();
        if (!resolved.startsWith(root)) {
            throw new SecurityException("Zip Slip attempt detected: " + entryName);
        }
        return resolved;
    }
}
