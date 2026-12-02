package com.mcsync.exporter;

import com.mcsync.config.YcStorage;
import com.mcsync.model.SyncManifest;
import com.mcsync.network.ApiClient;
import com.mcsync.network.ModrinthClient;
import com.mcsync.scanner.FileScanner;
import com.mcsync.scanner.InstanceScanner;
import com.mcsync.validator.HashValidator;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;

public class EnvironmentExporter {

    private static final DateTimeFormatter FILE_TS_FORMAT =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneId.systemDefault());

    public record PreparedUpload(
            List<ApiClient.FileEntryDto> entries,
            Map<String, Path> blobFilesByHash,
            List<Path> smallConfigFiles,
            List<String> relativePaths,
            long totalBytes,
            int publicDirectCount
    ) {}

    private record BlobCandidate(String rel, Path file, long size, String sha1, String sha256) {}

    public static PreparedUpload prepareIncrementalUpload(
            List<Path> selectedFiles,
            Map<String, String> preResolvedUrlsBySha1,
            AtomicBoolean cancelled
    ) throws IOException {
        InstanceScanner.InstanceInfo info = InstanceScanner.scanCurrentInstance();
        Path gameDir = info.gameDir();

        List<BlobCandidate> blobCandidates = new ArrayList<>();
        List<ApiClient.FileEntryDto> smallEntries = new ArrayList<>();
        List<Path> smallConfigFiles = new ArrayList<>();
        List<String> relativePaths = new ArrayList<>();
        long totalBytes = 0L;

        for (Path file : selectedFiles) {
            if (cancelled != null && cancelled.get()) {
                throw new CancellationException("用户已取消导出");
            }
            if (!Files.isRegularFile(file)) continue;
            String rel = gameDir.relativize(file).toString().replace('\\', '/');
            long size = Files.size(file);
            totalBytes += size;
            relativePaths.add(rel);

            boolean isBlob = (rel.startsWith("mods/") || rel.startsWith("resourcepacks/") || rel.startsWith("shaderpacks/"))
                    && size >= 4096;

            if (isBlob) {
                HashValidator.HashPair pair = HashValidator.sha1AndSha256(file);
                blobCandidates.add(new BlobCandidate(rel, file, size, pair.sha1(), pair.sha256()));
            } else {
                smallEntries.add(new ApiClient.FileEntryDto(rel, "", size, false, null, null));
                smallConfigFiles.add(file);
            }
        }

        if (cancelled != null && cancelled.get()) {
            throw new CancellationException("用户已取消导出");
        }

        Map<String, String> modrinthUrls = new LinkedHashMap<>();
        if (preResolvedUrlsBySha1 != null) {
            modrinthUrls.putAll(preResolvedUrlsBySha1);
        }
        List<String> missingSha1s = blobCandidates.stream()
                .map(BlobCandidate::sha1)
                .distinct()
                .filter(h -> !modrinthUrls.containsKey(h))
                .toList();
        if (!missingSha1s.isEmpty()) {
            modrinthUrls.putAll(ModrinthClient.lookupBySha1(missingSha1s));
        }

        List<ApiClient.FileEntryDto> entries = new ArrayList<>(blobCandidates.size() + smallEntries.size());
        Map<String, Path> blobFilesByHash = new LinkedHashMap<>();
        int publicDirectCount = 0;
        long relayRpBytes = 0L;
        long relaySpBytes = 0L;

        for (BlobCandidate c : blobCandidates) {
            String publicUrl = modrinthUrls.get(c.sha1());
            if (publicUrl != null && !publicUrl.isBlank()) {
                entries.add(new ApiClient.FileEntryDto(c.rel(), c.sha256(), c.size(), true, publicUrl, c.sha1()));
                publicDirectCount++;
            } else {
                if (c.size() >= FileScanner.MAX_SINGLE_FILE_BYTES) {
                    throw new IllegalArgumentException("自定义文件超过 200MB 且未在 Modrinth 收录，无法中转: " + c.rel());
                }
                if (c.rel().startsWith("resourcepacks/")) {
                    relayRpBytes += c.size();
                } else if (c.rel().startsWith("shaderpacks/")) {
                    relaySpBytes += c.size();
                }
                entries.add(new ApiClient.FileEntryDto(c.rel(), c.sha256(), c.size(), true, null, c.sha1()));
                blobFilesByHash.putIfAbsent(c.sha256(), c.file());
            }
        }

        if (relayRpBytes > FileScanner.MAX_CATEGORY_BYTES) {
            throw new IllegalArgumentException("需服务器中转的自定义资源包合计超过 200MB，请取消勾选部分大包");
        }
        if (relaySpBytes > FileScanner.MAX_CATEGORY_BYTES) {
            throw new IllegalArgumentException("需服务器中转的自定义光影合计超过 200MB，请取消勾选部分大包");
        }

        entries.addAll(smallEntries);
        return new PreparedUpload(entries, blobFilesByHash, smallConfigFiles, relativePaths, totalBytes, publicDirectCount);
    }

    public static Path buildConfigBundle(PreparedUpload prepared) throws IOException {
        InstanceScanner.InstanceInfo info = InstanceScanner.scanCurrentInstance();
        Path gameDir = info.gameDir();

        SyncManifest manifest = new SyncManifest();
        manifest.mcVersion = info.mcVersion();
        manifest.loaderType = info.loaderType();
        manifest.loaderVersion = info.loaderVersion();
        manifest.createdAt = Instant.now().toString();
        manifest.fileCount = prepared.smallConfigFiles().size();
        manifest.totalBytes = prepared.totalBytes();
        for (Path p : prepared.smallConfigFiles()) {
            manifest.files.add(gameDir.relativize(p).toString().replace('\\', '/'));
        }

        String ts = FILE_TS_FORMAT.format(Instant.now());
        Path tempDir = YcStorage.tempDir(gameDir);
        Files.createDirectories(tempDir);
        Path zipPath = tempDir.resolve("bundle-" + ts + ".zip");

        ZipPackager.createPackage(gameDir, prepared.smallConfigFiles(), manifest, zipPath);
        return zipPath;
    }
}
