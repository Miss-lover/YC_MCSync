package com.mcsync.scanner;

import com.mcsync.validator.ContentValidator;
import com.mcsync.validator.PathValidator;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

public class FileScanner {

    public static final long MAX_SINGLE_FILE_BYTES = 200L * 1024L * 1024L; // 200 MB
    public static final long MAX_CATEGORY_BYTES = 200L * 1024L * 1024L;    // 200 MB

    public static final List<String> WHITELIST_CONFIG_DIRS = List.of(
            "config",
            "defaultconfigs",
            "schematics",
            "figura",
            "emotecraft",
            "emotes",
            "kubejs",
            "CustomSkinLoader"
    );

    public static final List<String> WHITELIST_CONFIG_FILES = List.of(
            "options.txt",
            "servers.dat"
    );

    public static final Map<String, String> CONFIG_DESCRIPTIONS = Map.ofEntries(
            Map.entry("config", "模组配置文件（包含光影、优化、界面等绝大多数模组设置）"),
            Map.entry("options.txt", "游戏基础设置（按键绑定、画质、视距、音量、已选资源包）"),
            Map.entry("servers.dat", "多人游戏服务器收藏列表"),
            Map.entry("defaultconfigs", "整合包与模组默认配置模板"),
            Map.entry("schematics", "Litematica 投影蓝图文件"),
            Map.entry("figura", "Figura 自定义角色模型"),
            Map.entry("emotecraft", "Emotecraft 动作表情文件"),
            Map.entry("emotes", "动作表情数据目录"),
            Map.entry("kubejs", "KubeJS 客户端脚本与自定义资源"),
            Map.entry("CustomSkinLoader", "万用皮肤补丁配置（已自动排除缓存）")
    );

    public record ModItem(
            String displayName,
            Path file,
            long size,
            boolean valid,
            boolean oversized
    ) {}

    public record PackItem(
            String key,
            String displayName,
            Path rootPath,
            List<Path> files,
            long totalBytes,
            boolean valid,
            boolean oversized
    ) {}

    public record ConfigEntry(
            String key,
            String displayName,
            String tooltip,
            List<Path> files,
            long totalBytes,
            boolean oversized,
            boolean optional
    ) {}

    public record ScanResult(
            List<ModItem> mods,
            long validModsTotalBytes,
            List<PackItem> resourcePacks,
            long validResourcePacksTotalBytes,
            List<PackItem> shaderPacks,
            long validShaderPacksTotalBytes,
            List<ConfigEntry> configs
    ) {}

    public static ScanResult scanEnvironment(Path gameDir) throws IOException {
        List<ModItem> mods = scanMods(gameDir.resolve("mods"));
        long validModsBytes = mods.stream().filter(m -> m.valid() && !m.oversized()).mapToLong(ModItem::size).sum();

        List<PackItem> resourcePacks = scanPacks(gameDir, "resourcepacks", true);
        long validRpBytes = resourcePacks.stream().filter(p -> p.valid() && !p.oversized()).mapToLong(PackItem::totalBytes).sum();

        List<PackItem> shaderPacks = scanPacks(gameDir, "shaderpacks", false);
        long validSpBytes = shaderPacks.stream().filter(p -> p.valid() && !p.oversized()).mapToLong(PackItem::totalBytes).sum();

        List<ConfigEntry> configs = scanConfigs(gameDir);

        return new ScanResult(mods, validModsBytes, resourcePacks, validRpBytes, shaderPacks, validSpBytes, configs);
    }

    private static List<ModItem> scanMods(Path modsDir) throws IOException {
        List<ModItem> invalidList = new ArrayList<>();
        List<ModItem> validList = new ArrayList<>();
        if (!Files.isDirectory(modsDir)) return validList;

        try (Stream<Path> walk = Files.walk(modsDir)) {
            for (Path f : walk.filter(Files::isRegularFile).sorted().toList()) {
                String name = modsDir.relativize(f).toString().replace('\\', '/');
                long size = Files.size(f);
                boolean oversized = size >= MAX_SINGLE_FILE_BYTES;
                boolean valid = ContentValidator.validateMod(f).valid();
                ModItem item = new ModItem(name, f, size, valid, oversized);
                if (!valid) {
                    invalidList.add(item);
                } else {
                    validList.add(item);
                }
            }
        }
        // Invalid files pinned at top
        List<ModItem> merged = new ArrayList<>(invalidList.size() + validList.size());
        merged.addAll(invalidList);
        merged.addAll(validList);
        return merged;
    }

    private static List<PackItem> scanPacks(Path gameDir, String folderName, boolean isResourcePack) throws IOException {
        List<PackItem> invalidList = new ArrayList<>();
        List<PackItem> validList = new ArrayList<>();
        Path dir = gameDir.resolve(folderName);
        if (!Files.isDirectory(dir)) return validList;

        try (Stream<Path> list = Files.list(dir)) {
            for (Path entry : list.sorted().toList()) {
                String name = entry.getFileName().toString();
                if (name.startsWith(".")) continue;

                boolean valid = isResourcePack
                        ? ContentValidator.isValidResourcePack(entry)
                        : ContentValidator.isValidShaderPack(entry);

                List<Path> files = new ArrayList<>();
                long totalBytes = 0L;
                boolean anySingleOversized = false;

                if (Files.isDirectory(entry)) {
                    try (Stream<Path> walk = Files.walk(entry)) {
                        for (Path f : walk.filter(Files::isRegularFile).toList()) {
                            String rel = gameDir.relativize(f).toString().replace('\\', '/');
                            if (PathValidator.isSafeSyncRelativePath(rel)) {
                                long sz = Files.size(f);
                                if (sz >= MAX_SINGLE_FILE_BYTES) anySingleOversized = true;
                                files.add(f);
                                totalBytes += sz;
                            }
                        }
                    }
                } else if (Files.isRegularFile(entry)) {
                    long sz = Files.size(entry);
                    if (sz >= MAX_SINGLE_FILE_BYTES) anySingleOversized = true;
                    files.add(entry);
                    totalBytes = sz;
                }

                boolean oversized = anySingleOversized || totalBytes >= MAX_SINGLE_FILE_BYTES;
                PackItem item = new PackItem(folderName + "/" + name, name, entry, files, totalBytes, valid, oversized);
                if (!valid) {
                    invalidList.add(item);
                } else {
                    validList.add(item);
                }
            }
        }
        List<PackItem> merged = new ArrayList<>(invalidList.size() + validList.size());
        merged.addAll(invalidList);
        merged.addAll(validList);
        return merged;
    }

    private static List<ConfigEntry> scanConfigs(Path gameDir) throws IOException {
        List<ConfigEntry> result = new ArrayList<>();

        // 1. Whitelisted core files
        for (String fileName : WHITELIST_CONFIG_FILES) {
            Path p = gameDir.resolve(fileName);
            if (Files.isRegularFile(p)) {
                long sz = Files.size(p);
                boolean oversized = sz >= MAX_SINGLE_FILE_BYTES;
                result.add(new ConfigEntry(
                        fileName,
                        fileName,
                        CONFIG_DESCRIPTIONS.getOrDefault(fileName, "核心系统配置文件"),
                        List.of(p),
                        sz,
                        oversized,
                        false
                ));
            }
        }

        // 2. Whitelisted config & mod data directories
        for (String dirName : WHITELIST_CONFIG_DIRS) {
            Path dir = gameDir.resolve(dirName);
            if (Files.isDirectory(dir)) {
                ConfigEntry entry = buildDirConfigEntry(
                        gameDir, dir, dirName,
                        CONFIG_DESCRIPTIONS.getOrDefault(dirName, "核心模组配置目录"),
                        false
                );
                if (!entry.files().isEmpty()) {
                    result.add(entry);
                }
            }
        }

        // 3. Unknown extra top-level directories (optional toggle)
        Map<String, Boolean> known = new LinkedHashMap<>();
        for (String s : List.of("mods", "resourcepacks", "shaderpacks")) known.put(s, true);
        for (String s : WHITELIST_CONFIG_DIRS) known.put(s, true);

        try (Stream<Path> top = Files.list(gameDir)) {
            for (Path p : top.sorted().toList()) {
                if (!Files.isDirectory(p)) continue;
                String name = p.getFileName().toString();
                if (known.containsKey(name)) continue;
                if (!PathValidator.isSafeSyncRelativePath(name + "/probe")) continue;

                ConfigEntry extra = buildDirConfigEntry(
                        gameDir, p, name,
                        "模组自建数据目录（可勾选决定是否同步）",
                        true
                );
                if (!extra.files().isEmpty()) {
                    result.add(extra);
                }
            }
        }

        return result;
    }

    private static ConfigEntry buildDirConfigEntry(Path gameDir, Path dir, String name, String tooltip, boolean optional) throws IOException {
        List<Path> files = new ArrayList<>();
        long total = 0L;
        boolean singleOversized = false;
        try (Stream<Path> walk = Files.walk(dir)) {
            for (Path f : walk.filter(Files::isRegularFile).toList()) {
                String rel = gameDir.relativize(f).toString().replace('\\', '/');
                if (PathValidator.isSafeSyncRelativePath(rel)) {
                    long sz = Files.size(f);
                    if (sz >= MAX_SINGLE_FILE_BYTES) singleOversized = true;
                    files.add(f);
                    total += sz;
                }
            }
        }
        boolean oversized = singleOversized || total > MAX_CATEGORY_BYTES;
        return new ConfigEntry(name, name + "/", tooltip, files, total, oversized, optional);
    }
}
