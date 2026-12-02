package com.mcsync.server.controller;

import com.mcsync.server.dto.TransferDtos;
import com.mcsync.server.service.QuotaService;
import com.mcsync.server.service.TransferService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;

@RestController
@RequestMapping("/api/v1")
public class TransferController {

    private final TransferService transferService;
    private final QuotaService quotaService;

    public TransferController(TransferService transferService, QuotaService quotaService) {
        this.transferService = transferService;
        this.quotaService = quotaService;
    }

    @GetMapping("/health")
    public Map<String, String> health() {
        return Map.of("status", "ok", "service", "mc-sync-server", "version", "0.6.0");
    }

    @GetMapping("/quota")
    public ResponseEntity<TransferDtos.QuotaStatusResponse> quota(
            @RequestHeader(value = "X-YC-Account", required = false) String accountHash,
            HttpServletRequest request
    ) {
        return ResponseEntity.ok(quotaService.getStatus(accountHash, request.getRemoteAddr()));
    }

    @PostMapping("/transfers/init")
    public ResponseEntity<?> initUpload(@RequestBody TransferDtos.InitUploadRequest request) {
        try {
            return ResponseEntity.ok(transferService.initUpload(request));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(new TransferDtos.ErrorResponse(e.getMessage()));
        }
    }

    @PostMapping("/transfers/v2/init")
    public ResponseEntity<?> initUploadV2(
            @RequestBody TransferDtos.InitV2Request request,
            @RequestHeader(value = "X-YC-Account", required = false) String accountHash,
            HttpServletRequest httpReq
    ) {
        try {
            return ResponseEntity.ok(transferService.initUploadV2(request, accountHash, httpReq.getRemoteAddr()));
        } catch (QuotaService.QuotaExceededException e) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(new TransferDtos.ErrorResponse(e.getMessage()));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(new TransferDtos.ErrorResponse(e.getMessage()));
        }
    }

    @PutMapping(value = "/transfers/{taskId}/upload", consumes = MediaType.ALL_VALUE)
    public ResponseEntity<?> uploadFile(
            @PathVariable String taskId,
            @RequestHeader(value = "X-Upload-Token", required = false) String uploadToken,
            HttpServletRequest request
    ) {
        try {
            transferService.handleUpload(taskId, uploadToken, request.getInputStream());
            return ResponseEntity.ok(Map.of("status", "uploaded"));
        } catch (SecurityException e) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(new TransferDtos.ErrorResponse(e.getMessage()));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(new TransferDtos.ErrorResponse(e.getMessage()));
        } catch (IOException e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(new TransferDtos.ErrorResponse("文件写入失败: " + e.getMessage()));
        }
    }

    @PutMapping(value = "/transfers/{taskId}/blobs/{sha256}", consumes = MediaType.ALL_VALUE)
    public ResponseEntity<?> uploadBlob(
            @PathVariable String taskId,
            @PathVariable String sha256,
            @RequestHeader(value = "X-Upload-Token", required = false) String uploadToken,
            @RequestHeader(value = "X-YC-Account", required = false) String accountHash,
            HttpServletRequest request
    ) {
        try {
            transferService.handleBlobUpload(taskId, sha256, uploadToken, accountHash, request.getRemoteAddr(), request.getInputStream());
            return ResponseEntity.ok(Map.of("status", "uploaded"));
        } catch (QuotaService.QuotaExceededException e) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(new TransferDtos.ErrorResponse(e.getMessage()));
        } catch (SecurityException e) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(new TransferDtos.ErrorResponse(e.getMessage()));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(new TransferDtos.ErrorResponse(e.getMessage()));
        } catch (IOException e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(new TransferDtos.ErrorResponse("文件写入失败: " + e.getMessage()));
        }
    }

    @PutMapping(value = "/transfers/{taskId}/bundle", consumes = MediaType.ALL_VALUE)
    public ResponseEntity<?> uploadBundle(
            @PathVariable String taskId,
            @RequestHeader(value = "X-Upload-Token", required = false) String uploadToken,
            @RequestHeader(value = "X-YC-Account", required = false) String accountHash,
            HttpServletRequest request
    ) {
        try {
            transferService.handleBundleUpload(taskId, uploadToken, accountHash, request.getRemoteAddr(), request.getInputStream());
            return ResponseEntity.ok(Map.of("status", "uploaded"));
        } catch (QuotaService.QuotaExceededException e) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(new TransferDtos.ErrorResponse(e.getMessage()));
        } catch (SecurityException e) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(new TransferDtos.ErrorResponse(e.getMessage()));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(new TransferDtos.ErrorResponse(e.getMessage()));
        } catch (IOException e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(new TransferDtos.ErrorResponse("配置包写入失败: " + e.getMessage()));
        }
    }

    @PostMapping("/transfers/{taskId}/complete")
    public ResponseEntity<?> completeUpload(
            @PathVariable String taskId,
            @RequestHeader(value = "X-Upload-Token", required = false) String uploadToken
    ) {
        try {
            return ResponseEntity.ok(transferService.completeUpload(taskId, uploadToken));
        } catch (SecurityException e) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(new TransferDtos.ErrorResponse(e.getMessage()));
        } catch (IllegalArgumentException | IllegalStateException e) {
            return ResponseEntity.badRequest().body(new TransferDtos.ErrorResponse(e.getMessage()));
        }
    }

    @GetMapping("/transfers/{code}")
    public ResponseEntity<?> lookup(@PathVariable String code, HttpServletRequest request) {
        try {
            return ResponseEntity.ok(transferService.lookupByCode(code, request.getRemoteAddr()));
        } catch (SecurityException e) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(new TransferDtos.ErrorResponse(e.getMessage()));
        } catch (IllegalArgumentException | IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(new TransferDtos.ErrorResponse(e.getMessage()));
        }
    }

    @GetMapping("/transfers/{code}/download")
    public ResponseEntity<?> download(@PathVariable String code, HttpServletRequest request) {
        try {
            Path filePath = transferService.prepareDownload(code, request.getRemoteAddr());
            Resource resource = new FileSystemResource(filePath);
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"mc-sync-package.zip\"")
                    .contentType(MediaType.APPLICATION_OCTET_STREAM)
                    .contentLength(resource.contentLength())
                    .body(resource);
        } catch (SecurityException e) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(new TransferDtos.ErrorResponse(e.getMessage()));
        } catch (IllegalArgumentException | IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(new TransferDtos.ErrorResponse(e.getMessage()));
        } catch (IOException e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(new TransferDtos.ErrorResponse("读取文件失败: " + e.getMessage()));
        }
    }

    @GetMapping("/transfers/{code}/bundle")
    public ResponseEntity<?> downloadBundle(
            @PathVariable String code,
            @RequestHeader(value = "X-YC-Account", required = false) String accountHash,
            HttpServletRequest request
    ) {
        try {
            Path filePath = transferService.prepareBundleDownload(code, accountHash, request.getRemoteAddr());
            Resource resource = new FileSystemResource(filePath);
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"mc-sync-configs.zip\"")
                    .contentType(MediaType.APPLICATION_OCTET_STREAM)
                    .contentLength(resource.contentLength())
                    .body(resource);
        } catch (QuotaService.QuotaExceededException | SecurityException e) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(new TransferDtos.ErrorResponse(e.getMessage()));
        } catch (IllegalArgumentException | IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(new TransferDtos.ErrorResponse(e.getMessage()));
        } catch (IOException e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(new TransferDtos.ErrorResponse("读取配置包失败: " + e.getMessage()));
        }
    }

    @GetMapping("/transfers/{code}/blobs/{sha256}")
    public ResponseEntity<?> downloadBlob(
            @PathVariable String code,
            @PathVariable String sha256,
            @RequestHeader(value = "X-YC-Account", required = false) String accountHash,
            HttpServletRequest request
    ) {
        try {
            Path filePath = transferService.prepareBlobDownload(code, sha256, accountHash, request.getRemoteAddr());
            Resource resource = new FileSystemResource(filePath);
            return ResponseEntity.ok()
                    .contentType(MediaType.APPLICATION_OCTET_STREAM)
                    .contentLength(resource.contentLength())
                    .body(resource);
        } catch (QuotaService.QuotaExceededException | SecurityException e) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(new TransferDtos.ErrorResponse(e.getMessage()));
        } catch (IllegalArgumentException | IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(new TransferDtos.ErrorResponse(e.getMessage()));
        } catch (IOException e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(new TransferDtos.ErrorResponse("读取文件块失败: " + e.getMessage()));
        }
    }
}
