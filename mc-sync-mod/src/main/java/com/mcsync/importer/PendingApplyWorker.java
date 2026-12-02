package com.mcsync.importer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.Comparator;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Pure JDK 21 standalone worker launched via javaw.exe (no console window, no .bat).
 * Waits for the Minecraft process to exit, then applies locked mod jars.
 */
public class PendingApplyWorker {

    public static void main(String[] args) {
        if (args.length < 3) {
            return;
        }
        long mcPid = Long.parseLong(args[0]);
        Path pendingDir = Paths.get(args[1]).toAbsolutePath().normalize();
        Path gameDir = Paths.get(args[2]).toAbsolutePath().normalize();

        try {
            Optional<ProcessHandle> ph = ProcessHandle.of(mcPid);
            if (ph.isPresent()) {
                ProcessHandle handle = ph.get();
                // Wait up to 60 seconds for Minecraft to finish exiting
                for (int i = 0; i < 200 && handle.isAlive(); i++) {
                    Thread.sleep(300);
                }
            }
            Thread.sleep(400);

            if (Files.isDirectory(pendingDir)) {
                try (Stream<Path> walk = Files.walk(pendingDir)) {
                    for (Path src : walk.filter(Files::isRegularFile).toList()) {
                        Path rel = pendingDir.relativize(src);
                        Path dst = gameDir.resolve(rel).normalize();
                        if (!dst.startsWith(gameDir)) continue;
                        Files.createDirectories(dst.getParent());
                        Files.copy(src, dst, StandardCopyOption.REPLACE_EXISTING);
                    }
                }
                deleteRecursively(pendingDir);
            }
        } catch (Exception ignored) {
        }
    }

    private static void deleteRecursively(Path target) {
        if (!Files.exists(target)) return;
        try (Stream<Path> walk = Files.walk(target)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                }
            });
        } catch (IOException ignored) {
        }
    }
}
