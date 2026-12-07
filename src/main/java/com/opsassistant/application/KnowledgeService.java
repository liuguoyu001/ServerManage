package com.opsassistant.application;

import com.opsassistant.domain.ai.AiProviderProfile;
import com.opsassistant.domain.knowledge.KnowledgeChunk;
import com.opsassistant.domain.knowledge.KnowledgeEntry;
import com.opsassistant.domain.knowledge.KnowledgeSource;
import com.opsassistant.domain.knowledge.KnowledgeStatus;
import com.opsassistant.infrastructure.ai.AiClient;
import com.opsassistant.infrastructure.document.DocumentParser;
import com.opsassistant.infrastructure.document.ParsedDocument;
import com.opsassistant.infrastructure.persistence.KnowledgeRepository;
import com.opsassistant.infrastructure.rag.MarkdownChunker;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

public class KnowledgeService {
    private static final Logger log = LoggerFactory.getLogger(KnowledgeService.class);

    public record SaveResult(KnowledgeEntry entry, int chunkCount, boolean embedded, String embeddingWarning) {}
    public record RebuildResult(int totalEntries, int totalChunks, boolean success, String message) {}
    public record ImportItemResult(
            String fileName,
            boolean success,
            KnowledgeEntry entry,
            int chunkCount,
            boolean embedded,
            List<String> warnings,
            String errorMessage
    ) {}
    public record BatchImportResult(int totalFiles, int succeeded, int failed, List<ImportItemResult> items) {}

    private final KnowledgeRepository repository;
    private final AiProviderService aiProviderService;
    private final AiClient aiClient;
    private final MarkdownChunker chunker;
    private final DocumentParser documentParser;

    public KnowledgeService(KnowledgeRepository repository,
                            AiProviderService aiProviderService,
                            AiClient aiClient,
                            MarkdownChunker chunker) {
        this.repository = repository;
        this.aiProviderService = aiProviderService;
        this.aiClient = aiClient;
        this.chunker = chunker;
        this.documentParser = new DocumentParser();
    }

    public List<KnowledgeEntry> listAll() {
        return repository.findAllEntries();
    }

    public Optional<KnowledgeEntry> findById(String id) {
        return repository.findEntryById(id);
    }

    public List<KnowledgeEntry> search(String keyword, String appName, String serverTag, KnowledgeStatus statusFilter) {
        String kw = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        String app = appName == null ? "" : appName.trim().toLowerCase(Locale.ROOT);
        String srv = serverTag == null ? "" : serverTag.trim().toLowerCase(Locale.ROOT);

        return repository.findAllEntries().stream()
                .filter(e -> statusFilter == null || e.getStatus() == statusFilter)
                .filter(e -> app.isEmpty() || (e.getAppName() != null && e.getAppName().toLowerCase(Locale.ROOT).contains(app)))
                .filter(e -> srv.isEmpty() || e.getServerTags().stream().anyMatch(t -> t.toLowerCase(Locale.ROOT).contains(srv)))
                .filter(e -> kw.isEmpty()
                        || containsIgnoreCase(e.getTitle(), kw)
                        || containsIgnoreCase(e.getAppName(), kw)
                        || containsIgnoreCase(e.getApplicableVersion(), kw)
                        || containsIgnoreCase(e.getContentMarkdown(), kw)
                        || e.getServerTags().stream().anyMatch(t -> t.toLowerCase(Locale.ROOT).contains(kw)))
                .toList();
    }

    public SaveResult saveEntry(KnowledgeEntry entry) {
        if (entry.getTitle() == null || entry.getTitle().isBlank()) {
            throw new IllegalArgumentException("手册标题不能为空。");
        }
        if (entry.getAppName() == null || entry.getAppName().isBlank()) {
            throw new IllegalArgumentException("应用名称不能为空。");
        }
        if (entry.getStatus() == KnowledgeStatus.VERIFIED && entry.getLastVerifiedAt() == null) {
            entry.setLastVerifiedAt(Instant.now());
        }

        List<KnowledgeChunk> chunks = chunker.chunk(entry.getId(), entry.getContentMarkdown());
        boolean embedded = false;
        String warning = "";

        if (!chunks.isEmpty() && entry.getStatus() != KnowledgeStatus.ARCHIVED) {
            Optional<AiProviderProfile> embProviderOpt = aiProviderService.getActiveEmbeddingProvider();
            if (embProviderOpt.isPresent()) {
                AiProviderProfile embProvider = embProviderOpt.get();
                if (embProvider.isEmbeddingEnabled()) {
                    try {
                        embedChunks(chunks, embProvider);
                        embedded = true;
                    } catch (Exception e) {
                        warning = "手册已保存并完成分块，但向量生成失败（" + e.getMessage() + "），将暂用关键词检索。";
                        log.warn("Embedding failed for entry {}: {}", entry.getId(), e.getMessage());
                    }
                } else {
                    warning = "当前向量服务未启用，手册已保存并将使用关键词检索。";
                }
            }
        }

        repository.saveEntryWithChunks(entry, chunks);
        return new SaveResult(entry, chunks.size(), embedded, warning);
    }

    public void archiveEntry(String id) {
        KnowledgeEntry entry = repository.findEntryById(id)
                .orElseThrow(() -> new IllegalArgumentException("未找到指定的知识条目。"));
        entry.setStatus(KnowledgeStatus.ARCHIVED);
        repository.saveEntryWithChunks(entry, repository.findChunksByEntryId(id));
    }

    public void deleteEntry(String id) {
        repository.deleteEntryById(id);
    }

    public ParsedDocument parseDocument(Path file) {
        return documentParser.parse(file);
    }

    public BatchImportResult importDocuments(List<Path> files,
                                             String defaultAppName,
                                             List<String> defaultServerTags,
                                             KnowledgeStatus initialStatus) {
        if (files == null || files.isEmpty()) {
            return new BatchImportResult(0, 0, 0, List.of());
        }
        KnowledgeStatus effectiveStatus = initialStatus == null ? KnowledgeStatus.DRAFT : initialStatus;
        List<ImportItemResult> results = new ArrayList<>();
        int succeeded = 0;
        int failed = 0;

        for (Path file : files) {
            String fileName = file == null ? "(unknown)" : file.getFileName().toString();
            try {
                ParsedDocument parsed = documentParser.parse(file);
                if (parsed.contentMarkdown() == null || parsed.contentMarkdown().isBlank()) {
                    failed++;
                    String err = parsed.warnings().isEmpty()
                            ? "未能从文件中提取到有效文本内容"
                            : String.join("；", parsed.warnings());
                    results.add(new ImportItemResult(fileName, false, null, 0, false, parsed.warnings(), err));
                    continue;
                }

                KnowledgeEntry entry = new KnowledgeEntry();
                entry.setTitle(parsed.suggestedTitle().isBlank() ? fileName : parsed.suggestedTitle());

                String appName = !parsed.suggestedAppName().isBlank()
                        ? parsed.suggestedAppName()
                        : (defaultAppName != null && !defaultAppName.isBlank() ? defaultAppName.trim() : "通用文档");
                entry.setAppName(appName);

                Set<String> mergedTags = new LinkedHashSet<>();
                if (defaultServerTags != null) {
                    defaultServerTags.stream().filter(t -> t != null && !t.isBlank()).forEach(mergedTags::add);
                }
                if (parsed.suggestedServerTags() != null) {
                    parsed.suggestedServerTags().stream().filter(t -> t != null && !t.isBlank()).forEach(mergedTags::add);
                }
                entry.setServerTags(new ArrayList<>(mergedTags));

                entry.setApplicableVersion(parsed.suggestedVersion());
                entry.setStatus(effectiveStatus);
                entry.setSource(KnowledgeSource.IMPORTED);
                entry.setContentMarkdown(parsed.contentMarkdown());
                entry.setNotes("由本地文件解析导入：" + parsed.originalFileName() + "（" + parsed.detectedFormat() + "）");

                SaveResult saved = saveEntry(entry);
                List<String> warnings = new ArrayList<>(parsed.warnings());
                if (saved.embeddingWarning() != null && !saved.embeddingWarning().isBlank()) {
                    warnings.add(saved.embeddingWarning());
                }
                succeeded++;
                results.add(new ImportItemResult(
                        fileName, true, saved.entry(), saved.chunkCount(), saved.embedded(), warnings, ""));
            } catch (Exception e) {
                failed++;
                log.warn("Failed to import knowledge file {}: {}", fileName, e.getMessage());
                results.add(new ImportItemResult(fileName, false, null, 0, false, List.of(), e.getMessage()));
            }
        }
        return new BatchImportResult(files.size(), succeeded, failed, results);
    }

    public boolean isIndexRebuildRequired() {
        Optional<AiProviderProfile> embOpt = aiProviderService.getActiveEmbeddingProvider();
        if (embOpt.isEmpty() || !embOpt.get().isEmbeddingEnabled()) {
            return false;
        }
        AiProviderProfile active = embOpt.get();
        return repository.hasUnindexedOrMismatchedChunks(active.getId(), active.getEmbeddingModel());
    }

    public RebuildResult rebuildAllIndexes() {
        Optional<AiProviderProfile> embOpt = aiProviderService.getActiveEmbeddingProvider();
        if (embOpt.isEmpty() || !embOpt.get().isEmbeddingEnabled()) {
            return new RebuildResult(0, 0, false, "未选择可用的向量服务商，无法重建向量索引。");
        }
        AiProviderProfile embProvider = embOpt.get();
        List<KnowledgeEntry> entries = repository.findAllEntries();
        int processedEntries = 0;
        int totalChunks = 0;

        try {
            for (KnowledgeEntry entry : entries) {
                if (entry.getStatus() == KnowledgeStatus.ARCHIVED) {
                    continue;
                }
                List<KnowledgeChunk> chunks = chunker.chunk(entry.getId(), entry.getContentMarkdown());
                if (!chunks.isEmpty()) {
                    embedChunks(chunks, embProvider);
                }
                repository.replaceChunksForEntry(entry.getId(), chunks);
                processedEntries++;
                totalChunks += chunks.size();
            }
            return new RebuildResult(processedEntries, totalChunks, true,
                    "索引重建完成：共处理 " + processedEntries + " 篇手册，" + totalChunks + " 个分块（模型："
                            + embProvider.getName() + " / " + embProvider.getEmbeddingModel() + "）。");
        } catch (Exception e) {
            return new RebuildResult(processedEntries, totalChunks, false,
                    "索引重建失败：" + e.getMessage());
        }
    }

    public int exportAllToMarkdown(Path targetDir) throws IOException {
        Files.createDirectories(targetDir);
        List<KnowledgeEntry> entries = repository.findAllEntries();
        int count = 0;
        for (KnowledgeEntry entry : entries) {
            String safeName = sanitizeFilename(entry.getAppName() + "_" + entry.getTitle())
                    + "_" + entry.getId().substring(0, 8) + ".md";
            StringBuilder md = new StringBuilder();
            md.append("---\n");
            md.append("id: ").append(entry.getId()).append('\n');
            md.append("title: ").append(entry.getTitle()).append('\n');
            md.append("app: ").append(entry.getAppName()).append('\n');
            md.append("version: ").append(entry.getApplicableVersion() == null ? "" : entry.getApplicableVersion()).append('\n');
            md.append("servers: ").append(String.join(", ", entry.getServerTags())).append('\n');
            md.append("status: ").append(entry.getStatus().name()).append('\n');
            md.append("source: ").append(entry.getSource().name()).append('\n');
            md.append("updated_at: ").append(entry.getUpdatedAt()).append('\n');
            md.append("---\n\n");
            md.append(entry.getContentMarkdown() == null ? "" : entry.getContentMarkdown());
            Files.writeString(targetDir.resolve(safeName), md.toString(), StandardCharsets.UTF_8);
            count++;
        }
        return count;
    }

    private void embedChunks(List<KnowledgeChunk> chunks, AiProviderProfile embProvider) {
        String apiKey = aiProviderService.resolveApiKey(embProvider.getId(), null);
        List<String> texts = new ArrayList<>(chunks.size());
        for (KnowledgeChunk c : chunks) {
            String header = (c.getSectionTitle() == null || c.getSectionTitle().isBlank()) ? "" : c.getSectionTitle() + "\n";
            texts.add(header + c.getContent());
        }
        List<float[]> vectors = aiClient.createEmbeddings(embProvider, apiKey, texts);
        for (int i = 0; i < chunks.size(); i++) {
            float[] vec = vectors.get(i);
            KnowledgeChunk c = chunks.get(i);
            c.setEmbedding(vec);
            c.setEmbeddingProviderId(embProvider.getId());
            c.setEmbeddingModel(embProvider.getEmbeddingModel());
            c.setEmbeddingDim(vec != null ? vec.length : null);
            c.setUpdatedAt(Instant.now());
        }
    }

    private boolean containsIgnoreCase(String text, String needle) {
        return text != null && text.toLowerCase(Locale.ROOT).contains(needle);
    }

    private String sanitizeFilename(String raw) {
        String cleaned = raw.replaceAll("[\\\\/:*?\"<>|\\s]+", "_");
        return cleaned.length() > 60 ? cleaned.substring(0, 60) : cleaned;
    }
}
