package com.opsassistant.infrastructure.document;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.hwpf.HWPFDocument;
import org.apache.poi.hwpf.model.StyleDescription;
import org.apache.poi.hwpf.model.StyleSheet;
import org.apache.poi.hwpf.usermodel.Paragraph;
import org.apache.poi.hwpf.usermodel.Range;
import org.apache.poi.poifs.filesystem.FileMagic;
import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses local documents (.md, .txt, .doc, .docx, .pdf, and common config/script text files)
 * into clean Markdown and inferred metadata for the personal upgrade knowledge base.
 */
public class DocumentParser {
    private static final long MAX_FILE_SIZE_BYTES = 20L * 1024 * 1024; // 20 MB

    private static final Set<String> MARKDOWN_EXTS = Set.of("md", "markdown");
    private static final Set<String> TEXT_EXTS = Set.of(
            "txt", "log", "yml", "yaml", "conf", "ini", "sh", "properties", "json", "xml"
    );

    private static final Pattern HEADING_LINE = Pattern.compile("^#{1,6}\\s+(.+?)\\s*$");
    private static final Pattern VERSION_PATTERN =
            Pattern.compile("(?i)(?:^|[-_\\s\\.v])(\\d+\\.\\d+(?:\\.\\d+)?)(?:$|[-_\\s\\u4e00-\\u9fff])");
    private static final Pattern SERVICE_APP_PATTERN =
            Pattern.compile("^([a-zA-Z][a-zA-Z0-9_-]{1,40})");
    private static final Pattern HEADING_STYLE_NUM =
            Pattern.compile("(?i)(?:heading|标题)\\s*([1-6])");

    public static boolean isSupportedFile(Path path) {
        if (path == null || !Files.isRegularFile(path)) return false;
        String ext = getExtension(path.getFileName().toString());
        return MARKDOWN_EXTS.contains(ext)
                || TEXT_EXTS.contains(ext)
                || "docx".equals(ext)
                || "doc".equals(ext)
                || "pdf".equals(ext);
    }

    public ParsedDocument parse(Path file) {
        if (file == null || !Files.exists(file) || !Files.isRegularFile(file)) {
            throw new DocumentParseException("文件不存在：" + file);
        }
        if (!Files.isReadable(file)) {
            throw new DocumentParseException("文件不可读：" + file.getFileName());
        }
        try {
            long size = Files.size(file);
            if (size == 0) {
                throw new DocumentParseException("文件内容为空：" + file.getFileName());
            }
            if (size > MAX_FILE_SIZE_BYTES) {
                throw new DocumentParseException("文件超过 20 MB 上限，无法解析：" + file.getFileName());
            }
        } catch (IOException e) {
            throw new DocumentParseException("无法读取文件属性：" + file.getFileName(), e);
        }

        String fileName = file.getFileName().toString();
        String ext = getExtension(fileName);
        List<String> warnings = new ArrayList<>();

        if (MARKDOWN_EXTS.contains(ext)) {
            return parseMarkdown(file, fileName, warnings);
        }
        if (TEXT_EXTS.contains(ext)) {
            return parsePlainText(file, fileName, ext, warnings);
        }
        if ("docx".equals(ext)) {
            return parseDocx(file, fileName, warnings);
        }
        if ("doc".equals(ext)) {
            return parseDoc(file, fileName, warnings);
        }
        if ("pdf".equals(ext)) {
            return parsePdf(file, fileName, warnings);
        }
        throw new DocumentParseException("不支持的文件格式（." + ext + "），目前支持 md、doc、docx、txt、pdf 及常见文本配置。");
    }

    private ParsedDocument parseMarkdown(Path file, String fileName, List<String> warnings) {
        String raw = readTextWithAutoCharset(file, warnings);
        FrontmatterResult fm = extractFrontmatter(raw);
        String body = normalizeMarkdown(fm.body());

        String title = firstNonBlank(
                fm.fields().get("title"),
                extractFirstHeading(body),
                stripExtension(fileName)
        );
        String appName = firstNonBlank(
                fm.fields().get("app"),
                fm.fields().get("app_name"),
                inferAppName(stripExtension(fileName))
        );
        String version = firstNonBlank(
                fm.fields().get("version"),
                fm.fields().get("applicable_version"),
                inferVersion(stripExtension(fileName) + " " + title)
        );
        List<String> serverTags = parseTagList(fm.fields().get("servers"));

        return new ParsedDocument(title, appName, version, serverTags, body, fileName, "MD", warnings);
    }

    private ParsedDocument parsePlainText(Path file, String fileName, String ext, List<String> warnings) {
        String raw = readTextWithAutoCharset(file, warnings);
        String stem = stripExtension(fileName);
        String body;
        if ("sh".equals(ext) || "yml".equals(ext) || "yaml".equals(ext)
                || "json".equals(ext) || "xml".equals(ext) || "conf".equals(ext) || "properties".equals(ext)) {
            body = "## 原始文件内容（" + fileName + "）\n\n```" + ext + "\n" + raw.trim() + "\n```";
        } else {
            body = normalizeMarkdown(raw);
        }
        String title = firstNonBlank(extractFirstHeading(body), stem);
        String appName = inferAppName(stem);
        String version = inferVersion(stem + " " + title);
        return new ParsedDocument(title, appName, version, List.of(), body, fileName, ext.toUpperCase(Locale.ROOT), warnings);
    }

    private ParsedDocument parseDocx(Path file, String fileName, List<String> warnings) {
        StringBuilder md = new StringBuilder();
        try (InputStream in = Files.newInputStream(file);
             XWPFDocument doc = new XWPFDocument(in)) {
            for (IBodyElement elem : doc.getBodyElements()) {
                if (elem instanceof XWPFParagraph p) {
                    String text = cleanInlineText(p.getText());
                    if (text.isEmpty()) continue;

                    int headingLevel = detectDocxHeadingLevel(p);
                    if (headingLevel > 0) {
                        md.append("#".repeat(Math.min(4, headingLevel))).append(' ').append(text).append("\n\n");
                    } else if (p.getNumID() != null) {
                        md.append("- ").append(text).append("\n");
                    } else {
                        md.append(text).append("\n\n");
                    }
                } else if (elem instanceof XWPFTable table) {
                    String tableMd = convertDocxTableToMarkdown(table);
                    if (!tableMd.isEmpty()) {
                        md.append(tableMd).append("\n\n");
                    }
                }
            }
        } catch (Exception e) {
            throw new DocumentParseException("解析 DOCX 文件失败（" + fileName + "）：" + e.getMessage(), e);
        }

        String body = normalizeMarkdown(md.toString());
        if (body.isBlank()) {
            warnings.add("DOCX 文档未提取到有效文本内容。");
        }
        String stem = stripExtension(fileName);
        String title = firstNonBlank(extractFirstHeading(body), stem);
        String appName = inferAppName(stem);
        String version = inferVersion(stem + " " + title);
        return new ParsedDocument(title, appName, version, List.of(), body, fileName, "DOCX", warnings);
    }

    private ParsedDocument parseDoc(Path file, String fileName, List<String> warnings) {
        FileMagic magic;
        try (InputStream raw = new BufferedInputStream(Files.newInputStream(file))) {
            magic = FileMagic.valueOf(raw);
        } catch (IOException e) {
            throw new DocumentParseException("无法读取 DOC 文件头（" + fileName + "）：" + e.getMessage(), e);
        }

        if (magic == FileMagic.OOXML) {
            warnings.add("检测到该 .doc 文件实际为新版 DOCX 格式，已自动按 DOCX 解析。");
            return parseDocx(file, fileName, warnings);
        }
        if (magic != FileMagic.OLE2) {
            warnings.add("该 .doc 文件不是标准 Word 二进制格式（检测到 " + magic + "），已尝试按纯文本解析。");
            return parsePlainText(file, fileName, "txt", warnings);
        }

        try (InputStream in = Files.newInputStream(file);
             HWPFDocument doc = new HWPFDocument(in)) {
            StyleSheet styleSheet = doc.getStyleSheet();
            Range range = doc.getRange();
            StringBuilder md = new StringBuilder();

            for (int i = 0; i < range.numParagraphs(); i++) {
                Paragraph p = range.getParagraph(i);
                String text = cleanDocControlChars(p.text());
                if (text.isEmpty()) continue;

                int headingLevel = detectDocHeadingLevel(p, styleSheet);
                if (headingLevel > 0) {
                    md.append("#".repeat(Math.min(4, headingLevel))).append(' ').append(text).append("\n\n");
                } else {
                    md.append(text).append("\n\n");
                }
            }

            String body = normalizeMarkdown(md.toString());
            if (body.isBlank()) {
                warnings.add("DOC 文档未提取到有效文本内容。");
            }
            String stem = stripExtension(fileName);
            String title = firstNonBlank(extractFirstHeading(body), stem);
            String appName = inferAppName(stem);
            String version = inferVersion(stem + " " + title);
            return new ParsedDocument(title, appName, version, List.of(), body, fileName, "DOC", warnings);
        } catch (Exception e) {
            throw new DocumentParseException("解析 DOC 文件失败（" + fileName + "）：" + e.getMessage(), e);
        }
    }

    private ParsedDocument parsePdf(Path file, String fileName, List<String> warnings) {
        String text;
        try (PDDocument doc = Loader.loadPDF(file.toFile())) {
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            text = stripper.getText(doc);
        } catch (Exception e) {
            throw new DocumentParseException("解析 PDF 文件失败（" + fileName + "）：" + e.getMessage(), e);
        }

        String body = normalizeMarkdown(text);
        if (body.isBlank()) {
            warnings.add("未从 PDF 中提取到文本，可能是纯扫描图片型 PDF（暂不支持 OCR）。");
        }
        String stem = stripExtension(fileName);
        String title = firstNonBlank(extractFirstHeading(body), stem);
        String appName = inferAppName(stem);
        String version = inferVersion(stem + " " + title);
        return new ParsedDocument(title, appName, version, List.of(), body, fileName, "PDF", warnings);
    }

    private int detectDocxHeadingLevel(XWPFParagraph p) {
        String style = p.getStyle();
        if (style != null) {
            if ("Title".equalsIgnoreCase(style) || "标题".equals(style)) {
                return 1;
            }
            Matcher m = HEADING_STYLE_NUM.matcher(style);
            if (m.find()) {
                return Integer.parseInt(m.group(1));
            }
        }
        try {
            if (p.getCTP() != null && p.getCTP().isSetPPr() && p.getCTP().getPPr().isSetOutlineLvl()) {
                int lvl = p.getCTP().getPPr().getOutlineLvl().getVal().intValue();
                if (lvl >= 0 && lvl <= 5) {
                    return lvl + 1;
                }
            }
        } catch (Exception ignored) {}
        return 0;
    }

    private int detectDocHeadingLevel(Paragraph p, StyleSheet styleSheet) {
        try {
            int lvl = p.getLvl();
            if (lvl >= 0 && lvl <= 5) {
                return lvl + 1;
            }
            if (styleSheet != null) {
                StyleDescription desc = styleSheet.getStyleDescription(p.getStyleIndex());
                if (desc != null && desc.getName() != null) {
                    Matcher m = HEADING_STYLE_NUM.matcher(desc.getName());
                    if (m.find()) {
                        return Integer.parseInt(m.group(1));
                    }
                }
            }
        } catch (Exception ignored) {}
        return 0;
    }

    private String convertDocxTableToMarkdown(XWPFTable table) {
        List<XWPFTableRow> rows = table.getRows();
        if (rows == null || rows.isEmpty()) return "";

        int maxCols = 0;
        List<List<String>> grid = new ArrayList<>();
        for (XWPFTableRow row : rows) {
            List<XWPFTableCell> cells = row.getTableCells();
            List<String> line = new ArrayList<>();
            for (XWPFTableCell cell : cells) {
                String txt = cleanInlineText(cell.getText()).replace("|", "\\|").replace("\n", " ");
                line.add(txt);
            }
            maxCols = Math.max(maxCols, line.size());
            grid.add(line);
        }
        if (maxCols == 0) return "";

        StringBuilder sb = new StringBuilder();
        for (int r = 0; r < grid.size(); r++) {
            List<String> row = grid.get(r);
            sb.append('|');
            for (int c = 0; c < maxCols; c++) {
                String val = c < row.size() ? row.get(c) : "";
                sb.append(' ').append(val).append(" |");
            }
            sb.append('\n');
            if (r == 0) {
                sb.append('|');
                for (int c = 0; c < maxCols; c++) {
                    sb.append(" --- |");
                }
                sb.append('\n');
            }
        }
        return sb.toString().trim();
    }

    private String readTextWithAutoCharset(Path file, List<String> warnings) {
        byte[] bytes;
        try {
            bytes = Files.readAllBytes(file);
        } catch (IOException e) {
            throw new DocumentParseException("读取文件失败：" + file.getFileName(), e);
        }
        try {
            String utf8 = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
            return stripBom(utf8);
        } catch (CharacterCodingException e) {
            Charset gb = Charset.isSupported("GB18030") ? Charset.forName("GB18030") : Charset.defaultCharset();
            warnings.add("文件非 UTF-8 编码，已自动使用 " + gb.name() + " 解码。");
            return stripBom(new String(bytes, gb));
        }
    }

    private String stripBom(String text) {
        if (text != null && !text.isEmpty() && text.charAt(0) == '\uFEFF') {
            return text.substring(1);
        }
        return text == null ? "" : text;
    }

    private record FrontmatterResult(Map<String, String> fields, String body) {}

    private FrontmatterResult extractFrontmatter(String text) {
        Map<String, String> fields = new LinkedHashMap<>();
        String normalized = text.replace("\r\n", "\n");
        if (!normalized.startsWith("---\n")) {
            return new FrontmatterResult(fields, normalized);
        }
        int endIdx = normalized.indexOf("\n---", 4);
        if (endIdx < 0) {
            return new FrontmatterResult(fields, normalized);
        }
        String headerBlock = normalized.substring(4, endIdx);
        for (String line : headerBlock.split("\n")) {
            int colon = line.indexOf(':');
            if (colon > 0) {
                String k = line.substring(0, colon).trim().toLowerCase(Locale.ROOT);
                String v = line.substring(colon + 1).trim();
                if ((v.startsWith("\"") && v.endsWith("\"")) || (v.startsWith("'") && v.endsWith("'"))) {
                    v = v.substring(1, v.length() - 1);
                }
                if (!k.isEmpty() && !v.isEmpty()) {
                    fields.put(k, v);
                }
            }
        }
        int bodyStart = endIdx + 4;
        if (bodyStart < normalized.length() && normalized.charAt(bodyStart) == '\n') {
            bodyStart++;
        }
        return new FrontmatterResult(fields, normalized.substring(bodyStart));
    }

    private String extractFirstHeading(String markdown) {
        if (markdown == null) return "";
        for (String line : markdown.split("\\R")) {
            Matcher m = HEADING_LINE.matcher(line.trim());
            if (m.matches()) {
                return m.group(1).trim();
            }
        }
        return "";
    }

    private String inferVersion(String text) {
        if (text == null || text.isBlank()) return "";
        Matcher m = VERSION_PATTERN.matcher(text);
        return m.find() ? m.group(1) : "";
    }

    private String inferAppName(String fileStem) {
        if (fileStem == null || fileStem.isBlank()) return "";
        Matcher m = SERVICE_APP_PATTERN.matcher(fileStem.trim());
        if (m.find()) {
            String candidate = m.group(1);
            // Strip trailing version segment like "-2.4.0" or "_v2"
            candidate = candidate.replaceAll("(?i)[-_]v?\\d+(?:\\.\\d+)*$", "");
            if (!candidate.isBlank()) {
                return candidate;
            }
        }
        return "";
    }

    private List<String> parseTagList(String raw) {
        if (raw == null || raw.isBlank()) return List.of();
        String cleaned = raw.replace("[", "").replace("]", "");
        return Arrays.stream(cleaned.split("[,，\\s]+"))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
    }

    private String cleanInlineText(String raw) {
        if (raw == null) return "";
        return raw.replace("\r", "").replace("\u0007", "").trim();
    }

    private String cleanDocControlChars(String raw) {
        if (raw == null) return "";
        // Remove Word field codes (\u0013..\u0015), bell (\u0007), vertical tab, CR
        String cleaned = raw.replaceAll("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F]", " ");
        return cleaned.replace("\r", "").trim();
    }

    private String normalizeMarkdown(String raw) {
        if (raw == null) return "";
        String norm = raw.replace("\r\n", "\n").replace("\r", "\n");
        norm = norm.replaceAll("\\n{3,}", "\n\n");
        return norm.trim();
    }

    private static String getExtension(String fileName) {
        int dot = fileName.lastIndexOf('.');
        if (dot < 0 || dot == fileName.length() - 1) return "";
        return fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private static String stripExtension(String fileName) {
        int dot = fileName.lastIndexOf('.');
        return dot > 0 ? fileName.substring(0, dot) : fileName;
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) return v.trim();
        }
        return "";
    }
}
