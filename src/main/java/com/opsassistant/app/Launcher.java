package com.opsassistant.app;

import java.nio.file.Path;

/**
 * Non-Application entry point required for classpath / jpackage launches with JavaFX.
 */
public final class Launcher {
    public static void main(String[] args) {
        Path dataDir = AppPaths.resolveDataDir();
        Path logDir = AppPaths.resolveLogDir(dataDir);
        System.setProperty("OPS_APP_LOG_DIR", logDir.toAbsolutePath().toString());
        MainApp.launch(MainApp.class, args);
    }
}
