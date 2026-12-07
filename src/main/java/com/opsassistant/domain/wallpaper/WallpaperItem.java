package com.opsassistant.domain.wallpaper;

import java.nio.file.Path;
import java.util.List;

/**
 * Represents a discovered Wallpaper Engine Steam Workshop item or local wallpaper asset.
 */
public record WallpaperItem(
        String id,
        String title,
        Category category,
        MediaKind mediaKind,
        Path itemDir,
        Path mediaFile,
        Path previewFile,
        PkgSlice pkgSlice,
        String resolution,
        String sizeLabel,
        String contentRating,
        List<String> tags,
        long modifiedEpochMs
) {
    public enum Category {
        VIDEO("视频"),
        SCENE_VIDEO("场景视频"),
        SCENE_IMAGE("场景静图"),
        WEB("网页预览"),
        LOCAL_VIDEO("本地视频"),
        LOCAL_IMAGE("本地图片");

        private final String displayLabel;

        Category(String displayLabel) {
            this.displayLabel = displayLabel;
        }

        public String getDisplayLabel() {
            return displayLabel;
        }
    }

    public enum MediaKind {
        VIDEO,
        IMAGE
    }

    public record PkgSlice(
            MediaKind mediaKind,
            String extension,
            long offset,
            long length,
            int width,
            int height
    ) {}

    public boolean isMature() {
        return "mature".equalsIgnoreCase(contentRating);
    }
}
