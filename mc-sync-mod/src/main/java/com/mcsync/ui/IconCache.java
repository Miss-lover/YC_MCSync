package com.mcsync.ui;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.util.Identifier;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

public class IconCache {
    private static final Gson GSON = new Gson();
    private static final Map<String, Identifier> CACHE = new ConcurrentHashMap<>();
    private static final Map<String, Boolean> ATTEMPTED = new ConcurrentHashMap<>();

    public static Identifier getIcon(Path filePath) {
        if (filePath == null) return null;
        String key = filePath.toAbsolutePath().toString();
        Identifier existing = CACHE.get(key);
        if (existing != null) return existing;
        if (ATTEMPTED.putIfAbsent(key, Boolean.TRUE) != null) return null;

        try {
            NativeImage img = loadNativeImage(filePath);
            if (img == null) return null;

            String safeId = "icon_" + Integer.toHexString(key.hashCode());
            Identifier texId = Identifier.of("yc_mcsync", safeId);
            MinecraftClient client = MinecraftClient.getInstance();
            client.execute(() -> {
                try {
                    NativeImageBackedTexture tex = new NativeImageBackedTexture(() -> "yc_mcsync_" + safeId, img);
                    client.getTextureManager().registerTexture(texId, tex);
                    CACHE.put(key, texId);
                } catch (Exception e) {
                    img.close();
                }
            });
        } catch (Exception ignored) {
        }
        return null;
    }

    private static NativeImage loadNativeImage(Path path) {
        String name = path.getFileName().toString().toLowerCase();
        try {
            if (Files.isDirectory(path)) {
                for (String candidate : new String[]{"pack.png", "icon.png"}) {
                    Path p = path.resolve(candidate);
                    if (Files.isRegularFile(p)) {
                        try (InputStream in = Files.newInputStream(p)) {
                            return NativeImage.read(in);
                        }
                    }
                }
                return null;
            }
            if (name.endsWith(".jar")) {
                try (ZipFile zf = new ZipFile(path.toFile(), StandardCharsets.UTF_8)) {
                    ZipEntry modJson = zf.getEntry("fabric.mod.json");
                    if (modJson == null) return null;
                    String iconPath = null;
                    try (InputStream in = zf.getInputStream(modJson);
                         InputStreamReader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                        JsonObject obj = GSON.fromJson(reader, JsonObject.class);
                        if (obj != null && obj.has("icon") && obj.get("icon").isJsonPrimitive()) {
                            iconPath = obj.get("icon").getAsString();
                        }
                    }
                    if (iconPath == null || iconPath.isBlank()) return null;
                    if (iconPath.startsWith("/")) iconPath = iconPath.substring(1);
                    ZipEntry iconEntry = zf.getEntry(iconPath);
                    if (iconEntry == null) return null;
                    try (InputStream in = zf.getInputStream(iconEntry)) {
                        return NativeImage.read(in);
                    }
                }
            }
            if (name.endsWith(".zip")) {
                try (ZipFile zf = new ZipFile(path.toFile(), StandardCharsets.UTF_8)) {
                    for (String candidate : new String[]{"pack.png", "icon.png"}) {
                        ZipEntry iconEntry = zf.getEntry(candidate);
                        if (iconEntry != null) {
                            try (InputStream in = zf.getInputStream(iconEntry)) {
                                return NativeImage.read(in);
                            }
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }
}
