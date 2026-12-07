package com.opsassistant.infrastructure.wallpaper;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opsassistant.domain.wallpaper.WallpaperItem;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Discovers Steam Wallpaper Engine Workshop (AppID 431960) items, parses scene.pkg binary archives
 * for embedded MP4/PNG/JPEG assets, and reads optional Antigravity theme_config.json for 1-click sync.
 */
public class WallpaperEngineScanner {
    private static final Logger log = LoggerFactory.getLogger(WallpaperEngineScanner.class);
    private static final Pattern STEAM_PATH_PATTERN = Pattern.compile("SteamPath\\s+REG_SZ\\s+(.+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern VDF_PATH_PATTERN = Pattern.compile("\"path\"\\s+\"([^\"]+)\"");
    private static final Pattern ORTHO_HW_PATTERN = Pattern.compile(
            "\"orthogonalprojection\"\\s*:\\s*\\{[^}]*\"height\"\\s*:\\s*(\\d+)[^}]*\"width\"\\s*:\\s*(\\d+)");
    private static final Pattern ORTHO_WH_PATTERN = Pattern.compile(
            "\"orthogonalprojection\"\\s*:\\s*\\{[^}]*\"width\"\\s*:\\s*(\\d+)[^}]*\"height\"\\s*:\\s*(\\d+)");

    private static final byte[] PNG_MAGIC = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};
    private static final byte[] JPG_MAGIC = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};
    private static final byte[] FTYP_MAGIC = "ftyp".getBytes(StandardCharsets.US_ASCII);

    private static final List<String> PREVIEW_FALLBACKS = List.of(
            "preview.gif", "preview.jpg", "preview.jpeg", "preview.png", "preview.webp"
    );

    public record ScanResult(Path workshopDir, List<WallpaperItem> items) {}

    public record AntigravityActiveWallpaper(
            String workshopId,
            String title,
            int dimming,
            int glassBlur,
            boolean liveAudio,
            boolean livePauseBlur
    ) {}

    private final ObjectMapper objectMapper;
    private volatile ScanResult cachedScan;
    private volatile Path cachedDir;
    private volatile long cachedDirMtime = -1L;

    public WallpaperEngineScanner(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public Path resolveWorkshopDir(String customOverride) {
        if (customOverride != null && !customOverride.isBlank()) {
            Path custom = Path.of(customOverride.trim());
            if (Files.isDirectory(custom)) {
                return custom.toAbsolutePath().normalize();
            }
        }

        String envDir = System.getenv("AGY_WE_WORKSHOP_DIR");
        if (envDir != null && !envDir.isBlank()) {
            Path p = Path.of(envDir.trim());
            if (Files.isDirectory(p)) {
                return p.toAbsolutePath().normalize();
            }
        }

        Set<Path> candidates = new LinkedHashSet<>();
        boolean isWindows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
        if (isWindows) {
            querySteamRootFromRegistry().ifPresent(steamRoot -> {
                candidates.add(steamRoot.resolve("steamapps").resolve("workshop").resolve("content").resolve("431960"));
                Path vdfPath = steamRoot.resolve("steamapps").resolve("libraryfolders.vdf");
                if (Files.isRegularFile(vdfPath)) {
                    try {
                        String vdf = Files.readString(vdfPath, StandardCharsets.UTF_8);
                        Matcher m = VDF_PATH_PATTERN.matcher(vdf);
                        while (m.find()) {
                            String libStr = m.group(1).replace("\\\\", "\\");
                            candidates.add(Path.of(libStr, "steamapps", "workshop", "content", "431960"));
                        }
                    } catch (Exception ignored) {}
                }
            });

            for (String drive : List.of("C:\\", "D:\\", "E:\\", "F:\\")) {
                candidates.add(Path.of(drive, "Program Files (x86)", "Steam", "steamapps", "workshop", "content", "431960"));
                candidates.add(Path.of(drive, "Program Files", "Steam", "steamapps", "workshop", "content", "431960"));
                candidates.add(Path.of(drive, "SteamLibrary", "steamapps", "workshop", "content", "431960"));
                candidates.add(Path.of(drive, "Steam", "steamapps", "workshop", "content", "431960"));
            }
        } else {
            String home = System.getProperty("user.home", "");
            candidates.add(Path.of(home, ".local", "share", "Steam", "steamapps", "workshop", "content", "431960"));
            candidates.add(Path.of(home, "Library", "Application Support", "Steam", "steamapps", "workshop", "content", "431960"));
        }

        for (Path c : candidates) {
            try {
                Path norm = c.toAbsolutePath().normalize();
                if (Files.isDirectory(norm)) {
                    return norm;
                }
            } catch (Exception ignored) {}
        }
        return null;
    }

    public ScanResult scan(String customOverride, boolean forceRefresh) {
        Path wsDir = resolveWorkshopDir(customOverride);
        if (wsDir == null) {
            return new ScanResult(null, List.of());
        }

        long dirMtime = getLastModifiedSafe(wsDir);
        if (!forceRefresh && cachedScan != null && wsDir.equals(cachedDir) && dirMtime == cachedDirMtime) {
            return cachedScan;
        }

        List<WallpaperItem> items = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(wsDir)) {
            for (Path itemDir : stream) {
                if (!Files.isDirectory(itemDir)) continue;
                parseWorkshopItem(itemDir).ifPresent(items::add);
            }
        } catch (IOException e) {
            log.warn("Failed to scan Wallpaper Engine workshop directory {}: {}", wsDir, e.getMessage());
        }

        items.sort(Comparator.comparingLong(WallpaperItem::modifiedEpochMs).reversed()
                .thenComparing(WallpaperItem::title, String.CASE_INSENSITIVE_ORDER));

        ScanResult result = new ScanResult(wsDir, List.copyOf(items));
        this.cachedDir = wsDir;
        this.cachedDirMtime = dirMtime;
        this.cachedScan = result;
        return result;
    }

    public Optional<WallpaperItem> parseWorkshopItem(Path itemDir) {
        String id = itemDir.getFileName().toString();
        Path origPj = itemDir.resolve(".agy_orig_project.json");
        Path pjPath = Files.isRegularFile(origPj) ? origPj : itemDir.resolve("project.json");
        if (!Files.isRegularFile(pjPath)) {
            return Optional.empty();
        }
        try {
            String raw = Files.readString(pjPath, StandardCharsets.UTF_8);
            if (raw.startsWith("\uFEFF")) {
                raw = raw.substring(1);
            }
            JsonNode root = objectMapper.readTree(raw);
            String rawType = textOrEmpty(root, "type").toLowerCase(Locale.ROOT);
            if (!"video".equals(rawType) && !"scene".equals(rawType) && !"web".equals(rawType)) {
                return Optional.empty();
            }

            String title = textOrEmpty(root, "title");
            if (title.isBlank()) title = id;

            Path previewPath = resolvePreview(itemDir, textOrEmpty(root, "preview"));
            long mtimeMs = getLastModifiedSafe(itemDir);
            long totalBytes = computeShallowDirSize(itemDir);
            String sizeLabel = Math.max(1L, Math.round(totalBytes / (1024.0 * 1024.0))) + " MB";

            String contentRating = normalizeRating(textOrEmpty(root, "contentrating"));
            List<String> tags = new ArrayList<>();
            JsonNode tagsNode = root.get("tags");
            if (tagsNode != null && tagsNode.isArray()) {
                for (JsonNode tg : tagsNode) {
                    String s = tg.asText("").trim();
                    if (!s.isEmpty() && !tags.contains(s)) {
                        tags.add(s);
                    }
                }
            }

            if ("video".equals(rawType)) {
                String relFile = textOrEmpty(root, "file").replace('\\', '/');
                if (relFile.isBlank()) return Optional.empty();
                Path mediaFile = itemDir.resolve(relFile).normalize();
                if (!mediaFile.startsWith(itemDir.normalize()) || !Files.isRegularFile(mediaFile)) {
                    return Optional.empty();
                }
                mtimeMs = Math.max(mtimeMs, getLastModifiedSafe(mediaFile));
                String res = inferResolutionLabel(0, 0, title);
                return Optional.of(new WallpaperItem(
                        id, title, WallpaperItem.Category.VIDEO, WallpaperItem.MediaKind.VIDEO,
                        itemDir, mediaFile, previewPath, null, res, sizeLabel, contentRating, List.copyOf(tags), mtimeMs
                ));
            }

            if ("web".equals(rawType)) {
                if (previewPath == null) return Optional.empty();
                String res = inferResolutionLabel(0, 0, title);
                return Optional.of(new WallpaperItem(
                        id, title, WallpaperItem.Category.WEB, WallpaperItem.MediaKind.IMAGE,
                        itemDir, previewPath, previewPath, null, res, sizeLabel, contentRating, List.copyOf(tags), mtimeMs
                ));
            }

            // Scene wallpaper: inspect scene.pkg for embedded MP4 / PNG / JPEG
            Path pkgPath = itemDir.resolve("scene.pkg");
            WallpaperItem.PkgSlice slice = Files.isRegularFile(pkgPath) ? inspectScenePkg(pkgPath) : null;
            if (slice != null) {
                mtimeMs = Math.max(mtimeMs, getLastModifiedSafe(pkgPath));
                String res = inferResolutionLabel(slice.width(), slice.height(), title);
                WallpaperItem.Category cat = slice.mediaKind() == WallpaperItem.MediaKind.VIDEO
                        ? WallpaperItem.Category.SCENE_VIDEO
                        : WallpaperItem.Category.SCENE_IMAGE;
                return Optional.of(new WallpaperItem(
                        id, title, cat, slice.mediaKind(),
                        itemDir, pkgPath, previewPath, slice, res, sizeLabel, contentRating, List.copyOf(tags), mtimeMs
                ));
            }

            if (previewPath != null) {
                String res = inferResolutionLabel(0, 0, title);
                return Optional.of(new WallpaperItem(
                        id, title, WallpaperItem.Category.SCENE_IMAGE, WallpaperItem.MediaKind.IMAGE,
                        itemDir, previewPath, previewPath, null, res, sizeLabel, contentRating, List.copyOf(tags), mtimeMs
                ));
            }
            return Optional.empty();
        } catch (Exception e) {
            log.debug("Skipping unreadable Workshop item {}: {}", itemDir.getFileName(), e.getMessage());
            return Optional.empty();
        }
    }

    /**
     * Parses a Wallpaper Engine scene.pkg binary header and locates the primary embedded MP4/PNG/JPEG payload.
     */
    public static WallpaperItem.PkgSlice inspectScenePkg(Path pkgPath) {
        try (RandomAccessFile raf = new RandomAccessFile(pkgPath.toFile(), "r")) {
            long fileSize = raf.length();
            if (fileSize < 64) return null;

            int hdrLen = (int) Math.min(65536L, fileSize);
            byte[] hdrBytes = new byte[hdrLen];
            raf.readFully(hdrBytes);
            ByteBuffer bb = ByteBuffer.wrap(hdrBytes).order(ByteOrder.LITTLE_ENDIAN);

            int pos = 0;
            int verLen = bb.getInt(pos);
            pos += 4;
            if (verLen < 0 || verLen > 64 || pos + verLen + 4 > hdrLen) return null;
            pos += verLen;

            int entryCount = bb.getInt(pos);
            pos += 4;
            if (entryCount <= 0 || entryCount > 5000) return null;

            record PkgEntry(String name, long offset, long size) {}
            List<PkgEntry> entries = new ArrayList<>(entryCount);
            for (int i = 0; i < entryCount; i++) {
                if (pos + 4 > hdrLen) return null;
                int nameLen = bb.getInt(pos);
                pos += 4;
                if (nameLen < 0 || nameLen > 512 || pos + nameLen + 8 > hdrLen) return null;
                String name = new String(hdrBytes, pos, nameLen, StandardCharsets.UTF_8);
                pos += nameLen;
                long ofs = Integer.toUnsignedLong(bb.getInt(pos));
                long sz = Integer.toUnsignedLong(bb.getInt(pos + 4));
                pos += 8;
                entries.add(new PkgEntry(name, ofs, sz));
            }

            long dataBase = pos;
            int sceneW = 0;
            int sceneH = 0;
            for (PkgEntry e : entries) {
                if ("scene.json".equals(e.name()) && e.size() > 10 && e.size() < 524288
                        && dataBase + e.offset() + e.size() <= fileSize) {
                    int readSz = (int) Math.min(4096L, e.size());
                    byte[] sj = new byte[readSz];
                    raf.seek(dataBase + e.offset());
                    raf.readFully(sj);
                    String sjStr = new String(sj, StandardCharsets.UTF_8);
                    Matcher mHw = ORTHO_HW_PATTERN.matcher(sjStr);
                    Matcher mWh = ORTHO_WH_PATTERN.matcher(sjStr);
                    if (mHw.find()) {
                        sceneH = Integer.parseInt(mHw.group(1));
                        sceneW = Integer.parseInt(mHw.group(2));
                    } else if (mWh.find()) {
                        sceneW = Integer.parseInt(mWh.group(1));
                        sceneH = Integer.parseInt(mWh.group(2));
                    }
                    break;
                }
            }

            entries.sort(Comparator.comparingLong(PkgEntry::size).reversed());
            byte[] peek = new byte[16384];
            int scanned = 0;
            for (PkgEntry e : entries) {
                if (scanned >= 12) break;
                scanned++;
                if (e.size() < 25000) continue;
                long absStart = dataBase + e.offset();
                if (absStart >= fileSize) continue;
                int toRead = (int) Math.min(peek.length, Math.min(e.size(), fileSize - absStart));
                raf.seek(absStart);
                raf.readFully(peek, 0, toRead);

                int ftypIdx = indexOfBytes(peek, toRead, FTYP_MAGIC);
                if (ftypIdx >= 4 && ftypIdx < 256) {
                    long startOfs = absStart + ftypIdx - 4;
                    long len = Math.min(e.size() - (ftypIdx - 4), fileSize - startOfs);
                    return new WallpaperItem.PkgSlice(WallpaperItem.MediaKind.VIDEO, ".mp4", startOfs, len, sceneW, sceneH);
                }

                int pngIdx = indexOfBytes(peek, toRead, PNG_MAGIC);
                if (pngIdx >= 0) {
                    long startOfs = absStart + pngIdx;
                    long len = Math.min(e.size() - pngIdx, fileSize - startOfs);
                    int w = sceneW;
                    int h = sceneH;
                    if ((w == 0 || h == 0) && pngIdx + 24 <= toRead) {
                        ByteBuffer pbb = ByteBuffer.wrap(peek, pngIdx + 16, 8).order(ByteOrder.BIG_ENDIAN);
                        int pw = pbb.getInt();
                        int ph = pbb.getInt();
                        if (pw >= 64 && pw <= 16384 && ph >= 64 && ph <= 16384) {
                            w = pw;
                            h = ph;
                        }
                    }
                    return new WallpaperItem.PkgSlice(WallpaperItem.MediaKind.IMAGE, ".png", startOfs, len, w, h);
                }

                int jpgIdx = indexOfBytes(peek, toRead, JPG_MAGIC);
                if (jpgIdx >= 0) {
                    long startOfs = absStart + jpgIdx;
                    long len = Math.min(e.size() - jpgIdx, fileSize - startOfs);
                    int[] dims = (sceneW > 0 && sceneH > 0)
                            ? new int[]{sceneW, sceneH}
                            : parseJpegDimensions(peek, jpgIdx, toRead);
                    return new WallpaperItem.PkgSlice(WallpaperItem.MediaKind.IMAGE, ".jpg", startOfs, len, dims[0], dims[1]);
                }
            }
            return null;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Streams the embedded media slice from scene.pkg to a reusable local cache file.
     */
    public Path extractPkgSlice(WallpaperItem item, Path cacheDir) throws IOException {
        WallpaperItem.PkgSlice slice = item.pkgSlice();
        if (slice == null) {
            return item.mediaFile();
        }
        Files.createDirectories(cacheDir);
        String safeId = item.id().replaceAll("[^A-Za-z0-9._-]", "_");
        Path target = cacheDir.resolve(safeId + slice.extension());
        if (Files.isRegularFile(target) && Files.size(target) == slice.length()) {
            return target;
        }

        Path tmp = cacheDir.resolve(safeId + slice.extension() + ".tmp");
        try (RandomAccessFile raf = new RandomAccessFile(item.mediaFile().toFile(), "r");
             OutputStream out = Files.newOutputStream(tmp)) {
            raf.seek(slice.offset());
            byte[] buf = new byte[64 * 1024];
            long remaining = slice.length();
            while (remaining > 0) {
                int toRead = (int) Math.min(buf.length, remaining);
                int n = raf.read(buf, 0, toRead);
                if (n < 0) break;
                out.write(buf, 0, n);
                remaining -= n;
            }
        }
        Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        return target;
    }

    /**
     * Reads Antigravity Custom Theme's theme_config.json (if present) so the user can 1-click sync
     * their currently active Antigravity Wallpaper Engine wallpaper.
     */
    public Optional<AntigravityActiveWallpaper> detectAntigravityActiveWallpaper() {
        String userHome = System.getProperty("user.home", "");
        if (userHome.isBlank()) return Optional.empty();
        Path cfgPath = Path.of(userHome, ".gemini", "config", "skills", "antigravity-custom-theme", "theme_config.json");
        if (!Files.isRegularFile(cfgPath)) {
            return Optional.empty();
        }
        try {
            JsonNode root = objectMapper.readTree(Files.readString(cfgPath, StandardCharsets.UTF_8));
            JsonNode liveWp = root.get("liveWp");
            if (liveWp == null || !liveWp.isObject()) return Optional.empty();
            String id = textOrEmpty(liveWp, "id");
            if (id.isBlank()) return Optional.empty();
            String title = textOrEmpty(liveWp, "title");
            int dimming = root.path("dimming").asInt(36);
            int blur = root.path("glassBlur").asInt(0);
            boolean audio = root.path("liveAudio").asBoolean(false);
            boolean pauseBlur = root.path("livePauseBlur").asBoolean(false);
            return Optional.of(new AntigravityActiveWallpaper(
                    id, title.isBlank() ? id : title, dimming, blur, audio, pauseBlur
            ));
        } catch (Exception e) {
            log.debug("Could not read Antigravity theme_config.json: {}", e.getMessage());
            return Optional.empty();
        }
    }

    private Optional<Path> querySteamRootFromRegistry() {
        try {
            Process p = new ProcessBuilder("reg", "query", "HKCU\\Software\\Valve\\Steam", "/v", "SteamPath")
                    .redirectErrorStream(true)
                    .start();
            StringBuilder out = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    out.append(line).append('\n');
                }
            }
            if (!p.waitFor(1500, TimeUnit.MILLISECONDS)) {
                p.destroyForcibly();
                return Optional.empty();
            }
            Matcher m = STEAM_PATH_PATTERN.matcher(out.toString());
            if (m.find()) {
                String rawPath = m.group(1).trim().replace('/', '\\');
                if (!rawPath.isBlank()) {
                    return Optional.of(Path.of(rawPath));
                }
            }
        } catch (Exception ignored) {}
        return Optional.empty();
    }

    private Path resolvePreview(Path itemDir, String relPreview) {
        if (relPreview != null && !relPreview.isBlank()) {
            Path p = itemDir.resolve(relPreview.replace('\\', '/')).normalize();
            if (p.startsWith(itemDir.normalize()) && Files.isRegularFile(p)) {
                return p;
            }
        }
        for (String name : PREVIEW_FALLBACKS) {
            Path p = itemDir.resolve(name);
            if (Files.isRegularFile(p)) {
                return p;
            }
        }
        return null;
    }

    private long computeShallowDirSize(Path dir) {
        long sum = 0L;
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir)) {
            for (Path p : stream) {
                if (".agy_orig_project.json".equals(p.getFileName().toString())) continue;
                if (Files.isRegularFile(p)) {
                    sum += Files.size(p);
                }
            }
        } catch (Exception ignored) {}
        return sum;
    }

    private long getLastModifiedSafe(Path path) {
        try {
            return Files.getLastModifiedTime(path).toMillis();
        } catch (Exception e) {
            return 0L;
        }
    }

    private String normalizeRating(String raw) {
        String s = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        if ("mature".equals(s) || "r".equals(s) || "18+".equals(s) || "adult".equals(s)) {
            return "mature";
        }
        if ("questionable".equals(s) || "pg13".equals(s) || "pg-13".equals(s)) {
            return "questionable";
        }
        return "everyone";
    }

    private String inferResolutionLabel(int w, int h, String title) {
        if (w > 0 && h > 0) {
            boolean is4k = w >= 3800 || h >= 2100;
            return is4k ? (w + " × " + h + " (4K)") : (w + " × " + h);
        }
        String t = title == null ? "" : title.toLowerCase(Locale.ROOT);
        if (t.contains("4k") || t.contains("2160")) return "3840 × 2160 (4K)";
        if (t.contains("2k") || t.contains("1440")) return "2560 × 1440 (2K)";
        if (t.contains("1080")) return "1920 × 1080";
        return "高清壁纸";
    }

    private static String textOrEmpty(JsonNode node, String field) {
        JsonNode v = node.get(field);
        return v == null || v.isNull() ? "" : v.asText("").trim();
    }

    private static int indexOfBytes(byte[] haystack, int len, byte[] needle) {
        outer:
        for (int i = 0; i <= len - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (haystack[i + j] != needle[j]) continue outer;
            }
            return i;
        }
        return -1;
    }

    private static int[] parseJpegDimensions(byte[] data, int start, int len) {
        int i = start + 2;
        while (i + 9 < len) {
            if ((data[i] & 0xFF) != 0xFF) {
                i++;
                continue;
            }
            int marker = data[i + 1] & 0xFF;
            if (marker == 0xFF) {
                i++;
                continue;
            }
            if (marker == 0xC0 || marker == 0xC1 || marker == 0xC2) {
                int h = ((data[i + 5] & 0xFF) << 8) | (data[i + 6] & 0xFF);
                int w = ((data[i + 7] & 0xFF) << 8) | (data[i + 8] & 0xFF);
                if (w >= 64 && w <= 16384 && h >= 64 && h <= 16384) {
                    return new int[]{w, h};
                }
                break;
            }
            if (marker == 0xD8 || marker == 0xD9) break;
            int segLen = ((data[i + 2] & 0xFF) << 8) | (data[i + 3] & 0xFF);
            if (segLen < 2) break;
            i += 2 + segLen;
        }
        return new int[]{0, 0};
    }
}
