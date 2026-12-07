package com.opsassistant.ui;

import com.opsassistant.infrastructure.persistence.AppSettingRepository;
import javafx.scene.Scene;
import javafx.scene.control.DialogPane;

import java.net.URL;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * Manages Dark (Modern Gradient Indigo/Violet) and Light (Daytime Sky-Blue) themes
 * across the main Scene and all modal Dialogs, persisting the preference in SQLite.
 */
public final class ThemeManager {
    public enum Theme {
        DARK("/css/app.css"),
        LIGHT("/css/app-light.css");

        private final String stylesheetPath;

        Theme(String stylesheetPath) {
            this.stylesheetPath = stylesheetPath;
        }

        public String getStylesheetPath() {
            return stylesheetPath;
        }
    }

    private static volatile Theme currentTheme = Theme.DARK;
    private static AppSettingRepository settingRepository;
    private static Scene boundScene;
    private static final List<Consumer<Theme>> listeners = new CopyOnWriteArrayList<>();

    private ThemeManager() {}

    public static void initialize(AppSettingRepository repo, Scene scene) {
        settingRepository = repo;
        boundScene = scene;
        Theme saved = Theme.DARK;
        if (repo != null) {
            String raw = repo.get(AppSettingRepository.KEY_UI_THEME).orElse("DARK");
            if ("LIGHT".equalsIgnoreCase(raw)) {
                saved = Theme.LIGHT;
            }
        }
        currentTheme = saved;
        applyToScene(scene, saved);
    }

    public static Theme getCurrentTheme() {
        return currentTheme;
    }

    public static boolean isDark() {
        return currentTheme == Theme.DARK;
    }

    public static Theme toggleTheme() {
        Theme next = (currentTheme == Theme.DARK) ? Theme.LIGHT : Theme.DARK;
        setTheme(next);
        return next;
    }

    public static void setTheme(Theme theme) {
        if (theme == null) return;
        currentTheme = theme;
        if (boundScene != null) {
            applyToScene(boundScene, theme);
        }
        if (settingRepository != null) {
            settingRepository.set(AppSettingRepository.KEY_UI_THEME, theme.name());
        }
        for (Consumer<Theme> listener : listeners) {
            listener.accept(theme);
        }
    }

    public static void addListener(Consumer<Theme> listener) {
        listeners.add(listener);
    }

    public static void applyToDialogPane(DialogPane pane) {
        if (pane == null) return;
        String activeUrl = resolveUrl(currentTheme);
        if (activeUrl == null) return;
        String darkUrl = resolveUrl(Theme.DARK);
        String lightUrl = resolveUrl(Theme.LIGHT);
        pane.getStylesheets().removeIf(s -> s.equals(darkUrl) || s.equals(lightUrl));
        pane.getStylesheets().add(activeUrl);
    }

    private static void applyToScene(Scene scene, Theme theme) {
        if (scene == null) return;
        String activeUrl = resolveUrl(theme);
        if (activeUrl == null) return;
        String darkUrl = resolveUrl(Theme.DARK);
        String lightUrl = resolveUrl(Theme.LIGHT);
        scene.getStylesheets().removeIf(s -> s.equals(darkUrl) || s.equals(lightUrl));
        scene.getStylesheets().add(activeUrl);
    }

    private static String resolveUrl(Theme theme) {
        URL res = ThemeManager.class.getResource(theme.getStylesheetPath());
        return res == null ? null : res.toExternalForm();
    }
}
