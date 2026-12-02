package com.mcsync.exporter;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.mcsync.model.SyncManifest;
import com.mcsync.validator.PathValidator;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public class ZipPackager {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private static final Set<String> PRECOMPRESSED_EXTENSIONS = Set.of(
            ".jar", ".zip", ".png", ".jpg", ".jpeg", ".webp",
            ".ogg", ".mp3", ".flac", ".gz", ".xz", ".7z", ".rar"
    );

    public static void createPackage(Path gameDir, List<Path> files, SyncManifest manifest, Path outputZip) throws IOException {
        Files.createDirectories(outputZip.getParent());

        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(outputZip))) {
            // 1. Write manifest (deflated)
            ZipEntry manifestEntry = new ZipEntry("mc-sync-manifest.json");
            zos.putNextEntry(manifestEntry);
            zos.write(GSON.toJson(manifest).getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();

            // 2. Write scanned files (STORED for already-compressed formats, DEFLATED for configs/text)
            byte[] buffer = new byte[65536];
            for (Path file : files) {
                String rel = gameDir.relativize(file).toString().replace('\\', '/');
                if (!PathValidator.isSafeSyncRelativePath(rel)) {
                    continue;
                }

                ZipEntry entry = new ZipEntry(rel);
                if (isPrecompressed(rel)) {
                    long size = Files.size(file);
                    long crc = computeCrc32(file, buffer);
                    entry.setMethod(ZipEntry.STORED);
                    entry.setSize(size);
                    entry.setCompressedSize(size);
                    entry.setCrc(crc);
                }

                zos.putNextEntry(entry);
                try (InputStream in = Files.newInputStream(file)) {
                    int len;
                    while ((len = in.read(buffer)) != -1) {
                        zos.write(buffer, 0, len);
                    }
                }
                zos.closeEntry();
            }
        }
    }

    private static boolean isPrecompressed(String relPath) {
        String lower = relPath.toLowerCase(Locale.ROOT);
        for (String ext : PRECOMPRESSED_EXTENSIONS) {
            if (lower.endsWith(ext)) {
                return true;
            }
        }
        return false;
    }

    private static long computeCrc32(Path file, byte[] buffer) throws IOException {
        CRC32 crc = new CRC32();
        try (InputStream in = Files.newInputStream(file)) {
            int len;
            while ((len = in.read(buffer)) != -1) {
                crc.update(buffer, 0, len);
            }
        }
        return crc.getValue();
    }
}
