package com.mcsync.network;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mcsync.validator.HashValidator;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BiConsumer;

public class ModrinthClient {

    private static final Gson GSON = new Gson();
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(8))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private static final String MCIM_API = "https://mod.mcimirror.top/modrinth/v2/version_files";
    private static final String OFFICIAL_API = "https://api.modrinth.com/v2/version_files";
    private static final String USER_AGENT = "YC_MCSync/0.6.0 (Minecraft Fabric)";

    /**
     * Batch lookup SHA-1 hashes against MCIM domestic mirror first, falling back to official Modrinth API.
     * Returns map of lowercase sha1 -> official cdn.modrinth.com download URL.
     */
    public static Map<String, String> lookupBySha1(Collection<String> sha1List) {
        Map<String, String> result = new HashMap<>();
        if (sha1List == null || sha1List.isEmpty()) return result;

        List<String> all = new ArrayList<>(sha1List);
        for (int i = 0; i < all.size(); i += 100) {
            List<String> chunk = all.subList(i, Math.min(i + 100, all.size()));
            Map<String, String> batchRes = queryBatchWithFallback(chunk);
            result.putAll(batchRes);
        }
        return result;
    }

    private static Map<String, String> queryBatchWithFallback(List<String> hashes) {
        JsonObject payload = new JsonObject();
        JsonArray arr = new JsonArray();
        for (String h : hashes) {
            arr.add(h.toLowerCase(Locale.ROOT));
        }
        payload.add("hashes", arr);
        payload.addProperty("algorithm", "sha1");
        String body = GSON.toJson(payload);

        try {
            Map<String, String> mcim = queryEndpoint(MCIM_API, body, Duration.ofSeconds(6));
            if (mcim != null) return mcim;
        } catch (Exception ignored) {
        }

        try {
            Map<String, String> official = queryEndpoint(OFFICIAL_API, body, Duration.ofSeconds(10));
            if (official != null) return official;
        } catch (Exception ignored) {
        }

        return Map.of();
    }

    private static Map<String, String> queryEndpoint(String endpoint, String jsonBody, Duration timeout)
            throws IOException, InterruptedException {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(endpoint))
                .timeout(timeout)
                .header("Content-Type", "application/json")
                .header("User-Agent", USER_AGENT)
                .POST(HttpRequest.BodyPublishers.ofString(jsonBody, StandardCharsets.UTF_8))
                .build();

        HttpResponse<String> res = HTTP.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (res.statusCode() < 200 || res.statusCode() >= 300) {
            throw new IOException("Modrinth API HTTP " + res.statusCode());
        }

        JsonObject root = GSON.fromJson(res.body(), JsonObject.class);
        if (root == null) return Map.of();

        Map<String, String> matched = new HashMap<>();
        for (Map.Entry<String, JsonElement> entry : root.entrySet()) {
            String sha1 = entry.getKey().toLowerCase(Locale.ROOT);
            if (!entry.getValue().isJsonObject()) continue;
            JsonObject verObj = entry.getValue().getAsJsonObject();
            if (!verObj.has("files") || !verObj.get("files").isJsonArray()) continue;

            JsonArray files = verObj.getAsJsonArray("files");
            String chosenUrl = null;
            for (JsonElement fe : files) {
                if (!fe.isJsonObject()) continue;
                JsonObject fo = fe.getAsJsonObject();
                String url = fo.has("url") ? fo.get("url").getAsString() : null;
                if (url == null || !url.startsWith("https://cdn.modrinth.com/")) continue;

                boolean hashMatch = false;
                if (fo.has("hashes") && fo.get("hashes").isJsonObject()) {
                    JsonObject ho = fo.getAsJsonObject("hashes");
                    if (ho.has("sha1") && sha1.equalsIgnoreCase(ho.get("sha1").getAsString())) {
                        hashMatch = true;
                    }
                }
                if (hashMatch) {
                    chosenUrl = url;
                    break;
                }
                if (chosenUrl == null) {
                    chosenUrl = url;
                }
            }

            if (chosenUrl != null) {
                matched.put(sha1, chosenUrl);
            }
        }
        return matched;
    }

    /**
     * Download public Modrinth file: try MCIM domestic mirror first, then fallback to official Modrinth CDN.
     */
    public static Path downloadWithMirrorFallback(
            String cdnUrl,
            String expectedSha1,
            String expectedSha256,
            long expectedSize,
            Path destFile,
            BiConsumer<Long, Long> progressCallback
    ) throws IOException, InterruptedException {
        String mirrorUrl = cdnUrl.replaceFirst("^https://cdn\\.modrinth\\.com", "https://mod.mcimirror.top");

        if (!mirrorUrl.equals(cdnUrl)) {
            try {
                downloadAndVerify(mirrorUrl, expectedSha1, expectedSha256, expectedSize, destFile, Duration.ofSeconds(60), progressCallback);
                return destFile;
            } catch (InterruptedException ie) {
                throw ie;
            } catch (Exception ignored) {
                Files.deleteIfExists(destFile);
            }
        }

        try {
            downloadAndVerify(cdnUrl, expectedSha1, expectedSha256, expectedSize, destFile, Duration.ofSeconds(120), progressCallback);
            return destFile;
        } catch (Exception e) {
            Files.deleteIfExists(destFile);
            throw new IOException("公共直链下载失败（镜像与官方源均不可用）: " + destFile.getFileName() + " (" + e.getMessage() + ")", e);
        }
    }

    private static void downloadAndVerify(
            String url,
            String expectedSha1,
            String expectedSha256,
            long expectedSize,
            Path destFile,
            Duration timeout,
            BiConsumer<Long, Long> progressCallback
    ) throws IOException, InterruptedException {
        Files.createDirectories(destFile.getParent());
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(timeout)
                .header("User-Agent", USER_AGENT)
                .GET()
                .build();

        HttpResponse<InputStream> res = HTTP.send(req, HttpResponse.BodyHandlers.ofInputStream());
        if (res.statusCode() < 200 || res.statusCode() >= 300) {
            throw new IOException("HTTP " + res.statusCode());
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
        }

        HashValidator.HashPair pair = HashValidator.sha1AndSha256(destFile);
        if (expectedSha256 != null && !expectedSha256.isBlank() && !expectedSha256.equalsIgnoreCase(pair.sha256())) {
            throw new IOException("SHA-256 校验失败");
        }
        if (expectedSha1 != null && !expectedSha1.isBlank() && !expectedSha1.equalsIgnoreCase(pair.sha1())) {
            throw new IOException("SHA-1 校验失败");
        }
    }
}
