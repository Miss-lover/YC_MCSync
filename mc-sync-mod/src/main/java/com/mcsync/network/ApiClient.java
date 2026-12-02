package com.mcsync.network;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mcsync.config.ModConfig;
import com.mcsync.validator.HashValidator;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;

public class ApiClient {

    private static final Gson GSON = new Gson();
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();
    private static final HttpClient FAST_HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(2))
            .build();

    public record FileEntryDto(String path, String sha256, long size, boolean blob, String publicUrl, String sha1) {}

    public record InitV2Response(
            String taskId,
            String uploadToken,
            List<String> missingBlobHashes,
            boolean needConfigBundle,
            String expiresAt
    ) {}

    public record CompleteResponse(String code, String expiresAt) {}

    public record TransferInfo(
            String code,
            String mcVersion,
            String loaderType,
            String loaderVersion,
            int fileCount,
            long totalBytes,
            String sha256,
            String expiresAt,
            int remainingDownloads,
            String downloadPath,
            List<String> files,
            List<FileEntryDto> entries,
            boolean hasConfigBundle
    ) {}

    public record QuotaWindowDto(long usedBytes, long limitBytes, String resetAt) {}

    public record QuotaStatusResponse(
            QuotaWindowDto upload6h,
            QuotaWindowDto upload24h,
            QuotaWindowDto download6h,
            QuotaWindowDto download24h
    ) {}

    public static boolean checkHealth(String serverUrl) {
        try {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(serverUrl + "/api/v1/health"))
                    .timeout(Duration.ofSeconds(2))
                    .GET()
                    .build();
            HttpResponse<String> res = FAST_HTTP.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            return res.statusCode() >= 200 && res.statusCode() < 300;
        } catch (Exception e) {
            return false;
        }
    }

    public static QuotaStatusResponse fetchQuota(String serverUrl) throws IOException, InterruptedException {
        String apiPath = "/api/v1/quota";
        HttpRequest req = signedBuilder(serverUrl, apiPath, "GET", Duration.ofSeconds(4))
                .GET()
                .build();
        HttpResponse<String> res = FAST_HTTP.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        ensureOk(res);
        return GSON.fromJson(res.body(), QuotaStatusResponse.class);
    }

    public static InitV2Response initUploadV2(
            String serverUrl,
            String mcVersion,
            String loaderType,
            String loaderVersion,
            int fileCount,
            long totalBytes,
            List<FileEntryDto> entries
    ) throws IOException, InterruptedException {
        JsonObject body = new JsonObject();
        body.addProperty("mcVersion", mcVersion);
        body.addProperty("loaderType", loaderType);
        body.addProperty("loaderVersion", loaderVersion);
        body.addProperty("fileCount", fileCount);
        body.addProperty("totalBytes", totalBytes);

        JsonArray arr = new JsonArray();
        for (FileEntryDto e : entries) {
            JsonObject obj = new JsonObject();
            obj.addProperty("path", e.path());
            obj.addProperty("sha256", e.sha256());
            obj.addProperty("size", e.size());
            obj.addProperty("blob", e.blob());
            if (e.publicUrl() != null && !e.publicUrl().isBlank()) {
                obj.addProperty("publicUrl", e.publicUrl());
            }
            if (e.sha1() != null && !e.sha1().isBlank()) {
                obj.addProperty("sha1", e.sha1());
            }
            arr.add(obj);
        }
        body.add("entries", arr);

        String apiPath = "/api/v1/transfers/v2/init";
        HttpRequest req = signedBuilder(serverUrl, apiPath, "POST", Duration.ofSeconds(20))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(GSON.toJson(body), StandardCharsets.UTF_8))
                .build();

        HttpResponse<String> res = HTTP.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        ensureOk(res);
        return GSON.fromJson(res.body(), InitV2Response.class);
    }

    public static void uploadBlob(
            String serverUrl,
            InitV2Response init,
            String sha256,
            Path file,
            AtomicBoolean cancelled,
            BiConsumer<Long, Long> progressCallback
    ) throws IOException, InterruptedException {
        String apiPath = "/api/v1/transfers/" + init.taskId() + "/blobs/" + sha256;
        putFileWithProgress(serverUrl, apiPath, init.uploadToken(), file, cancelled, progressCallback);
    }

    public static void uploadBundle(
            String serverUrl,
            InitV2Response init,
            Path bundleZip,
            AtomicBoolean cancelled,
            BiConsumer<Long, Long> progressCallback
    ) throws IOException, InterruptedException {
        String apiPath = "/api/v1/transfers/" + init.taskId() + "/bundle";
        putFileWithProgress(serverUrl, apiPath, init.uploadToken(), bundleZip, cancelled, progressCallback);
    }

    private static void putFileWithProgress(
            String serverUrl,
            String apiPath,
            String uploadToken,
            Path file,
            AtomicBoolean cancelled,
            BiConsumer<Long, Long> progressCallback
    ) throws IOException, InterruptedException {
        long totalSize = Files.size(file);
        HttpRequest.BodyPublisher publisher = HttpRequest.BodyPublishers.ofInputStream(() -> {
            try {
                InputStream raw = Files.newInputStream(file);
                return new InputStream() {
                    long readBytes = 0;

                    @Override
                    public int read() throws IOException {
                        if (cancelled != null && cancelled.get()) throw new CancellationException("用户已取消导出");
                        int b = raw.read();
                        if (b != -1) {
                            readBytes++;
                            if (progressCallback != null) progressCallback.accept(readBytes, totalSize);
                        }
                        return b;
                    }

                    @Override
                    public int read(byte[] b, int off, int len) throws IOException {
                        if (cancelled != null && cancelled.get()) throw new CancellationException("用户已取消导出");
                        int n = raw.read(b, off, len);
                        if (n > 0) {
                            readBytes += n;
                            if (progressCallback != null) progressCallback.accept(readBytes, totalSize);
                        }
                        return n;
                    }

                    @Override
                    public void close() throws IOException {
                        raw.close();
                    }
                };
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        });

        HttpRequest req = signedBuilder(serverUrl, apiPath, "PUT", Duration.ofMinutes(10))
                .header("X-Upload-Token", uploadToken)
                .header("Content-Type", "application/octet-stream")
                .PUT(publisher)
                .build();

        HttpResponse<String> res = HTTP.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (cancelled != null && cancelled.get()) throw new CancellationException("用户已取消导出");
        ensureOk(res);
    }

    public static CompleteResponse completeUpload(String serverUrl, String taskId, String uploadToken) throws IOException, InterruptedException {
        String apiPath = "/api/v1/transfers/" + taskId + "/complete";
        HttpRequest req = signedBuilder(serverUrl, apiPath, "POST", Duration.ofSeconds(15))
                .header("X-Upload-Token", uploadToken)
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();

        HttpResponse<String> res = HTTP.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        ensureOk(res);
        return GSON.fromJson(res.body(), CompleteResponse.class);
    }

    public static TransferInfo lookupCode(String serverUrl, String code) throws IOException, InterruptedException {
        String encoded = URLEncoder.encode(code.trim(), StandardCharsets.UTF_8);
        String apiPath = "/api/v1/transfers/" + encoded;
        HttpRequest req = signedBuilder(serverUrl, apiPath, "GET", Duration.ofSeconds(15))
                .GET()
                .build();

        HttpResponse<String> res = HTTP.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        ensureOk(res);
        return GSON.fromJson(res.body(), TransferInfo.class);
    }

    public static Path downloadBlob(
            String serverUrl,
            String code,
            String sha256,
            long expectedSize,
            Path destFile,
            BiConsumer<Long, Long> progressCallback
    ) throws IOException, InterruptedException {
        String cleanCode = code.replace("-", "").replace(" ", "").trim().toUpperCase();
        String apiPath = "/api/v1/transfers/" + cleanCode + "/blobs/" + sha256;
        downloadToFile(serverUrl, apiPath, expectedSize, destFile, progressCallback);

        String actualSha = HashValidator.sha256Hex(destFile);
        if (!sha256.equalsIgnoreCase(actualSha)) {
            Files.deleteIfExists(destFile);
            throw new IOException("文件指纹校验失败: " + destFile.getFileName());
        }
        return destFile;
    }

    public static Path downloadBundle(
            String serverUrl,
            String code,
            Path destZip,
            BiConsumer<Long, Long> progressCallback
    ) throws IOException, InterruptedException {
        String cleanCode = code.replace("-", "").replace(" ", "").trim().toUpperCase();
        String apiPath = "/api/v1/transfers/" + cleanCode + "/bundle";
        return downloadToFile(serverUrl, apiPath, -1, destZip, progressCallback);
    }

    private static Path downloadToFile(
            String serverUrl,
            String apiPath,
            long expectedSize,
            Path destFile,
            BiConsumer<Long, Long> progressCallback
    ) throws IOException, InterruptedException {
        Files.createDirectories(destFile.getParent());
        HttpRequest req = signedBuilder(serverUrl, apiPath, "GET", Duration.ofMinutes(10))
                .GET()
                .build();

        HttpResponse<InputStream> res = HTTP.send(req, HttpResponse.BodyHandlers.ofInputStream());
        if (res.statusCode() < 200 || res.statusCode() >= 300) {
            String errDetail = "";
            try (InputStream errIn = res.body()) {
                String bodyStr = new String(errIn.readAllBytes(), StandardCharsets.UTF_8);
                JsonObject obj = GSON.fromJson(bodyStr, JsonObject.class);
                if (obj != null && obj.has("error")) {
                    errDetail = obj.get("error").getAsString();
                }
            } catch (Exception ignored) {
            }
            if (!errDetail.isEmpty()) {
                throw new IOException(errDetail);
            }
            throw new IOException("下载失败，HTTP 状态码: " + res.statusCode());
        }

        try (InputStream in = res.body(); OutputStream out = Files.newOutputStream(destFile)) {
            byte[] buf = new byte[65536];
            long downloaded = 0;
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
                downloaded += n;
                if (progressCallback != null) {
                    progressCallback.accept(downloaded, expectedSize);
                }
            }
        } catch (Exception e) {
            Files.deleteIfExists(destFile);
            throw e;
        }
        return destFile;
    }

    private static HttpRequest.Builder signedBuilder(String serverUrl, String apiPath, String method, Duration timeout) {
        long ts = System.currentTimeMillis();
        String nonce = Long.toHexString(RANDOM.nextLong());
        String account = ModConfig.getAccountHash();
        String payload = method + "\n" + apiPath + "\n" + ts + "\n" + nonce + "\n" + account;
        String sig = hmacSha256Hex(ModConfig.getSigningSecret(), payload);

        return HttpRequest.newBuilder()
                .uri(URI.create(serverUrl + apiPath))
                .timeout(timeout)
                .header("X-YC-Ts", String.valueOf(ts))
                .header("X-YC-Nonce", nonce)
                .header("X-YC-Account", account)
                .header("X-YC-Sig", sig);
    }

    private static String hmacSha256Hex(String secret, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] raw = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(raw.length * 2);
            for (byte b : raw) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static void ensureOk(HttpResponse<String> res) throws IOException {
        if (res.statusCode() >= 200 && res.statusCode() < 300) return;
        String errMsg = "HTTP " + res.statusCode();
        try {
            JsonObject obj = GSON.fromJson(res.body(), JsonObject.class);
            if (obj != null && obj.has("error")) {
                errMsg = obj.get("error").getAsString();
            }
        } catch (Exception ignored) {
        }
        throw new IOException(errMsg);
    }
}
