package com.opsassistant.domain.knowledge;

import java.time.Instant;
import java.util.UUID;

public class KnowledgeChunk {
    private String id;
    private String entryId;
    private int chunkIndex;
    private String sectionTitle;
    private String content;
    private int charOffset;
    private float[] embedding;
    private String embeddingProviderId;
    private String embeddingModel;
    private Integer embeddingDim;
    private Instant updatedAt;

    public KnowledgeChunk() {
        this.id = UUID.randomUUID().toString();
        this.updatedAt = Instant.now();
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getEntryId() { return entryId; }
    public void setEntryId(String entryId) { this.entryId = entryId; }

    public int getChunkIndex() { return chunkIndex; }
    public void setChunkIndex(int chunkIndex) { this.chunkIndex = chunkIndex; }

    public String getSectionTitle() { return sectionTitle; }
    public void setSectionTitle(String sectionTitle) { this.sectionTitle = sectionTitle; }

    public String getContent() { return content; }
    public void setContent(String content) { this.content = content; }

    public int getCharOffset() { return charOffset; }
    public void setCharOffset(int charOffset) { this.charOffset = charOffset; }

    public float[] getEmbedding() { return embedding; }
    public void setEmbedding(float[] embedding) { this.embedding = embedding; }

    public String getEmbeddingProviderId() { return embeddingProviderId; }
    public void setEmbeddingProviderId(String embeddingProviderId) { this.embeddingProviderId = embeddingProviderId; }

    public String getEmbeddingModel() { return embeddingModel; }
    public void setEmbeddingModel(String embeddingModel) { this.embeddingModel = embeddingModel; }

    public Integer getEmbeddingDim() { return embeddingDim; }
    public void setEmbeddingDim(Integer embeddingDim) { this.embeddingDim = embeddingDim; }

    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
