package com.mcsync.server.storage;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.Set;

public interface StorageService {
    String saveAndHash(String taskId, InputStream in, long maxBytes) throws IOException;
    Path getFilePath(String taskId);
    boolean exists(String taskId);
    long size(String taskId) throws IOException;
    void delete(String taskId) throws IOException;

    // Blob store for SHA-256 deduplicated large files
    void saveBlob(String expectedSha256, InputStream in, long maxBytes) throws IOException;
    boolean existsBlob(String sha256);
    Path getBlobPath(String sha256);
    void pruneUnreferencedBlobs(Set<String> activeHashes);
}
