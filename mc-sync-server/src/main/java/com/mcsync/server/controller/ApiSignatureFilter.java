package com.mcsync.server.controller;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

@Component
public class ApiSignatureFilter extends OncePerRequestFilter {

    private static final long MAX_SKEW_MS = 5L * 60L * 1000L; // 5 minutes
    private final byte[] secretBytes;

    public ApiSignatureFilter(@Value("${mcsync.hmac-secret:CHANGE_ME_RELAY_SECRET}") String secret) {
        this.secretBytes = secret.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String uri = request.getRequestURI();
        return "/api/v1/health".equals(uri) || !uri.startsWith("/api/v1/");
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String tsStr = request.getHeader("X-YC-Ts");
        String nonce = request.getHeader("X-YC-Nonce");
        String account = request.getHeader("X-YC-Account");
        String sig = request.getHeader("X-YC-Sig");

        if (tsStr == null || nonce == null || sig == null || nonce.isBlank()) {
            reject(response, "缺少客户端签名，请使用官方 YC_MCSync 模组");
            return;
        }

        long ts;
        try {
            ts = Long.parseLong(tsStr.trim());
        } catch (NumberFormatException e) {
            reject(response, "签名时间戳无效");
            return;
        }

        long now = System.currentTimeMillis();
        if (Math.abs(now - ts) > MAX_SKEW_MS) {
            reject(response, "客户端时间偏差过大或请求已过期，请校准系统时间后重试");
            return;
        }

        String acc = account != null ? account.trim() : "";
        String payload = request.getMethod() + "\n" + request.getRequestURI() + "\n" + ts + "\n" + nonce + "\n" + acc;
        String expectedSig = hmacSha256Hex(payload);

        if (!MessageDigest.isEqual(
                expectedSig.getBytes(StandardCharsets.UTF_8),
                sig.trim().toLowerCase().getBytes(StandardCharsets.UTF_8)
        )) {
            reject(response, "客户端签名校验失败，请使用官方 YC_MCSync 模组");
            return;
        }

        filterChain.doFilter(request, response);
    }

    private String hmacSha256Hex(String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secretBytes, "HmacSHA256"));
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

    private static void reject(HttpServletResponse response, String message) throws IOException {
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"error\":\"" + message.replace("\"", "\\\"") + "\"}");
    }
}
