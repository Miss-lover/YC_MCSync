package com.mcsync.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;

import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

public class ExportRecordStore {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Type LIST_TYPE = new TypeToken<List<ExportRecord>>() {}.getType();

    public static class ExportRecord {
        public String code;
        public String mcVersion;
        public String createdAt;
        public String expiresAt;
        public long totalBytes;
        public List<String> files = new ArrayList<>();
    }

    private static Path filePath(Path gameDir) {
        return YcStorage.rootDir(gameDir).resolve("export_records.json");
    }

    public static synchronized List<ExportRecord> loadValidRecords(Path gameDir) {
        Path path = filePath(gameDir);
        List<ExportRecord> valid = new ArrayList<>();
        if (!Files.isRegularFile(path)) return valid;

        try {
            String json = Files.readString(path, StandardCharsets.UTF_8);
            List<ExportRecord> all = GSON.fromJson(json, LIST_TYPE);
            if (all == null) return valid;

            Instant now = Instant.now();
            boolean changed = false;
            for (ExportRecord rec : all) {
                try {
                    if (rec.expiresAt != null && Instant.parse(rec.expiresAt).isAfter(now)) {
                        valid.add(rec);
                    } else {
                        changed = true;
                    }
                } catch (Exception e) {
                    changed = true;
                }
            }
            if (changed) {
                saveAll(gameDir, valid);
            }
        } catch (Exception ignored) {
        }
        return valid;
    }

    public static synchronized void addRecord(Path gameDir, ExportRecord record) {
        List<ExportRecord> list = loadValidRecords(gameDir);
        list.add(0, record);
        saveAll(gameDir, list);
    }

    private static void saveAll(Path gameDir, List<ExportRecord> list) {
        try {
            Path path = filePath(gameDir);
            Files.createDirectories(path.getParent());
            Files.writeString(path, GSON.toJson(list), StandardCharsets.UTF_8);
        } catch (Exception ignored) {
        }
    }
}
