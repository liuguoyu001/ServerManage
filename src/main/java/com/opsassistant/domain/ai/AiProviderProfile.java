package com.opsassistant.domain.ai;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

public class AiProviderProfile {
    private String id;
    private String name;
    private AiProviderType providerType = AiProviderType.CUSTOM_OPENAI;
    private String chatBaseUrl = "";
    private String chatModel = "";
    private String embeddingBaseUrl = "";
    private String embeddingModel = "";
    private Map<String, String> extraHeaders = new LinkedHashMap<>();
    private int timeoutSeconds = 60;
    private boolean chatEnabled = true;
    private boolean embeddingEnabled = false;
    private Instant createdAt;
    private Instant updatedAt;

    public AiProviderProfile() {
        this.id = UUID.randomUUID().toString();
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public AiProviderType getProviderType() { return providerType; }
    public void setProviderType(AiProviderType providerType) { this.providerType = providerType; }

    public String getChatBaseUrl() { return chatBaseUrl; }
    public void setChatBaseUrl(String chatBaseUrl) { this.chatBaseUrl = chatBaseUrl; }

    public String getChatModel() { return chatModel; }
    public void setChatModel(String chatModel) { this.chatModel = chatModel; }

    public String getEmbeddingBaseUrl() { return embeddingBaseUrl; }
    public void setEmbeddingBaseUrl(String embeddingBaseUrl) { this.embeddingBaseUrl = embeddingBaseUrl; }

    public String getEmbeddingModel() { return embeddingModel; }
    public void setEmbeddingModel(String embeddingModel) { this.embeddingModel = embeddingModel; }

    public Map<String, String> getExtraHeaders() { return extraHeaders; }
    public void setExtraHeaders(Map<String, String> extraHeaders) {
        this.extraHeaders = extraHeaders == null ? new LinkedHashMap<>() : new LinkedHashMap<>(extraHeaders);
    }

    public int getTimeoutSeconds() { return timeoutSeconds; }
    public void setTimeoutSeconds(int timeoutSeconds) { this.timeoutSeconds = timeoutSeconds; }

    public boolean isChatEnabled() { return chatEnabled; }
    public void setChatEnabled(boolean chatEnabled) { this.chatEnabled = chatEnabled; }

    public boolean isEmbeddingEnabled() { return embeddingEnabled; }
    public void setEmbeddingEnabled(boolean embeddingEnabled) { this.embeddingEnabled = embeddingEnabled; }

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }

    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }

    public String effectiveEmbeddingBaseUrl() {
        if (embeddingBaseUrl != null && !embeddingBaseUrl.isBlank()) {
            return embeddingBaseUrl.trim();
        }
        return chatBaseUrl == null ? "" : chatBaseUrl.trim();
    }

    @Override
    public String toString() {
        return name + " (" + providerType.getDisplayName() + ")";
    }
}
