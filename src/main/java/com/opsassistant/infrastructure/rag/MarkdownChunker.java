package com.opsassistant.infrastructure.rag;

import com.opsassistant.domain.knowledge.KnowledgeChunk;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Splits Markdown knowledge entries by headings and paragraphs while preserving section titles and offsets.
 */
public class MarkdownChunker {
    private static final Pattern HEADING_PATTERN = Pattern.compile("^(#{1,4})\\s+(.+?)\\s*$");
    private final int maxChunkChars;
    private final int overlapChars;

    public MarkdownChunker() {
        this(600, 80);
    }

    public MarkdownChunker(int maxChunkChars, int overlapChars) {
        this.maxChunkChars = Math.max(150, maxChunkChars);
        this.overlapChars = Math.max(0, Math.min(overlapChars, maxChunkChars / 3));
    }

    public List<KnowledgeChunk> chunk(String entryId, String markdown) {
        List<KnowledgeChunk> result = new ArrayList<>();
        if (markdown == null || markdown.isBlank()) {
            return result;
        }

        List<Section> sections = splitIntoSections(markdown);
        int chunkIndex = 0;

        for (Section section : sections) {
            String body = section.content().trim();
            if (body.isEmpty()) {
                continue;
            }
            List<String> pieces = splitParagraphsWithLimit(body);
            int localOffset = 0;
            for (String piece : pieces) {
                KnowledgeChunk chunk = new KnowledgeChunk();
                chunk.setEntryId(entryId);
                chunk.setChunkIndex(chunkIndex++);
                chunk.setSectionTitle(section.title());
                chunk.setContent(piece);
                chunk.setCharOffset(section.startOffset() + localOffset);
                result.add(chunk);
                localOffset += Math.max(1, piece.length() - overlapChars);
            }
        }
        return result;
    }

    private record Section(String title, String content, int startOffset) {}

    private List<Section> splitIntoSections(String markdown) {
        List<Section> sections = new ArrayList<>();
        String[] lines = markdown.split("\\R", -1);
        String currentTitle = "正文";
        StringBuilder currentBody = new StringBuilder();
        int currentStart = 0;
        int cursor = 0;
        boolean inCodeBlock = false;

        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.startsWith("```")) {
                inCodeBlock = !inCodeBlock;
            }
            if (!inCodeBlock) {
                Matcher m = HEADING_PATTERN.matcher(trimmed);
                if (m.matches()) {
                    if (!currentBody.isEmpty()) {
                        sections.add(new Section(currentTitle, currentBody.toString(), currentStart));
                        currentBody.setLength(0);
                    }
                    currentTitle = m.group(2).trim();
                    currentStart = cursor;
                    currentBody.append(line).append('\n');
                    cursor += line.length() + 1;
                    continue;
                }
            }
            currentBody.append(line).append('\n');
            cursor += line.length() + 1;
        }
        if (!currentBody.isEmpty()) {
            sections.add(new Section(currentTitle, currentBody.toString(), currentStart));
        }
        return sections;
    }

    private List<String> splitParagraphsWithLimit(String text) {
        List<String> chunks = new ArrayList<>();
        if (text.length() <= maxChunkChars) {
            chunks.add(text);
            return chunks;
        }

        String[] paragraphs = text.split("\\n\\s*\\n");
        StringBuilder buffer = new StringBuilder();
        for (String para : paragraphs) {
            String p = para.trim();
            if (p.isEmpty()) continue;

            if (buffer.length() + p.length() + 2 <= maxChunkChars) {
                if (!buffer.isEmpty()) buffer.append("\n\n");
                buffer.append(p);
            } else {
                if (!buffer.isEmpty()) {
                    chunks.add(buffer.toString());
                    String tail = overlapTail(buffer.toString());
                    buffer.setLength(0);
                    if (!tail.isEmpty() && tail.length() + p.length() + 2 <= maxChunkChars) {
                        buffer.append(tail).append("\n\n");
                    }
                }
                if (p.length() <= maxChunkChars) {
                    buffer.append(p);
                } else {
                    // Hard split long paragraph/code block with overlap
                    int start = 0;
                    while (start < p.length()) {
                        int end = Math.min(p.length(), start + maxChunkChars);
                        chunks.add(p.substring(start, end));
                        if (end >= p.length()) break;
                        start = Math.max(start + 1, end - overlapChars);
                    }
                }
            }
        }
        if (!buffer.isEmpty()) {
            chunks.add(buffer.toString());
        }
        return chunks;
    }

    private String overlapTail(String text) {
        if (overlapChars <= 0 || text.length() <= overlapChars) {
            return "";
        }
        return text.substring(text.length() - overlapChars).trim();
    }
}
