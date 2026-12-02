package com.mcsync.server.storage;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

@Service
public class LocalDiskStorageService implements StorageService {

    private final Path packagesDir;
    private final Path blobsDir;

    public LocalDiskStorageService(@Value("${mcsync.storage-dir:./mc-sync-data}") String storageDir) throws IOException {
        Path root = Paths.get(storageDir).toAbsolutePath().normalize();
        this.packagesDir = root.resolve("packages");
        this.blobsDir = root.resolve("blobs");
        Files.createDirectories(this.packagesDir);
        Files.createDirectories(this.blobsDir);
    }

    @Override
    public String saveAndHash(String taskId, InputStream in, long maxBytes) throws IOException {
        Path target = getFilePath(taskId);
        Path tmp = packagesDir.resolve(taskId + ".tmp");
        try {
            String sha = writeAndDigest(tmp, in, maxBytes);
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            return sha;
        } catch (Exception e) {
            Files.deleteIfExists(tmp);
            throw e;
        }
    }

    @Override
    public void saveBlob(String expectedSha256, InputStream in, long maxBytes) throws IOException {
        String norm = normalizeSha(expectedSha256);
        Path target = getBlobPath(norm);
        if (Files.isRegularFile(target)) {
            return;
        }
        Path tmp = blobsDir.resolve(norm + "." + UUID.randomUUID() + ".tmp");
        try {
            String actual = writeAndDigest(tmp, in, maxBytes);
            if (!actual.equalsIgnoreCase(norm)) {
                throw new IllegalArgumentException("文件指纹 SHA-256 校验失败");
            }
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception e) {
            Files.deleteIfExists(tmp);
            throw e;
        }
    }

    @Override
    public boolean existsBlob(String sha256) {
        if (sha256 == null || !sha256.matches("[a-fA-F0-9]{64}")) {
            return false;
        }
        return Files.isRegularFile(getBlobPath(sha256));
    }

    @Override
    public Path getBlobPath(String sha256) {
        return blobsDir.resolve(normalizeSha(sha256));
    }

    @Override
    public void pruneUnreferencedBlobs(Set<String> activeHashes) {
        if (!Files.isDirectory(blobsDir)) return;
        try (Stream<Path> s = Files.list(blobsDir)) {
            for (Path p : s.filter(Files::isRegularFile).toList()) {
                String name = p.getFileName().toString();
                if (name.endsWith(".tmp")) continue;
                if (!activeHashes.contains(name.toLowerCase(Locale.ROOT))) {
                    Files.deleteIfExists(p);
                }
            }
        } catch (IOException ignored) {
        }
    }

    private static String writeAndDigest(Path tmp, InputStream in, long maxBytes) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[65536];
            long total = 0L;
            try (OutputStream out = Files.newOutputStream(tmp)) {
                int read;
                while ((read = in.read(buf)) != -1) {
                    total += read;
                    if (total > maxBytes) {
                        throw new IllegalArgumentException("文件大小超过服务器限制 (" + (maxBytes / (1024 * 1024)) + " MB)");
                    }
                    digest.update(buf, 0, read);
                    out.write(buf, 0, read);
                }
            }
            byte[] hash = digest.digest();
            StringBuilder sb = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private static String normalizeSha(String sha256) {
        if (sha256 == null || !sha256.matches("[a-fA-F0-9]{64}")) {
            throw new SecurityException("Invalid SHA-256 hash");
        }
        return sha256.toLowerCase(Locale.ROOT);
    }

    @Override
    public Path getFilePath(String taskId) {
        if (!taskId.matches("[a-zA-Z0-9\\-]+")) {
            throw new SecurityException("Invalid taskId");
        }
        return packagesDir.resolve(taskId + ".zip");
    }

    @Override
    public boolean exists(String taskId) {
        return Files.isRegularFile(getFilePath(taskId));
    }

    @Override
    public long size(String taskId) throws IOException {
        return Files.size(getFilePath(taskId));
    }

    @Override
    public void delete(String taskId) throws IOException {
        Files.deleteIfExists(getFilePath(taskId));
    }
}
