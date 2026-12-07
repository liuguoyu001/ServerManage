package com.opsassistant;

import com.opsassistant.app.AppContext;
import com.opsassistant.application.KnowledgeService;
import com.opsassistant.domain.knowledge.KnowledgeEntry;
import com.opsassistant.domain.knowledge.KnowledgeSource;
import com.opsassistant.domain.knowledge.KnowledgeStatus;
import com.opsassistant.infrastructure.document.DocumentParser;
import com.opsassistant.infrastructure.document.ParsedDocument;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.OutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DocumentImportTest {

    private final DocumentParser parser = new DocumentParser();

    @Test
    void parsesMarkdownWithFrontmatterAndGbkTxt(@TempDir Path tempDir) throws Exception {
        Path mdFile = tempDir.resolve("order-service-2.5.0.md");
        Files.writeString(mdFile, """
                ---
                title: 订单服务 2.5.0 发布手册
                app: order-service
                version: 2.5.0
                servers: prod-01, prod-02
                ---
                ## 升级步骤
                1. 备份旧 jar
                2. 启动新版本
                """, StandardCharsets.UTF_8);

        ParsedDocument md = parser.parse(mdFile);
        assertEquals("订单服务 2.5.0 发布手册", md.suggestedTitle());
        assertEquals("order-service", md.suggestedAppName());
        assertEquals("2.5.0", md.suggestedVersion());
        assertEquals(List.of("prod-01", "prod-02"), md.suggestedServerTags());
        assertTrue(md.contentMarkdown().contains("## 升级步骤"));
        assertFalse(md.contentMarkdown().contains("title: 订单服务"));

        // GB18030 / GBK encoded .txt file
        Path gbkTxt = tempDir.resolve("payment-service-1.2.0升级说明.txt");
        Files.write(gbkTxt, "支付服务升级前请先检查数据库连接池配置。".getBytes(Charset.forName("GB18030")));

        ParsedDocument txt = parser.parse(gbkTxt);
        assertEquals("TXT", txt.detectedFormat());
        assertEquals("payment-service", txt.suggestedAppName());
        assertEquals("1.2.0", txt.suggestedVersion());
        assertTrue(txt.contentMarkdown().contains("数据库连接池配置"));
        assertFalse(txt.warnings().isEmpty());
    }

    @Test
    void parsesDocxWithHeadingsAndTableAndDocFallbackAndPdf(@TempDir Path tempDir) throws Exception {
        Path docxFile = tempDir.resolve("billing-service-3.1.0.docx");
        try (XWPFDocument doc = new XWPFDocument(); OutputStream out = Files.newOutputStream(docxFile)) {
            XWPFParagraph h1 = doc.createParagraph();
            h1.setStyle("Heading1");
            h1.createRun().setText("计费服务 3.1.0 升级方案");

            XWPFParagraph h2 = doc.createParagraph();
            h2.setStyle("Heading2");
            h2.createRun().setText("前置检查");

            XWPFParagraph body = doc.createParagraph();
            body.createRun().setText("确认 /opt/billing 目录剩余磁盘大于 5GB。");

            XWPFTable table = doc.createTable(2, 2);
            table.getRow(0).getCell(0).setText("参数");
            table.getRow(0).getCell(1).setText("值");
            table.getRow(1).getCell(0).setText("port");
            table.getRow(1).getCell(1).setText("9090");

            doc.write(out);
        }

        ParsedDocument docx = parser.parse(docxFile);
        assertEquals("DOCX", docx.detectedFormat());
        assertEquals("计费服务 3.1.0 升级方案", docx.suggestedTitle());
        assertEquals("billing-service", docx.suggestedAppName());
        assertEquals("3.1.0", docx.suggestedVersion());
        assertTrue(docx.contentMarkdown().contains("# 计费服务 3.1.0 升级方案"));
        assertTrue(docx.contentMarkdown().contains("## 前置检查"));
        assertTrue(docx.contentMarkdown().contains("| 参数 | 值 |"));
        assertTrue(docx.contentMarkdown().contains("| port | 9090 |"));

        // .doc extension actually containing OOXML should transparently parse via fallback
        Path misnamedDoc = tempDir.resolve("legacy-copy.doc");
        Files.copy(docxFile, misnamedDoc);
        ParsedDocument docFallback = parser.parse(misnamedDoc);
        assertTrue(docFallback.contentMarkdown().contains("计费服务 3.1.0 升级方案"));
        assertTrue(docFallback.warnings().stream().anyMatch(w -> w.contains("DOCX")));

        // PDF document
        Path pdfFile = tempDir.resolve("gateway-2.0.1.pdf");
        try (PDDocument pdf = new PDDocument()) {
            PDPage page = new PDPage();
            pdf.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(pdf, page)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                cs.newLineAtOffset(50, 700);
                cs.showText("Gateway 2.0.1 Upgrade Guide: restart systemd gateway.service");
                cs.endText();
            }
            pdf.save(pdfFile.toFile());
        }

        ParsedDocument pdfParsed = parser.parse(pdfFile);
        assertEquals("PDF", pdfParsed.detectedFormat());
        assertEquals("gateway", pdfParsed.suggestedAppName());
        assertEquals("2.0.1", pdfParsed.suggestedVersion());
        assertTrue(pdfParsed.contentMarkdown().contains("Gateway 2.0.1 Upgrade Guide"));
    }

    @Test
    void batchImportCreatesIndexedKnowledgeEntries(@TempDir Path tempDir) throws Exception {
        Path mdFile = tempDir.resolve("deploy-notes.md");
        Files.writeString(mdFile, "# 库存服务升级步骤\n\n## 重启命令\n```bash\nsystemctl restart inventory\n```\n",
                StandardCharsets.UTF_8);

        Path txtFile = tempDir.resolve("redis-ops.txt");
        Files.writeString(txtFile, "Redis 集群主从切换检查清单与回滚说明", StandardCharsets.UTF_8);

        Path unsupported = tempDir.resolve("binary.exe");
        Files.write(unsupported, new byte[]{1, 2, 3, 4});

        AppContext ctx = new AppContext(tempDir.resolve("app-data"));
        try {
            KnowledgeService.BatchImportResult result = ctx.getKnowledgeService().importDocuments(
                    List.of(mdFile, txtFile, unsupported),
                    "default-ops-app",
                    List.of("prod-01"),
                    KnowledgeStatus.DRAFT
            );

            assertEquals(3, result.totalFiles());
            assertEquals(2, result.succeeded());
            assertEquals(1, result.failed());

            List<KnowledgeEntry> all = ctx.getKnowledgeService().listAll();
            assertEquals(2, all.size());
            assertTrue(all.stream().allMatch(e -> e.getSource() == KnowledgeSource.IMPORTED));
            assertTrue(all.stream().allMatch(e -> e.getStatus() == KnowledgeStatus.DRAFT));
            assertTrue(all.stream().anyMatch(e -> "库存服务升级步骤".equals(e.getTitle())));
            assertTrue(all.stream().allMatch(e -> e.getServerTags().contains("prod-01")));
        } finally {
            ctx.shutdown();
        }
    }
}
