package com.mcsync.server.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.mcsync.server.dto.TransferDtos;
import com.mcsync.server.model.TransferTask;
import com.mcsync.server.storage.StorageService;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class TransferService {

    private static final Logger log = LoggerFactory.getLogger(TransferService.class);
    private static final String CODE_ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int MAX_MANIFEST_FILES = 5000;
    private static final long MAX_SINGLE_BLOB_BYTES = 200L * 1024L * 1024L;

    private final StorageService storageService;
    private final QuotaService quotaService;
    private final Path metadataFile;
    private final ObjectMapper mapper;
    private final long maxFileBytes;
    private final int ttlHours;
    private final int maxDownloads;

    private final Map<String, TransferTask> tasksById = new ConcurrentHashMap<>();
    private final Map<String, String> taskIdByCode = new ConcurrentHashMap<>();
    private final Map<String, RateLimitBucket> failedLookupsByIp = new ConcurrentHashMap<>();

    private static class RateLimitBucket {
        int failures;
        Instant windowStart = Instant.now();
    }

    public TransferService(
            StorageService storageService,
            QuotaService quotaService,
            @Value("${mcsync.storage-dir:./mc-sync-data}") String storageDir,
            @Value("${mcsync.max-file-bytes:524288000}") long maxFileBytes,
            @Value("${mcsync.ttl-hours:24}") int ttlHours,
            @Value("${mcsync.max-downloads:10}") int maxDownloads
    ) {
        this.storageService = storageService;
        this.quotaService = quotaService;
        this.metadataFile = Paths.get(storageDir).toAbsolutePath().normalize().resolve("tasks.json");
        this.maxFileBytes = maxFileBytes;
        this.ttlHours = ttlHours;
        this.maxDownloads = maxDownloads;
        this.mapper = new ObjectMapper().registerModule(new JavaTimeModule());
    }

    @PostConstruct
    public void init() {
        try {
            Files.createDirectories(metadataFile.getParent());
            if (Files.isRegularFile(metadataFile)) {
                List<TransferTask> loaded = mapper.readValue(
                        metadataFile.toFile(),
                        new TypeReference<List<TransferTask>>() {}
                );
                for (TransferTask t : loaded) {
                    tasksById.put(t.taskId, t);
                    if (t.code != null && t.status == TransferTask.Status.READY) {
                        taskIdByCode.put(normalizeCode(t.code), t.taskId);
                    }
                }
                log.info("Loaded {} transfer tasks from disk.", loaded.size());
            }
            cleanupExpired();
        } catch (Exception e) {
            log.warn("Could not load existing tasks.json, starting fresh: {}", e.getMessage());
        }
    }

    public TransferDtos.InitUploadResponse initUpload(TransferDtos.InitUploadRequest req) {
        if (req.totalBytes() <= 0 || req.totalBytes() > maxFileBytes) {
            throw new IllegalArgumentException("迁移包大小超出限制（最大 " + (maxFileBytes / (1024 * 1024)) + " MB）");
        }
        if (req.mcVersion() == null || req.mcVersion().isBlank() || req.sha256() == null || req.sha256().isBlank()) {
            throw new IllegalArgumentException("缺少必要元信息（mcVersion 或 sha256）");
        }

        TransferTask task = new TransferTask();
        task.taskId = UUID.randomUUID().toString();
        task.uploadToken = UUID.randomUUID().toString().replace("-", "");
        task.status = TransferTask.Status.PENDING;
        task.mcVersion = req.mcVersion();
        task.loaderType = req.loaderType() != null ? req.loaderType() : "fabric";
        task.loaderVersion = req.loaderVersion() != null ? req.loaderVersion() : "unknown";
        task.fileCount = req.fileCount();
        task.totalBytes = req.totalBytes();
        task.sha256 = req.sha256().toLowerCase(Locale.ROOT);
        if (req.files() != null) {
            int limit = Math.min(req.files().size(), MAX_MANIFEST_FILES);
            task.files = new ArrayList<>(req.files().subList(0, limit));
        }
        task.createdAt = Instant.now();
        task.expiresAt = task.createdAt.plus(ttlHours, ChronoUnit.HOURS);
        task.downloadCount = 0;

        tasksById.put(task.taskId, task);
        persistMetadata();

        return new TransferDtos.InitUploadResponse(
                task.taskId,
                task.uploadToken,
                "/api/v1/transfers/" + task.taskId + "/upload",
                task.expiresAt
        );
    }

    public TransferDtos.InitV2Response initUploadV2(TransferDtos.InitV2Request req, String accountHash, String clientIp) {
        if (req.mcVersion() == null || req.mcVersion().isBlank() || req.entries() == null) {
            throw new IllegalArgumentException("缺少必要元信息");
        }

        Set<String> missingHashes = new LinkedHashSet<>();
        boolean needBundle = false;
        List<String> flatFiles = new ArrayList<>();
        long relayBytesNeeded = 0L;

        int limit = Math.min(req.entries().size(), MAX_MANIFEST_FILES);
        List<TransferTask.FileEntry> entries = new ArrayList<>(limit);
        for (int i = 0; i < limit; i++) {
            TransferTask.FileEntry e = req.entries().get(i);
            entries.add(e);
            flatFiles.add(e.path());

            boolean hasPublic = e.publicUrl() != null && !e.publicUrl().isBlank();
            if (hasPublic) {
                if (!e.publicUrl().startsWith("https://cdn.modrinth.com/")) {
                    throw new IllegalArgumentException("不支持的直链来源: " + e.path());
                }
                continue;
            }

            if (e.blob()) {
                if (e.size() >= MAX_SINGLE_BLOB_BYTES) {
                    throw new IllegalArgumentException("单文件超过 200 MB 且未在 Modrinth 收录，不支持中转: " + e.path());
                }
                if (!storageService.existsBlob(e.sha256())) {
                    String h = e.sha256().toLowerCase(Locale.ROOT);
                    if (missingHashes.add(h)) {
                        relayBytesNeeded += Math.max(0L, e.size());
                    }
                }
            } else {
                needBundle = true;
                relayBytesNeeded += Math.max(0L, e.size());
            }
        }

        if (relayBytesNeeded > maxFileBytes) {
            throw new IllegalArgumentException("中转总大小超出服务器单次限制（最大 " + (maxFileBytes / (1024 * 1024)) + " MB）");
        }

        // Check relay upload quota BEFORE client uploads any bytes
        quotaService.checkUploadQuota(accountHash, clientIp, relayBytesNeeded);

        TransferTask task = new TransferTask();
        task.taskId = UUID.randomUUID().toString();
        task.uploadToken = UUID.randomUUID().toString().replace("-", "");
        task.status = TransferTask.Status.PENDING;
        task.mcVersion = req.mcVersion();
        task.loaderType = req.loaderType() != null ? req.loaderType() : "fabric";
        task.loaderVersion = req.loaderVersion() != null ? req.loaderVersion() : "unknown";
        task.fileCount = req.fileCount();
        task.totalBytes = req.totalBytes();
        task.files = flatFiles;
        task.entries = entries;
        task.hasConfigBundle = needBundle;
        task.createdAt = Instant.now();
        task.expiresAt = task.createdAt.plus(ttlHours, ChronoUnit.HOURS);
        task.downloadCount = 0;

        tasksById.put(task.taskId, task);
        persistMetadata();

        return new TransferDtos.InitV2Response(
                task.taskId,
                task.uploadToken,
                new ArrayList<>(missingHashes),
                needBundle,
                task.expiresAt
        );
    }

    public void handleUpload(String taskId, String uploadToken, InputStream bodyStream) throws IOException {
        TransferTask task = tasksById.get(taskId);
        if (task == null || task.status != TransferTask.Status.PENDING) {
            throw new IllegalArgumentException("无效或已完成的上传任务");
        }
        if (uploadToken == null || !uploadToken.equals(task.uploadToken)) {
            throw new SecurityException("上传凭证无效");
        }

        String actualSha = storageService.saveAndHash(taskId, bodyStream, maxFileBytes);
        if (!actualSha.equalsIgnoreCase(task.sha256)) {
            storageService.delete(taskId);
            throw new IllegalArgumentException("文件 SHA-256 校验不一致，上传已拒绝");
        }
        task.totalBytes = storageService.size(taskId);
        persistMetadata();
    }

    public void handleBlobUpload(
            String taskId,
            String sha256,
            String uploadToken,
            String accountHash,
            String clientIp,
            InputStream bodyStream
    ) throws IOException {
        TransferTask task = tasksById.get(taskId);
        if (task == null || task.status != TransferTask.Status.PENDING) {
            throw new IllegalArgumentException("无效或已完成的上传任务");
        }
        if (uploadToken == null || !uploadToken.equals(task.uploadToken)) {
            throw new SecurityException("上传凭证无效");
        }
        boolean existed = storageService.existsBlob(sha256);
        storageService.saveBlob(sha256, bodyStream, MAX_SINGLE_BLOB_BYTES);
        if (!existed) {
            long actualSize = Files.size(storageService.getBlobPath(sha256));
            quotaService.consumeUploadQuota(accountHash, clientIp, actualSize);
        }
    }

    public void handleBundleUpload(
            String taskId,
            String uploadToken,
            String accountHash,
            String clientIp,
            InputStream bodyStream
    ) throws IOException {
        TransferTask task = tasksById.get(taskId);
        if (task == null || task.status != TransferTask.Status.PENDING) {
            throw new IllegalArgumentException("无效或已完成的上传任务");
        }
        if (uploadToken == null || !uploadToken.equals(task.uploadToken)) {
            throw new SecurityException("上传凭证无效");
        }
        storageService.saveAndHash(taskId, bodyStream, maxFileBytes);
        long actualSize = storageService.size(taskId);
        quotaService.consumeUploadQuota(accountHash, clientIp, actualSize);
    }

    public TransferDtos.CompleteUploadResponse completeUpload(String taskId, String uploadToken) {
        TransferTask task = tasksById.get(taskId);
        if (task == null) {
            throw new IllegalArgumentException("找不到上传任务");
        }
        if (uploadToken == null || !uploadToken.equals(task.uploadToken)) {
            throw new SecurityException("上传凭证无效");
        }
        if (task.status == TransferTask.Status.READY && task.code != null) {
            return new TransferDtos.CompleteUploadResponse(task.code, task.expiresAt);
        }

        if (task.entries != null && !task.entries.isEmpty()) {
            for (TransferTask.FileEntry e : task.entries) {
                boolean hasPublic = e.publicUrl() != null && !e.publicUrl().isBlank();
                if (!hasPublic && e.blob() && !storageService.existsBlob(e.sha256())) {
                    throw new IllegalStateException("缺少上传文件: " + e.path());
                }
            }
            if (task.hasConfigBundle && !storageService.exists(taskId)) {
                throw new IllegalStateException("尚未检测到配置包上传");
            }
        } else if (!storageService.exists(taskId)) {
            throw new IllegalStateException("尚未检测到已上传的文件");
        }

        String formattedCode = generateUniqueCode();
        task.code = formattedCode;
        task.status = TransferTask.Status.READY;
        task.expiresAt = Instant.now().plus(ttlHours, ChronoUnit.HOURS);

        taskIdByCode.put(normalizeCode(formattedCode), task.taskId);
        persistMetadata();

        log.info("Transfer ready: code={} mc={} size={}B files={}", formattedCode, task.mcVersion, task.totalBytes, task.fileCount);
        return new TransferDtos.CompleteUploadResponse(formattedCode, task.expiresAt);
    }

    public TransferDtos.TransferInfoResponse lookupByCode(String rawCode, String clientIp) {
        checkRateLimit(clientIp);
        String norm = normalizeCode(rawCode);
        String taskId = taskIdByCode.get(norm);
        TransferTask task = taskId != null ? tasksById.get(taskId) : null;

        if (task == null || task.status != TransferTask.Status.READY || Instant.now().isAfter(task.expiresAt)) {
            recordFailure(clientIp);
            throw new IllegalArgumentException("迁移码无效或已过期");
        }
        if (task.downloadCount >= maxDownloads) {
            throw new IllegalStateException("该迁移码已达到最大下载次数限制");
        }

        return new TransferDtos.TransferInfoResponse(
                task.code,
                task.mcVersion,
                task.loaderType,
                task.loaderVersion,
                task.fileCount,
                task.totalBytes,
                task.sha256,
                task.expiresAt,
                Math.max(0, maxDownloads - task.downloadCount),
                "/api/v1/transfers/" + norm + "/download",
                task.files != null ? task.files : List.of(),
                task.entries != null ? task.entries : List.of(),
                task.hasConfigBundle
        );
    }

    public Path prepareDownload(String rawCode, String clientIp) {
        TransferTask task = validateForDownload(rawCode, clientIp);
        if (!storageService.exists(task.taskId)) {
            throw new IllegalStateException("云端迁移包文件已丢失或被清理");
        }
        task.downloadCount++;
        persistMetadata();
        return storageService.getFilePath(task.taskId);
    }

    public Path prepareBundleDownload(String rawCode, String accountHash, String clientIp) throws IOException {
        TransferTask task = validateForDownload(rawCode, clientIp);
        if (!storageService.exists(task.taskId)) {
            throw new IllegalStateException("云端配置包文件已丢失或被清理");
        }
        Path p = storageService.getFilePath(task.taskId);
        quotaService.checkAndConsumeDownloadQuota(accountHash, clientIp, Files.size(p));
        task.downloadCount++;
        persistMetadata();
        return p;
    }

    public Path prepareBlobDownload(String rawCode, String sha256, String accountHash, String clientIp) throws IOException {
        validateForDownload(rawCode, clientIp);
        if (!storageService.existsBlob(sha256)) {
            throw new IllegalStateException("云端文件块已丢失或被清理");
        }
        Path p = storageService.getBlobPath(sha256);
        quotaService.checkAndConsumeDownloadQuota(accountHash, clientIp, Files.size(p));
        return p;
    }

    private TransferTask validateForDownload(String rawCode, String clientIp) {
        checkRateLimit(clientIp);
        String norm = normalizeCode(rawCode);
        String taskId = taskIdByCode.get(norm);
        TransferTask task = taskId != null ? tasksById.get(taskId) : null;

        if (task == null || task.status != TransferTask.Status.READY || Instant.now().isAfter(task.expiresAt)) {
            recordFailure(clientIp);
            throw new IllegalArgumentException("迁移码无效或已过期");
        }
        if (task.downloadCount >= maxDownloads) {
            throw new IllegalStateException("该迁移码已达到最大下载次数限制");
        }
        return task;
    }

    public void cleanupExpired() {
        Instant now = Instant.now();
        List<String> toRemove = new ArrayList<>();
        for (TransferTask task : tasksById.values()) {
            boolean expiredReady = task.status == TransferTask.Status.READY && now.isAfter(task.expiresAt);
            boolean stalePending = task.status == TransferTask.Status.PENDING && now.isAfter(task.createdAt.plus(1, ChronoUnit.HOURS));
            if (expiredReady || stalePending) {
                toRemove.add(task.taskId);
            }
        }
        if (!toRemove.isEmpty()) {
            for (String id : toRemove) {
                TransferTask removed = tasksById.remove(id);
                if (removed != null && removed.code != null) {
                    taskIdByCode.remove(normalizeCode(removed.code));
                }
                try {
                    storageService.delete(id);
                } catch (IOException e) {
                    log.warn("Failed to delete expired file {}: {}", id, e.getMessage());
                }
            }
            persistMetadata();
            log.info("Cleaned up {} expired/stale transfer tasks.", toRemove.size());
        }

        // Prune unreferenced blobs (skip publicUrl entries since they have no server blob)
        Set<String> activeHashes = new HashSet<>();
        for (TransferTask t : tasksById.values()) {
            if (t.entries != null) {
                for (TransferTask.FileEntry e : t.entries) {
                    boolean hasPublic = e.publicUrl() != null && !e.publicUrl().isBlank();
                    if (!hasPublic && e.blob() && e.sha256() != null) {
                        activeHashes.add(e.sha256().toLowerCase(Locale.ROOT));
                    }
                }
            }
        }
        storageService.pruneUnreferencedBlobs(activeHashes);
    }

    private String generateUniqueCode() {
        for (int attempt = 0; attempt < 20; attempt++) {
            StringBuilder raw = new StringBuilder(8);
            for (int i = 0; i < 8; i++) {
                raw.append(CODE_ALPHABET.charAt(RANDOM.nextInt(CODE_ALPHABET.length())));
            }
            String norm = raw.toString();
            if (!taskIdByCode.containsKey(norm)) {
                return norm.substring(0, 4) + "-" + norm.substring(4);
            }
        }
        throw new IllegalStateException("Failed to generate unique transfer code");
    }

    public static String normalizeCode(String raw) {
        if (raw == null) return "";
        return raw.replace("-", "").replace(" ", "").trim().toUpperCase(Locale.ROOT);
    }

    private void checkRateLimit(String ip) {
        RateLimitBucket bucket = failedLookupsByIp.get(ip);
        if (bucket == null) return;
        if (Instant.now().isAfter(bucket.windowStart.plus(5, ChronoUnit.MINUTES))) {
            failedLookupsByIp.remove(ip);
            return;
        }
        if (bucket.failures >= 15) {
            throw new SecurityException("尝试次数过多，请 5 分钟后再试");
        }
    }

    private void recordFailure(String ip) {
        failedLookupsByIp.compute(ip, (k, v) -> {
            Instant now = Instant.now();
            if (v == null || now.isAfter(v.windowStart.plus(5, ChronoUnit.MINUTES))) {
                RateLimitBucket b = new RateLimitBucket();
                b.failures = 1;
                b.windowStart = now;
                return b;
            }
            v.failures++;
            return v;
        });
    }

    private synchronized void persistMetadata() {
        try {
            mapper.writerWithDefaultPrettyPrinter().writeValue(metadataFile.toFile(), new ArrayList<>(tasksById.values()));
        } catch (IOException e) {
            log.warn("Failed to persist tasks.json: {}", e.getMessage());
        }
    }
}
