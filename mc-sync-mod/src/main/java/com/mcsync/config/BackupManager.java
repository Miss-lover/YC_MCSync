package com.mcsync.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.mcsync.importer.EnvironmentImporter;
import com.mcsync.validator.PathValidator;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

public class BackupManager {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    public static final int MAX_BACKUPS = 5;

    public static class BackupMeta {
        public String backupId;
        public String createdAt;
        public int modCount;
        public int resourcePackCount;
        public int shaderPackCount;
        public int configCount;
        public List<String> overwrittenFiles = new ArrayList<>();
        public List<String> addedFiles = new ArrayList<>();
    }

    public record BackupSummary(
            Path dir,
            BackupMeta meta
    ) {}

    public static void writeMeta(Path backupDir, BackupMeta meta) {
        try {
            Files.createDirectories(backupDir);
            Files.writeString(backupDir.resolve("backup-meta.json"), GSON.toJson(meta), StandardCharsets.UTF_8);
        } catch (IOException ignored) {
        }
    }

    public static List<BackupSummary> listRecentBackups(Path gameDir) {
        List<BackupSummary> result = new ArrayList<>();
        Path bDir = YcStorage.backupsDir(gameDir);
        if (!Files.isDirectory(bDir)) return result;

        try (Stream<Path> s = Files.list(bDir)) {
            List<Path> dirs = s.filter(Files::isDirectory)
                    .sorted(Comparator.comparing((Path p) -> p.toFile().lastModified()).reversed())
                    .toList();
            for (Path dir : dirs) {
                Path metaPath = dir.resolve("backup-meta.json");
                BackupMeta meta = null;
                if (Files.isRegularFile(metaPath)) {
                    try {
                        meta = GSON.fromJson(Files.readString(metaPath, StandardCharsets.UTF_8), BackupMeta.class);
                    } catch (Exception ignored) {
                    }
                }
                if (meta != null) {
                    result.add(new BackupSummary(dir, meta));
                }
                if (result.size() >= MAX_BACKUPS) break;
            }
        } catch (IOException ignored) {
        }
        return result;
    }

    public static EnvironmentImporter.ImportResult restoreBackup(Path gameDir, BackupSummary summary) {
        BackupMeta meta = summary.meta();
        Path backupDir = summary.dir();
        Path pendingDir = YcStorage.pendingDir(gameDir);
        Path prelaunchDir = YcStorage.rootDir(gameDir).resolve("pending_prelaunch");

        int restored = 0;
        int removedAdded = 0;
        int failed = 0;
        int stagedLocked = 0;

        try {
            // 1. Remove files that were newly added during that import
            if (meta.addedFiles != null) {
                for (String rel : meta.addedFiles) {
                    try {
                        Path target = PathValidator.resolveSafeZipTarget(gameDir, rel);
                        if (Files.isRegularFile(target)) {
                            Files.deleteIfExists(target);
                            removedAdded++;
                        }
                    } catch (Exception e) {
                        failed++;
                    }
                }
            }

            // 2. Restore backed-up files
            if (meta.overwrittenFiles != null) {
                for (String rel : meta.overwrittenFiles) {
                    try {
                        Path src = PathValidator.resolveSafeZipTarget(backupDir, rel);
                        Path dst = PathValidator.resolveSafeZipTarget(gameDir, rel);
                        if (!Files.isRegularFile(src)) continue;

                        if ("options.txt".equals(rel) || "servers.dat".equals(rel)) {
                            Path preTarget = PathValidator.resolveSafeZipTarget(prelaunchDir, rel);
                            Files.createDirectories(preTarget.getParent());
                            Files.copy(src, preTarget, StandardCopyOption.REPLACE_EXISTING);
                        }

                        Files.createDirectories(dst.getParent());
                        try {
                            Files.copy(src, dst, StandardCopyOption.REPLACE_EXISTING);
                            restored++;
                        } catch (IOException lockedEx) {
                            Path pendingTarget = PathValidator.resolveSafeZipTarget(pendingDir, rel);
                            Files.createDirectories(pendingTarget.getParent());
                            Files.copy(src, pendingTarget, StandardCopyOption.REPLACE_EXISTING);
                            stagedLocked++;
                            restored++;
                        }
                    } catch (Exception e) {
                        failed++;
                    }
                }
            }

            if (stagedLocked > 0) {
                EnvironmentImporter.registerJavaExitApplyHook(gameDir, pendingDir);
            }
            return new EnvironmentImporter.ImportResult(true, "", restored, removedAdded, failed, backupDir);
        } catch (Exception e) {
            return new EnvironmentImporter.ImportResult(false, "还原失败: " + e.getMessage(), restored, removedAdded, failed, backupDir);
        }
    }
}
