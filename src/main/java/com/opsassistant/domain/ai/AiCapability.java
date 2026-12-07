package com.opsassistant.domain.ai;

public enum AiCapability {
    CHAT("聊天"),
    EMBEDDING("向量");

    private final String displayName;

    AiCapability(String displayName) {
        this.displayName = displayName;
    }

    public String getDisplayName() {
        return displayName;
    }
}
