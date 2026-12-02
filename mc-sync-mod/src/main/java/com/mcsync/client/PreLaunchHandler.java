package com.mcsync.client;

import com.mcsync.config.YcStorage;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.entrypoint.PreLaunchEntrypoint;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.stream.Stream;

public class PreLaunchHandler implements PreLaunchEntrypoint {

    @Override
    public void onPreLaunch() {
        Path gameDir = FabricLoader.getInstance().getGameDir().toAbsolutePath().normalize();
        Path prelaunchDir = YcStorage.rootDir(gameDir).resolve("pending_prelaunch");
        if (!Files.isDirectory(prelaunchDir)) {
            return;
        }

        try (Stream<Path> walk = Files.walk(prelaunchDir)) {
            for (Path src : walk.filter(Files::isRegularFile).toList()) {
                Path rel = prelaunchDir.relativize(src);
                Path dst = gameDir.resolve(rel).normalize();
                if (!dst.startsWith(gameDir)) continue;
                Files.createDirectories(dst.getParent());
                Files.copy(src, dst, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception e) {
            System.err.println("[YC_MCSync] Failed to apply pending_prelaunch files: " + e.getMessage());
        } finally {
            YcStorage.deleteRecursively(prelaunchDir);
        }
    }
}
