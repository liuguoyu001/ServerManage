package com.opsassistant.app;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

public final class AppPaths {
    private static final String APP_DIR_NAME = "OpsKnowledgeSftp";

    private AppPaths() {}

    public static Path resolveDataDir() {
        String override = System.getProperty("opsassistant.data.dir");
        if (override != null && !override.isBlank()) {
            return ensureDir(Path.of(override));
        }

        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        Path base;
        if (os.contains("win")) {
            String localAppData = System.getenv("LOCALAPPDATA");
            if (localAppData != null && !localAppData.isBlank()) {
                base = Path.of(localAppData, APP_DIR_NAME);
            } else {
                base = Path.of(System.getProperty("user.home"), "AppData", "Local", APP_DIR_NAME);
            }
        } else if (os.contains("mac")) {
            base = Path.of(System.getProperty("user.home"), "Library", "Application Support", APP_DIR_NAME);
        } else {
            String xdg = System.getenv("XDG_DATA_HOME");
            if (xdg != null && !xdg.isBlank()) {
                base = Path.of(xdg, APP_DIR_NAME);
            } else {
                base = Path.of(System.getProperty("user.home"), ".local", "share", APP_DIR_NAME);
            }
        }
        return ensureDir(base);
    }

    public static Path resolveDatabaseFile(Path dataDir) {
        ensureDir(dataDir);
        return dataDir.resolve("data.db");
    }

    public static Path resolveLogDir(Path dataDir) {
        return ensureDir(dataDir.resolve("logs"));
    }

    private static Path ensureDir(Path dir) {
        try {
            Files.createDirectories(dir);
            return dir;
        } catch (IOException e) {
            throw new IllegalStateException("无法创建本地应用数据目录: " + dir, e);
        }
    }
}
