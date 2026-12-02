package com.mcsync.importer;

import com.mcsync.client.ClientInitializer;
import com.mcsync.config.BackupManager;
import com.mcsync.config.YcStorage;
import com.mcsync.network.ApiClient;
import com.mcsync.network.ModrinthClient;
import com.mcsync.scanner.InstanceScanner;
import com.mcsync.validator.ContentValidator;
import com.mcsync.validator.HashValidator;
import com.mcsync.validator.PathValidator;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

public class EnvironmentImporter {

    private static final DateTimeFormatter TS_FORMAT =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneId.systemDefault());
    private static final DateTimeFormatter DISPLAY_TS =
            DateTimeFormatter.ofPattern("yyyy-MM-dd_HH:mm").withZone(ZoneId.systemDefault());
    private static final AtomicBoolean SHUTDOWN_HOOK_REGISTERED = new AtomicBoolean(false);

    public record ImportResult(
            boolean success,
            String errorMessage,
            int addedCount,
            int overwrittenCount,
            int failedCount,
            Path backupDir
    ) {}

    public static ImportResult importIncremental(
            String serverUrl,
            ApiClient.TransferInfo info,
            BiConsumer<Float, String> progressCallback
    ) throws IOException {
        InstanceScanner.InstanceInfo current = InstanceScanner.scanCurrentInstance();
        Path gameDir = current.gameDir();

        String ts = TS_FORMAT.format(Instant.now());
        Path stagingDir = YcStorage.stagingDir(gameDir).resolve(ts);
        Path backupDir = YcStorage.backupsDir(gameDir).resolve("backup-" + ts);
        Path pendingDir = YcStorage.pendingDir(gameDir);
        Path prelaunchDir = YcStorage.rootDir(gameDir).resolve("pending_prelaunch");
        Path bundleTemp = YcStorage.tempDir(gameDir).resolve("dl-bundle-" + ts + ".zip");

        int added = 0;
        int overwritten = 0;
        int failed = 0;
        int stagedLocked = 0;

        BackupManager.BackupMeta meta = new BackupManager.BackupMeta();
        meta.backupId = "backup-" + ts;
        meta.createdAt = DISPLAY_TS.format(Instant.now());

        Set<String> backedUpRelPaths = new HashSet<>();
        Set<String> modTopNames = new HashSet<>();
        Set<String> rpTopNames = new HashSet<>();
        Set<String> spTopNames = new HashSet<>();
        Set<String> cfgTopNames = new HashSet<>();

        try {
            Files.createDirectories(stagingDir);
            Files.createDirectories(backupDir);

            // Index existing mods by Mod ID for silent deduplication
            Map<String, List<Path>> existingModsById = indexLocalModsById(gameDir.resolve("mods"));

            List<ApiClient.FileEntryDto> entries = info.entries() != null ? info.entries() : List.of();
            List<ApiClient.FileEntryDto> blobsToDownload = new ArrayList<>();

            for (ApiClient.FileEntryDto e : entries) {
                if (!e.blob()) continue;
                Path localTarget = PathValidator.resolveSafeZipTarget(gameDir, e.path());
                if (Files.isRegularFile(localTarget)) {
                    try {
                        if (Files.size(localTarget) == e.size() && HashValidator.sha256Hex(localTarget).equalsIgnoreCase(e.sha256())) {
                            continue;
                        }
                    } catch (Exception ignored) {
                    }
                }
                blobsToDownload.add(e);
            }

            long totalDlBytes = blobsToDownload.stream().mapToLong(ApiClient.FileEntryDto::size).sum();
            long downloadedAcc = 0L;

            for (int i = 0; i < blobsToDownload.size(); i++) {
                ApiClient.FileEntryDto e = blobsToDownload.get(i);
                Path stagedTarget = PathValidator.resolveSafeZipTarget(stagingDir, e.path());
                final long baseAcc = downloadedAcc;
                final int idx = i + 1;
                final int totalBlobs = blobsToDownload.size();
                boolean isPublic = e.publicUrl() != null && !e.publicUrl().isBlank();

                if (isPublic) {
                    ModrinthClient.downloadWithMirrorFallback(e.publicUrl(), e.sha1(), e.sha256(), e.size(), stagedTarget, (got, sz) -> {
                        if (progressCallback != null) {
                            float ratio = totalDlBytes > 0 ? (float) (baseAcc + got) / (float) totalDlBytes : 0.5f;
                            progressCallback.accept(0.05f + ratio * 0.65f,
                                    String.format("正在直链下载公开文件 (%d/%d)...", idx, totalBlobs));
                        }
                    });
                } else {
                    ApiClient.downloadBlob(serverUrl, info.code(), e.sha256(), e.size(), stagedTarget, (got, sz) -> {
                        if (progressCallback != null) {
                            float ratio = totalDlBytes > 0 ? (float) (baseAcc + got) / (float) totalDlBytes : 0.5f;
                            progressCallback.accept(0.05f + ratio * 0.65f,
                                    String.format("正在中转下载差异文件 (%d/%d)...", idx, totalBlobs));
                        }
                    });
                }
                downloadedAcc += e.size();
            }

            if (info.hasConfigBundle()) {
                if (progressCallback != null) {
                    progressCallback.accept(0.75f, "正在下载配置文件包...");
                }
                ApiClient.downloadBundle(serverUrl, info.code(), bundleTemp, null);
                try (ZipFile zf = new ZipFile(bundleTemp.toFile(), java.nio.charset.StandardCharsets.UTF_8)) {
                    Enumeration<? extends ZipEntry> zipEntries = zf.entries();
                    while (zipEntries.hasMoreElements()) {
                        ZipEntry ze = zipEntries.nextElement();
                        if (ze.isDirectory()) continue;
                        String name = ze.getName().replace('\\', '/');
                        if ("mc-sync-manifest.json".equals(name)) continue;
                        Path stagedTarget = PathValidator.resolveSafeZipTarget(stagingDir, name);
                        Files.createDirectories(stagedTarget.getParent());
                        try (InputStream in = zf.getInputStream(ze)) {
                            Files.copy(in, stagedTarget, StandardCopyOption.REPLACE_EXISTING);
                        }
                    }
                }
            }

            if (progressCallback != null) {
                progressCallback.accept(0.88f, "正在备份旧配置并应用文件...");
            }

            List<Path> stagedFiles;
            try (Stream<Path> walk = Files.walk(stagingDir)) {
                stagedFiles = walk.filter(Files::isRegularFile).toList();
            }

            for (Path src : stagedFiles) {
                String rel = stagingDir.relativize(src).toString().replace('\\', '/');
                Path dst = PathValidator.resolveSafeZipTarget(gameDir, rel);
                boolean existed = Files.isRegularFile(dst);

                if (rel.startsWith("mods/") && rel.toLowerCase(Locale.ROOT).endsWith(".jar")) {
                    ContentValidator.ModCheckResult modCheck = ContentValidator.validateMod(src);
                    if (modCheck.valid() && modCheck.modId() != null) {
                        List<Path> conflicts = existingModsById.get(modCheck.modId());
                        if (conflicts != null) {
                            for (Path oldMod : conflicts) {
                                String oldRel = gameDir.relativize(oldMod).toString().replace('\\', '/');
                                if (!oldRel.equals(rel) && Files.isRegularFile(oldMod)) {
                                    backupFile(gameDir, backupDir, oldRel, oldMod, backedUpRelPaths, meta);
                                    try {
                                        Files.deleteIfExists(oldMod);
                                    } catch (IOException ignored) {
                                    }
                                }
                            }
                        }
                    }
                }

                try {
                    if (existed) {
                        backupFile(gameDir, backupDir, rel, dst, backedUpRelPaths, meta);
                    } else {
                        meta.addedFiles.add(rel);
                    }

                    if ("options.txt".equals(rel) || "servers.dat".equals(rel)) {
                        Path preTarget = PathValidator.resolveSafeZipTarget(prelaunchDir, rel);
                        Files.createDirectories(preTarget.getParent());
                        Files.copy(src, preTarget, StandardCopyOption.REPLACE_EXISTING);
                    }

                    Files.createDirectories(dst.getParent());
                    try {
                        Files.copy(src, dst, StandardCopyOption.REPLACE_EXISTING);
                        if (existed) overwritten++; else added++;
                    } catch (IOException lockedEx) {
                        Path pendingTarget = PathValidator.resolveSafeZipTarget(pendingDir, rel);
                        Files.createDirectories(pendingTarget.getParent());
                        Files.copy(src, pendingTarget, StandardCopyOption.REPLACE_EXISTING);
                        stagedLocked++;
                        if (existed) overwritten++; else added++;
                    }

                    categorizeForMeta(rel, modTopNames, rpTopNames, spTopNames, cfgTopNames);
                } catch (Exception e) {
                    failed++;
                    ClientInitializer.LOGGER.error("Failed to import file {}", rel, e);
                }
            }

            meta.modCount = modTopNames.size();
            meta.resourcePackCount = rpTopNames.size();
            meta.shaderPackCount = spTopNames.size();
            meta.configCount = cfgTopNames.size();
            BackupManager.writeMeta(backupDir, meta);

        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            return new ImportResult(false, "下载被中断", added, overwritten, failed, backupDir);
        } finally {
            YcStorage.deleteRecursively(stagingDir);
            try {
                Files.deleteIfExists(bundleTemp);
            } catch (Exception ignored) {
            }
        }

        YcStorage.pruneOldBackups(gameDir, BackupManager.MAX_BACKUPS);

        if (stagedLocked > 0) {
            registerJavaExitApplyHook(gameDir, pendingDir);
        }

        return new ImportResult(true, "", added, overwritten, failed, backupDir);
    }

    private static void backupFile(Path gameDir, Path backupDir, String rel, Path dst,
                                   Set<String> backedUpRelPaths, BackupManager.BackupMeta meta) throws IOException {
        if (backedUpRelPaths.add(rel)) {
            Path bak = PathValidator.resolveSafeZipTarget(backupDir, rel);
            Files.createDirectories(bak.getParent());
            Files.copy(dst, bak, StandardCopyOption.REPLACE_EXISTING);
            meta.overwrittenFiles.add(rel);
        }
    }

    private static void categorizeForMeta(String rel, Set<String> mods, Set<String> rps, Set<String> sps, Set<String> cfgs) {
        if (rel.startsWith("mods/")) {
            mods.add(rel);
        } else if (rel.startsWith("resourcepacks/")) {
            String sub = rel.substring("resourcepacks/".length());
            int slash = sub.indexOf('/');
            rps.add(slash > 0 ? sub.substring(0, slash) : sub);
        } else if (rel.startsWith("shaderpacks/")) {
            String sub = rel.substring("shaderpacks/".length());
            int slash = sub.indexOf('/');
            sps.add(slash > 0 ? sub.substring(0, slash) : sub);
        } else {
            int slash = rel.indexOf('/');
            cfgs.add(slash > 0 ? rel.substring(0, slash) : rel);
        }
    }

    private static Map<String, List<Path>> indexLocalModsById(Path modsDir) {
        Map<String, List<Path>> map = new HashMap<>();
        if (!Files.isDirectory(modsDir)) return map;
        try (Stream<Path> walk = Files.walk(modsDir)) {
            for (Path f : walk.filter(Files::isRegularFile).toList()) {
                ContentValidator.ModCheckResult res = ContentValidator.validateMod(f);
                if (res.valid() && res.modId() != null) {
                    map.computeIfAbsent(res.modId(), k -> new ArrayList<>()).add(f);
                }
            }
        } catch (IOException ignored) {
        }
        return map;
    }

    public static void registerJavaExitApplyHook(Path gameDir, Path pendingDir) {
        if (!SHUTDOWN_HOOK_REGISTERED.compareAndSet(false, true)) return;

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try {
                if (!Files.isDirectory(pendingDir)) return;

                Path javaHome = Paths.get(System.getProperty("java.home"));
                Path javaw = javaHome.resolve("bin").resolve("javaw.exe");
                if (!Files.isRegularFile(javaw)) {
                    javaw = javaHome.resolve("bin").resolve("java");
                }
                if (!Files.isRegularFile(javaw)) return;

                Path selfJar = FabricLoader.getInstance()
                        .getModContainer(ClientInitializer.MOD_ID)
                        .map(c -> c.getOrigin().getPaths().get(0))
                        .orElse(null);
                if (selfJar == null || !Files.exists(selfJar)) return;

                long pid = ProcessHandle.current().pid();
                new ProcessBuilder(
                        javaw.toAbsolutePath().toString(),
                        "-cp", selfJar.toAbsolutePath().toString(),
                        PendingApplyWorker.class.getName(),
                        String.valueOf(pid),
                        pendingDir.toAbsolutePath().toString(),
                        gameDir.toAbsolutePath().toString()
                ).start();
            } catch (Exception e) {
                ClientInitializer.LOGGER.error("Failed to launch javaw exit apply worker", e);
            }
        }, "yc-mcsync-exit-apply"));
    }
}
