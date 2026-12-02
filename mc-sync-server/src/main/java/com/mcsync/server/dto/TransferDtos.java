package com.mcsync.server.dto;

import com.mcsync.server.model.TransferTask;

import java.time.Instant;
import java.util.List;

public class TransferDtos {

    public record InitUploadRequest(
            String mcVersion,
            String loaderType,
            String loaderVersion,
            int fileCount,
            long totalBytes,
            String sha256,
            List<String> files
    ) {}

    public record InitUploadResponse(
            String taskId,
            String uploadToken,
            String uploadPath,
            Instant expiresAt
    ) {}

    public record InitV2Request(
            String mcVersion,
            String loaderType,
            String loaderVersion,
            int fileCount,
            long totalBytes,
            List<TransferTask.FileEntry> entries
    ) {}

    public record InitV2Response(
            String taskId,
            String uploadToken,
            List<String> missingBlobHashes,
            boolean needConfigBundle,
            Instant expiresAt
    ) {}

    public record CompleteUploadResponse(
            String code,
            Instant expiresAt
    ) {}

    public record TransferInfoResponse(
            String code,
            String mcVersion,
            String loaderType,
            String loaderVersion,
            int fileCount,
            long totalBytes,
            String sha256,
            Instant expiresAt,
            int remainingDownloads,
            String downloadPath,
            List<String> files,
            List<TransferTask.FileEntry> entries,
            boolean hasConfigBundle
    ) {}

    public record QuotaWindowDto(
            long usedBytes,
            long limitBytes,
            Instant resetAt
    ) {}

    public record QuotaStatusResponse(
            QuotaWindowDto upload6h,
            QuotaWindowDto upload24h,
            QuotaWindowDto download6h,
            QuotaWindowDto download24h
    ) {}

    public record ErrorResponse(String error) {}
}
