package com.mcsync.server.model;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

public class TransferTask {
    public enum Status {
        PENDING, READY, EXPIRED
    }

    public record FileEntry(
            String path,
            String sha256,
            long size,
            boolean blob,
            String publicUrl,
            String sha1
    ) {}

    public String taskId;
    public String code;
    public String uploadToken;
    public Status status;

    public String mcVersion;
    public String loaderType;
    public String loaderVersion;
    public int fileCount;
    public long totalBytes;
    public String sha256;
    public List<String> files = new ArrayList<>();
    public List<FileEntry> entries = new ArrayList<>();
    public boolean hasConfigBundle = false;

    public Instant createdAt;
    public Instant expiresAt;
    public int downloadCount;
}
