package com.mcsync.scanner;

import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;

import java.nio.file.Path;
import java.util.Optional;

public class InstanceScanner {

    public record InstanceInfo(
            Path gameDir,
            String mcVersion,
            String loaderType,
            String loaderVersion
    ) {}

    public static InstanceInfo scanCurrentInstance() {
        FabricLoader loader = FabricLoader.getInstance();
        Path gameDir = loader.getGameDir().toAbsolutePath().normalize();

        String mcVersion = getModVersion(loader, "minecraft").orElse("unknown");
        String loaderVersion = getModVersion(loader, "fabricloader").orElse("unknown");

        return new InstanceInfo(gameDir, mcVersion, "fabric", loaderVersion);
    }

    private static Optional<String> getModVersion(FabricLoader loader, String modId) {
        return loader.getModContainer(modId)
                .map(ModContainer::getMetadata)
                .map(meta -> meta.getVersion().getFriendlyString());
    }
}
