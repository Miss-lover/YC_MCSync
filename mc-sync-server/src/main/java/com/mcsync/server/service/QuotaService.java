package com.mcsync.server.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.mcsync.server.dto.TransferDtos;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class QuotaService {

    private static final Logger log = LoggerFactory.getLogger(QuotaService.class);
    private static final Duration WINDOW_6H = Duration.ofHours(6);
    private static final Duration WINDOW_24H = Duration.ofHours(24);
    private static final DateTimeFormatter TIME_FMT =
            DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault());

    public static class QuotaExceededException extends RuntimeException {
        public QuotaExceededException(String message) {
            super(message);
        }
    }

    public static class WindowState {
        public long usedBytes;
        public Instant windowStart;
        public Instant resetAt;

        public void refresh(Instant now) {
            if (resetAt != null && !now.isBefore(resetAt)) {
                usedBytes = 0L;
                windowStart = null;
                resetAt = null;
            }
        }

        public void consume(long bytes, Duration duration, Instant now) {
            refresh(now);
            if (bytes <= 0) return;
            if (windowStart == null) {
                windowStart = now;
                resetAt = now.plus(duration);
            }
            usedBytes += bytes;
        }
    }

    public static class AccountQuota {
        public WindowState upload6h = new WindowState();
        public WindowState upload24h = new WindowState();
        public WindowState download6h = new WindowState();
        public WindowState download24h = new WindowState();
    }

    private final Path quotaFile;
    private final ObjectMapper mapper;
    private final long upload6hLimit;
    private final long upload24hLimit;
    private final long download6hLimit;
    private final long download24hLimit;

    private final Map<String, AccountQuota> quotasByAccount = new ConcurrentHashMap<>();
    private final Map<String, AccountQuota> quotasByIp = new ConcurrentHashMap<>();

    public QuotaService(
            @Value("${mcsync.storage-dir:./mc-sync-data}") String storageDir,
            @Value("${mcsync.quota.upload-6h-mb:100}") long upload6hMb,
            @Value("${mcsync.quota.upload-24h-mb:300}") long upload24hMb,
            @Value("${mcsync.quota.download-6h-mb:200}") long download6hMb,
            @Value("${mcsync.quota.download-24h-mb:500}") long download24hMb
    ) {
        this.quotaFile = Paths.get(storageDir).toAbsolutePath().normalize().resolve("quotas.json");
        this.mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        this.upload6hLimit = upload6hMb * 1024L * 1024L;
        this.upload24hLimit = upload24hMb * 1024L * 1024L;
        this.download6hLimit = download6hMb * 1024L * 1024L;
        this.download24hLimit = download24hMb * 1024L * 1024L;
    }

    @PostConstruct
    public void init() {
        try {
            Files.createDirectories(quotaFile.getParent());
            if (Files.isRegularFile(quotaFile)) {
                Map<String, AccountQuota> loaded = mapper.readValue(
                        quotaFile.toFile(),
                        new TypeReference<Map<String, AccountQuota>>() {}
                );
                if (loaded != null) {
                    quotasByAccount.putAll(loaded);
                }
            }
        } catch (Exception e) {
            log.warn("Could not load quotas.json, starting fresh: {}", e.getMessage());
        }
    }

    public synchronized TransferDtos.QuotaStatusResponse getStatus(String accountHash, String clientIp) {
        String key = resolveAccountKey(accountHash, clientIp);
        AccountQuota aq = quotasByAccount.computeIfAbsent(key, k -> new AccountQuota());
        Instant now = Instant.now();
        aq.upload6h.refresh(now);
        aq.upload24h.refresh(now);
        aq.download6h.refresh(now);
        aq.download24h.refresh(now);

        return new TransferDtos.QuotaStatusResponse(
                new TransferDtos.QuotaWindowDto(aq.upload6h.usedBytes, upload6hLimit, aq.upload6h.resetAt),
                new TransferDtos.QuotaWindowDto(aq.upload24h.usedBytes, upload24hLimit, aq.upload24h.resetAt),
                new TransferDtos.QuotaWindowDto(aq.download6h.usedBytes, download6hLimit, aq.download6h.resetAt),
                new TransferDtos.QuotaWindowDto(aq.download24h.usedBytes, download24hLimit, aq.download24h.resetAt)
        );
    }

    public synchronized void checkUploadQuota(String accountHash, String clientIp, long bytesNeeded) {
        if (bytesNeeded <= 0) return;
        String key = resolveAccountKey(accountHash, clientIp);
        AccountQuota aq = quotasByAccount.computeIfAbsent(key, k -> new AccountQuota());
        AccountQuota ipAq = quotasByIp.computeIfAbsent(safeIp(clientIp), k -> new AccountQuota());
        Instant now = Instant.now();

        checkWindow(aq.upload6h, bytesNeeded, upload6hLimit, now, "6小时上传中转");
        checkWindow(aq.upload24h, bytesNeeded, upload24hLimit, now, "24小时上传中转");
        // Soft anti-Sybil IP ceiling (3x per IP)
        checkWindow(ipAq.upload6h, bytesNeeded, upload6hLimit * 3, now, "当前网络 6小时上传中转");
        checkWindow(ipAq.upload24h, bytesNeeded, upload24hLimit * 3, now, "当前网络 24小时上传中转");
    }

    public synchronized void consumeUploadQuota(String accountHash, String clientIp, long bytes) {
        if (bytes <= 0) return;
        checkUploadQuota(accountHash, clientIp, bytes);
        String key = resolveAccountKey(accountHash, clientIp);
        AccountQuota aq = quotasByAccount.computeIfAbsent(key, k -> new AccountQuota());
        AccountQuota ipAq = quotasByIp.computeIfAbsent(safeIp(clientIp), k -> new AccountQuota());
        Instant now = Instant.now();

        aq.upload6h.consume(bytes, WINDOW_6H, now);
        aq.upload24h.consume(bytes, WINDOW_24H, now);
        ipAq.upload6h.consume(bytes, WINDOW_6H, now);
        ipAq.upload24h.consume(bytes, WINDOW_24H, now);
        persist();
    }

    public synchronized void checkAndConsumeDownloadQuota(String accountHash, String clientIp, long bytes) {
        if (bytes <= 0) return;
        String key = resolveAccountKey(accountHash, clientIp);
        AccountQuota aq = quotasByAccount.computeIfAbsent(key, k -> new AccountQuota());
        AccountQuota ipAq = quotasByIp.computeIfAbsent(safeIp(clientIp), k -> new AccountQuota());
        Instant now = Instant.now();

        checkWindow(aq.download6h, bytes, download6hLimit, now, "6小时下载中转");
        checkWindow(aq.download24h, bytes, download24hLimit, now, "24小时下载中转");
        checkWindow(ipAq.download6h, bytes, download6hLimit * 3, now, "当前网络 6小时下载中转");
        checkWindow(ipAq.download24h, bytes, download24hLimit * 3, now, "当前网络 24小时下载中转");

        aq.download6h.consume(bytes, WINDOW_6H, now);
        aq.download24h.consume(bytes, WINDOW_24H, now);
        ipAq.download6h.consume(bytes, WINDOW_6H, now);
        ipAq.download24h.consume(bytes, WINDOW_24H, now);
        persist();
    }

    private void checkWindow(WindowState w, long bytesNeeded, long limitBytes, Instant now, String label) {
        w.refresh(now);
        if (w.usedBytes + bytesNeeded > limitBytes) {
            long remain = Math.max(0L, limitBytes - w.usedBytes);
            String resetText = w.resetAt != null ? TIME_FMT.format(w.resetAt) + " 刷新" : "稍后刷新";
            throw new QuotaExceededException(String.format(
                    "超出%s额度（本次需 %.1f MB，剩余 %.1f MB，将在 %s）",
                    label,
                    bytesNeeded / (1024.0 * 1024.0),
                    remain / (1024.0 * 1024.0),
                    resetText
            ));
        }
    }

    private static String resolveAccountKey(String accountHash, String clientIp) {
        if (accountHash != null && !accountHash.isBlank() && accountHash.matches("[a-fA-F0-9]{16,64}")) {
            return "acc:" + accountHash.toLowerCase();
        }
        return "ip:" + safeIp(clientIp);
    }

    private static String safeIp(String ip) {
        return (ip == null || ip.isBlank()) ? "unknown" : ip;
    }

    private void persist() {
        try {
            mapper.writerWithDefaultPrettyPrinter().writeValue(quotaFile.toFile(), quotasByAccount);
        } catch (IOException e) {
            log.warn("Failed to persist quotas.json: {}", e.getMessage());
        }
    }
}
