package com.opsassistant;

import com.opsassistant.app.AppContext;
import com.opsassistant.application.WallpaperService;
import com.opsassistant.domain.wallpaper.WallpaperConfig;
import com.opsassistant.domain.wallpaper.WallpaperItem;
import com.opsassistant.infrastructure.wallpaper.WallpaperEngineScanner;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class WallpaperEngineTest {

    @TempDir
    Path tempDir;

    @Test
    void scansWorkshopItemsExtractsScenePkgSlicesAndPersistsConfig() throws Exception {
        Path workshopDir = tempDir.resolve("431960");
        Files.createDirectories(workshopDir);

        // 1. Standard Video item
        Path videoDir = workshopDir.resolve("100001");
        Files.createDirectories(videoDir);
        Files.writeString(videoDir.resolve("project.json"), """
                {
                  "title": "Cyber Rain 4K",
                  "type": "Video",
                  "file": "rain.mp4",
                  "preview": "preview.jpg",
                  "contentrating": "Everyone",
                  "tags": ["Cyberpunk", "Rain"]
                }
                """, StandardCharsets.UTF_8);
        Files.write(videoDir.resolve("rain.mp4"), new byte[1024]);
        Files.write(videoDir.resolve("preview.jpg"), new byte[128]);

        // 2. Scene item with embedded MP4 inside binary scene.pkg
        Path sceneVidDir = workshopDir.resolve("3839246268");
        Files.createDirectories(sceneVidDir);
        Files.writeString(sceneVidDir.resolve("project.json"), """
                {
                  "title": "Gemini猫",
                  "type": "scene",
                  "file": "scene.json",
                  "preview": "preview.gif",
                  "contentrating": "Everyone",
                  "tags": ["Anime"]
                }
                """, StandardCharsets.UTF_8);
        Files.write(sceneVidDir.resolve("preview.gif"), new byte[64]);
        byte[] fakeMp4 = new byte[32_000];
        fakeMp4[3] = 0x18;
        fakeMp4[4] = 'f'; fakeMp4[5] = 't'; fakeMp4[6] = 'y'; fakeMp4[7] = 'p';
        fakeMp4[8] = 'i'; fakeMp4[9] = 's'; fakeMp4[10] = 'o'; fakeMp4[11] = 'm';
        Arrays.fill(fakeMp4, 12, fakeMp4.length, (byte) 0x5A);
        byte[] sceneJson = "{\"general\":{\"orthogonalprojection\":{\"width\":1920,\"height\":1080}}}".getBytes(StandardCharsets.UTF_8);
        byte[] pkgWithVideo = buildMockPkg(
                List.of("scene.json", "materials/bg_video.mp4"),
                List.of(sceneJson, fakeMp4)
        );
        Files.write(sceneVidDir.resolve("scene.pkg"), pkgWithVideo);

        // 3. Scene item with embedded PNG inside binary scene.pkg + Mature rating
        Path sceneImgDir = workshopDir.resolve("200002");
        Files.createDirectories(sceneImgDir);
        Files.writeString(sceneImgDir.resolve("project.json"), """
                {
                  "title": "Starry Night Scene",
                  "type": "Scene",
                  "file": "scene.json",
                  "preview": "preview.png",
                  "contentrating": "Mature"
                }
                """, StandardCharsets.UTF_8);
        Files.write(sceneImgDir.resolve("preview.png"), new byte[64]);
        byte[] fakePng = new byte[30_000];
        byte[] pngSig = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};
        System.arraycopy(pngSig, 0, fakePng, 0, pngSig.length);
        ByteBuffer ihdr = ByteBuffer.wrap(fakePng, 16, 8).order(ByteOrder.BIG_ENDIAN);
        ihdr.putInt(2560);
        ihdr.putInt(1440);
        Files.write(sceneImgDir.resolve("scene.pkg"), buildMockPkg(
                List.of("materials/bg.tex"),
                List.of(fakePng)
        ));

        // 4. Web item
        Path webDir = workshopDir.resolve("300003");
        Files.createDirectories(webDir);
        Files.writeString(webDir.resolve("project.json"), """
                {
                  "title": "Audio Visualizer Web",
                  "type": "web",
                  "file": "index.html",
                  "preview": "preview.gif"
                }
                """, StandardCharsets.UTF_8);
        Files.writeString(webDir.resolve("index.html"), "<html></html>", StandardCharsets.UTF_8);
        Files.write(webDir.resolve("preview.gif"), new byte[64]);

        Path dataDir = tempDir.resolve("app-data");
        AppContext ctx = new AppContext(dataDir);
        try {
            WallpaperService service = ctx.getWallpaperService();
            WallpaperConfig cfg = service.getConfig();
            cfg.setCustomWorkshopDir(workshopDir.toString());
            service.updateConfig(cfg);

            WallpaperEngineScanner.ScanResult scan = service.scanWorkshop(true);
            assertEquals(workshopDir.toAbsolutePath().normalize(), scan.workshopDir());
            assertEquals(4, scan.items().size());

            WallpaperItem videoItem = scan.items().stream().filter(i -> "100001".equals(i.id())).findFirst().orElseThrow();
            assertEquals(WallpaperItem.Category.VIDEO, videoItem.category());
            assertEquals(WallpaperItem.MediaKind.VIDEO, videoItem.mediaKind());
            assertFalse(videoItem.isMature());

            WallpaperItem catItem = scan.items().stream().filter(i -> "3839246268".equals(i.id())).findFirst().orElseThrow();
            assertEquals(WallpaperItem.Category.SCENE_VIDEO, catItem.category());
            assertEquals(WallpaperItem.MediaKind.VIDEO, catItem.mediaKind());
            assertEquals("1920 × 1080", catItem.resolution());
            assertNotNull(catItem.pkgSlice());

            WallpaperItem imgScene = scan.items().stream().filter(i -> "200002".equals(i.id())).findFirst().orElseThrow();
            assertEquals(WallpaperItem.Category.SCENE_IMAGE, imgScene.category());
            assertEquals("2560 × 1440", imgScene.resolution());
            assertTrue(imgScene.isMature());

            WallpaperItem webItem = scan.items().stream().filter(i -> "300003".equals(i.id())).findFirst().orElseThrow();
            assertEquals(WallpaperItem.Category.WEB, webItem.category());

            // Select scene-video item & verify extraction to local cache
            service.selectWorkshopItem(catItem);
            WallpaperService.ResolvedWallpaper resolved = service.resolveActiveWallpaper(service.getConfig());
            assertTrue(resolved.active());
            assertEquals(WallpaperItem.MediaKind.VIDEO, resolved.mediaKind());
            assertNotNull(resolved.playableFile());
            assertTrue(Files.isRegularFile(resolved.playableFile()));
            assertArrayEquals(fakeMp4, Files.readAllBytes(resolved.playableFile()));

            // Update visual sliders & verify persistence across AppContext restart
            WallpaperConfig tuned = service.getConfig();
            tuned.setDimmingPercent(44);
            tuned.setBlurRadius(4);
            tuned.setAudioEnabled(true);
            tuned.setEcoPauseOnBlur(true);
            service.updateConfig(tuned);
        } finally {
            ctx.shutdown();
        }

        // Restart AppContext on same SQLite DB and verify settings survived
        AppContext restarted = new AppContext(dataDir);
        try {
            WallpaperConfig persisted = restarted.getWallpaperService().getConfig();
            assertTrue(persisted.isEnabled());
            assertEquals(WallpaperConfig.SOURCE_WORKSHOP, persisted.getSourceType());
            assertEquals("3839246268", persisted.getWorkshopId());
            assertEquals("Gemini猫", persisted.getTitle());
            assertEquals(44, persisted.getDimmingPercent());
            assertEquals(4, persisted.getBlurRadius());
            assertTrue(persisted.isAudioEnabled());
            assertTrue(persisted.isEcoPauseOnBlur());

            // Disable wallpaper clears active state
            restarted.getWallpaperService().disableWallpaper();
            assertFalse(restarted.getWallpaperService().getConfig().hasActiveSource());
        } finally {
            restarted.shutdown();
        }
    }

    private static byte[] buildMockPkg(List<String> names, List<byte[]> payloads) throws IOException {
        ByteArrayOutputStream header = new ByteArrayOutputStream();
        byte[] ver = "PKGV0001".getBytes(StandardCharsets.UTF_8);
        writeLeInt(header, ver.length);
        header.write(ver);
        writeLeInt(header, names.size());

        int currentOffset = 0;
        for (int i = 0; i < names.size(); i++) {
            byte[] nameBytes = names.get(i).getBytes(StandardCharsets.UTF_8);
            byte[] data = payloads.get(i);
            writeLeInt(header, nameBytes.length);
            header.write(nameBytes);
            writeLeInt(header, currentOffset);
            writeLeInt(header, data.length);
            currentOffset += data.length;
        }
        for (byte[] data : payloads) {
            header.write(data);
        }
        return header.toByteArray();
    }

    private static void writeLeInt(ByteArrayOutputStream out, int val) {
        ByteBuffer bb = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(val);
        out.writeBytes(bb.array());
    }
}
