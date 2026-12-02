package com.mcsync.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

public class YcStorage {
    private static final DateTimeFormatter LOG_TS =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault());

    public static Path rootDir(Path gameDir) {
        return gameDir.resolve("YC_MCSync");
    }

    public static Path backupsDir(Path gameDir) {
        return rootDir(gameDir).resolve("backups");
    }

    public static Path tempDir(Path gameDir) {
        return rootDir(gameDir).resolve("temp");
    }

    public static Path pendingDir(Path gameDir) {
        return rootDir(gameDir).resolve("pending_apply");
    }

    public static Path stagingDir(Path gameDir) {
        return rootDir(gameDir).resolve("staging");
    }

    public static void ensureRootExists(Path gameDir) throws IOException {
        Files.createDirectories(rootDir(gameDir));
        Files.createDirectories(backupsDir(gameDir));
    }

    public static void appendHistory(Path gameDir, String action, String code, String detail) {
        try {
            Files.createDirectories(rootDir(gameDir));
            Path historyFile = rootDir(gameDir).resolve("history.txt");
            String line = String.format("[%s] %s | 迁移码: %s | %s%n",
                    LOG_TS.format(Instant.now()), action, code, detail);
            Files.writeString(historyFile, line, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException ignored) {
        }
    }

    public static void pruneOldBackups(Path gameDir, int keepCount) {
        Path bDir = backupsDir(gameDir);
        if (!Files.isDirectory(bDir)) return;
        try (Stream<Path> s = Files.list(bDir)) {
            List<Path> dirs = s.filter(Files::isDirectory)
                    .sorted(Comparator.comparing((Path p) -> p.toFile().lastModified()).reversed())
                    .toList();
            for (int i = keepCount; i < dirs.size(); i++) {
                deleteRecursively(dirs.get(i));
            }
        } catch (IOException ignored) {
        }
    }

    public static void deleteRecursively(Path target) {
        if (target == null || !Files.exists(target)) return;
        try (Stream<Path> walk = Files.walk(target)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                }
            });
        } catch (IOException ignored) {
        }
    }
}
