package com.opsassistant.domain.wallpaper;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Persisted user preferences for live/static wallpaper background and glassmorphism controls.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class WallpaperConfig {
    public static final String SOURCE_NONE = "NONE";
    public static final String SOURCE_WORKSHOP = "WORKSHOP";
    public static final String SOURCE_LOCAL = "LOCAL";

    private boolean enabled = false;
    private String sourceType = SOURCE_NONE;
    private String workshopId = "";
    private String localFilePath = "";
    private String title = "";
    private int dimmingPercent = 34;
    private int blurRadius = 0;
    private int panelOpacityPercent = 55;
    private boolean audioEnabled = false;
    private double volume = 0.35;
    private boolean ecoPauseOnBlur = false;
    private boolean hideMature = true;
    private String customWorkshopDir = "";

    public WallpaperConfig() {}

    public WallpaperConfig copy() {
        WallpaperConfig c = new WallpaperConfig();
        c.enabled = this.enabled;
        c.sourceType = this.sourceType;
        c.workshopId = this.workshopId;
        c.localFilePath = this.localFilePath;
        c.title = this.title;
        c.dimmingPercent = this.dimmingPercent;
        c.blurRadius = this.blurRadius;
        c.panelOpacityPercent = this.panelOpacityPercent;
        c.audioEnabled = this.audioEnabled;
        c.volume = this.volume;
        c.ecoPauseOnBlur = this.ecoPauseOnBlur;
        c.hideMature = this.hideMature;
        c.customWorkshopDir = this.customWorkshopDir;
        return c;
    }

    public boolean hasActiveSource() {
        if (!enabled) return false;
        if (SOURCE_WORKSHOP.equals(sourceType)) {
            return workshopId != null && !workshopId.isBlank();
        }
        if (SOURCE_LOCAL.equals(sourceType)) {
            return localFilePath != null && !localFilePath.isBlank();
        }
        return false;
    }

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    public String getSourceType() { return sourceType; }
    public void setSourceType(String sourceType) { this.sourceType = sourceType == null ? SOURCE_NONE : sourceType; }

    public String getWorkshopId() { return workshopId; }
    public void setWorkshopId(String workshopId) { this.workshopId = workshopId == null ? "" : workshopId; }

    public String getLocalFilePath() { return localFilePath; }
    public void setLocalFilePath(String localFilePath) { this.localFilePath = localFilePath == null ? "" : localFilePath; }

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title == null ? "" : title; }

    public int getDimmingPercent() { return dimmingPercent; }
    public void setDimmingPercent(int dimmingPercent) { this.dimmingPercent = Math.max(5, Math.min(90, dimmingPercent)); }

    public int getBlurRadius() { return blurRadius; }
    public void setBlurRadius(int blurRadius) { this.blurRadius = Math.max(0, Math.min(18, blurRadius)); }

    public int getPanelOpacityPercent() { return panelOpacityPercent; }
    public void setPanelOpacityPercent(int panelOpacityPercent) { this.panelOpacityPercent = Math.max(15, Math.min(92, panelOpacityPercent)); }

    public boolean isAudioEnabled() { return audioEnabled; }
    public void setAudioEnabled(boolean audioEnabled) { this.audioEnabled = audioEnabled; }

    public double getVolume() { return volume; }
    public void setVolume(double volume) { this.volume = Math.max(0.0, Math.min(1.0, volume)); }

    public boolean isEcoPauseOnBlur() { return ecoPauseOnBlur; }
    public void setEcoPauseOnBlur(boolean ecoPauseOnBlur) { this.ecoPauseOnBlur = ecoPauseOnBlur; }

    public boolean isHideMature() { return hideMature; }
    public void setHideMature(boolean hideMature) { this.hideMature = hideMature; }

    public String getCustomWorkshopDir() { return customWorkshopDir; }
    public void setCustomWorkshopDir(String customWorkshopDir) { this.customWorkshopDir = customWorkshopDir == null ? "" : customWorkshopDir.trim(); }
}
