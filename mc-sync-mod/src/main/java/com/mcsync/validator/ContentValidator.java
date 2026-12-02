package com.mcsync.validator;

import com.google.gson.Gson;
import com.google.gson.JsonObject;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Enumeration;
import java.util.Locale;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

public class ContentValidator {
    private static final Gson GSON = new Gson();

    public record ModCheckResult(boolean valid, String modId) {}

    public static ModCheckResult validateMod(Path file) {
        if (!Files.isRegularFile(file)) return new ModCheckResult(false, null);
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        if (!name.endsWith(".jar")) return new ModCheckResult(false, null);

        try (ZipFile zf = new ZipFile(file.toFile(), StandardCharsets.UTF_8)) {
            ZipEntry entry = zf.getEntry("fabric.mod.json");
            if (entry == null) return new ModCheckResult(false, null);
            try (InputStream in = zf.getInputStream(entry);
                 InputStreamReader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                JsonObject obj = GSON.fromJson(reader, JsonObject.class);
                if (obj != null && obj.has("id") && obj.get("id").isJsonPrimitive()) {
                    String id = obj.get("id").getAsString();
                    if (id != null && !id.isBlank()) {
                        return new ModCheckResult(true, id);
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return new ModCheckResult(false, null);
    }

    public static boolean isValidResourcePack(Path path) {
        try {
            if (Files.isDirectory(path)) {
                return Files.isRegularFile(path.resolve("pack.mcmeta"));
            }
            if (Files.isRegularFile(path) && path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".zip")) {
                try (ZipFile zf = new ZipFile(path.toFile(), StandardCharsets.UTF_8)) {
                    return zf.getEntry("pack.mcmeta") != null;
                }
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    public static boolean isValidShaderPack(Path path) {
        try {
            if (Files.isDirectory(path)) {
                Path directShaders = path.resolve("shaders");
                if (Files.isDirectory(directShaders) && hasShaderFilesInDir(directShaders)) {
                    return true;
                }
                // Also support 1-level nested folder e.g. PackName/shaders/
                try (Stream<Path> s = Files.list(path)) {
                    for (Path sub : s.filter(Files::isDirectory).toList()) {
                        Path subShaders = sub.resolve("shaders");
                        if (Files.isDirectory(subShaders) && hasShaderFilesInDir(subShaders)) {
                            return true;
                        }
                    }
                }
                return false;
            }
            if (Files.isRegularFile(path) && path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".zip")) {
                try (ZipFile zf = new ZipFile(path.toFile(), StandardCharsets.UTF_8)) {
                    Enumeration<? extends ZipEntry> entries = zf.entries();
                    while (entries.hasMoreElements()) {
                        ZipEntry e = entries.nextElement();
                        if (e.isDirectory()) continue;
                        String n = e.getName().replace('\\', '/').toLowerCase(Locale.ROOT);
                        if ((n.startsWith("shaders/") || n.contains("/shaders/")) && isShaderFile(n)) {
                            return true;
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    private static boolean hasShaderFilesInDir(Path dir) {
        try (Stream<Path> walk = Files.walk(dir)) {
            return walk.filter(Files::isRegularFile)
                    .anyMatch(p -> isShaderFile(p.getFileName().toString().toLowerCase(Locale.ROOT)));
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean isShaderFile(String lowerName) {
        return lowerName.endsWith(".vsh")
                || lowerName.endsWith(".fsh")
                || lowerName.endsWith(".glsl")
                || lowerName.endsWith("shaders.properties");
    }
}
