package com.mcsync.config;

import com.mcsync.validator.HashValidator;
import net.minecraft.client.MinecraftClient;

import java.util.UUID;

public class ModConfig {

    // Replace with your own self-hosted relay server URL before compiling
    private static final String SERVER_URL = "http://127.0.0.1:8080";

    // Must match mcsync.hmac-secret in server application.properties
    private static final String SIGNING_SECRET = "CHANGE_ME_RELAY_SECRET";

    public static String getServerUrl() {
        return SERVER_URL;
    }

    public static String getSigningSecret() {
        return SIGNING_SECRET;
    }

    public static String getAccountHash() {
        try {
            MinecraftClient mc = MinecraftClient.getInstance();
            if (mc != null && mc.getSession() != null) {
                UUID uuid = mc.getSession().getUuidOrNull();
                String raw = uuid != null ? uuid.toString() : mc.getSession().getUsername();
                if (raw != null && !raw.isBlank()) {
                    return HashValidator.sha256StringHex("yc:" + raw).substring(0, 32);
                }
            }
        } catch (Exception ignored) {
        }
        return "";
    }
}
