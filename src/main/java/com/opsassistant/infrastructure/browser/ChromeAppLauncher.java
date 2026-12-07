package com.opsassistant.infrastructure.browser;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.awt.Desktop;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Launches a URL (such as https://gemini.google.com) in a standalone desktop app window
 * using the locally installed official Google Chrome (or Chromium-based Edge as fallback)
 * via the documented "--app=<url>" flag, preserving native Google Account login & security.
 */
public class ChromeAppLauncher {
    private static final Logger log = LoggerFactory.getLogger(ChromeAppLauncher.class);
    public static final String GEMINI_WEB_URL = "https://gemini.google.com/app";
    public static final String AI_STUDIO_URL = "https://aistudio.google.com/";

    public record BrowserBinary(String displayName, Path executablePath) {}
    public record LaunchResult(boolean success, String browserName, boolean standaloneAppMode, String message) {}

    public LaunchResult openGeminiAppWindow() {
        return openInStandaloneWindow(GEMINI_WEB_URL);
    }

    public LaunchResult openInStandaloneWindow(String url) {
        if (url == null || (!url.startsWith("https://") && !url.startsWith("http://"))) {
            return new LaunchResult(false, "", false, "无效的网址：" + url);
        }

        Optional<BrowserBinary> browser = detectChromiumBrowser();
        if (browser.isPresent()) {
            BrowserBinary bin = browser.get();
            List<String> cmd = buildAppWindowCommand(bin.executablePath(), url);
            try {
                new ProcessBuilder(cmd).start();
                log.info("Launched {} in --app mode for {}", bin.displayName(), url);
                return new LaunchResult(true, bin.displayName(), true,
                        "已通过 " + bin.displayName() + " 独立应用窗口打开（复用本机浏览器账号与网页额度）。");
            } catch (Exception e) {
                log.warn("Failed to launch {} --app mode: {}", bin.displayName(), e.getMessage());
            }
        }

        // Fallback to OS default browser
        try {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(URI.create(url));
                return new LaunchResult(true, "系统默认浏览器", false,
                        "未检测到本地 Chrome/Edge，已通过系统默认浏览器打开。");
            }
            String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
            if (os.contains("win")) {
                new ProcessBuilder("cmd", "/c", "start", "", url).start();
                return new LaunchResult(true, "系统默认浏览器", false,
                        "未检测到本地 Chrome/Edge，已通过系统默认浏览器打开。");
            }
            return new LaunchResult(false, "", false, "无法自动调用浏览器，请手动在浏览器中访问：" + url);
        } catch (Exception e) {
            return new LaunchResult(false, "", false, "打开浏览器失败：" + e.getMessage());
        }
    }

    public List<String> buildAppWindowCommand(Path executable, String url) {
        return List.of(
                executable.toAbsolutePath().toString(),
                "--app=" + url,
                "--window-size=1120,820"
        );
    }

    public Optional<BrowserBinary> detectChromiumBrowser() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        List<BrowserBinary> candidates = new ArrayList<>();

        if (os.contains("win")) {
            String programFiles = System.getenv("ProgramFiles");
            String programFilesX86 = System.getenv("ProgramFiles(x86)");
            String localAppData = System.getenv("LOCALAPPDATA");

            addIfNotNull(candidates, "Google Chrome", programFiles, "Google\\Chrome\\Application\\chrome.exe");
            addIfNotNull(candidates, "Google Chrome", programFilesX86, "Google\\Chrome\\Application\\chrome.exe");
            addIfNotNull(candidates, "Google Chrome", localAppData, "Google\\Chrome\\Application\\chrome.exe");

            addIfNotNull(candidates, "Microsoft Edge (Chromium)", programFilesX86, "Microsoft\\Edge\\Application\\msedge.exe");
            addIfNotNull(candidates, "Microsoft Edge (Chromium)", programFiles, "Microsoft\\Edge\\Application\\msedge.exe");
            addIfNotNull(candidates, "Microsoft Edge (Chromium)", localAppData, "Microsoft\\Edge\\Application\\msedge.exe");
        } else if (os.contains("mac")) {
            candidates.add(new BrowserBinary("Google Chrome",
                    Path.of("/Applications/Google Chrome.app/Contents/MacOS/Google Chrome")));
            candidates.add(new BrowserBinary("Microsoft Edge (Chromium)",
                    Path.of("/Applications/Microsoft Edge.app/Contents/MacOS/Microsoft Edge")));
        } else {
            candidates.add(new BrowserBinary("Google Chrome", Path.of("/usr/bin/google-chrome")));
            candidates.add(new BrowserBinary("Google Chrome", Path.of("/usr/bin/google-chrome-stable")));
            candidates.add(new BrowserBinary("Chromium", Path.of("/usr/bin/chromium")));
            candidates.add(new BrowserBinary("Chromium", Path.of("/usr/bin/chromium-browser")));
        }

        for (BrowserBinary candidate : candidates) {
            try {
                if (Files.isRegularFile(candidate.executablePath())) {
                    return Optional.of(candidate);
                }
            } catch (Exception ignored) {}
        }
        return Optional.empty();
    }

    private void addIfNotNull(List<BrowserBinary> list, String name, String baseDir, String relative) {
        if (baseDir != null && !baseDir.isBlank()) {
            list.add(new BrowserBinary(name, Path.of(baseDir, relative)));
        }
    }
}
