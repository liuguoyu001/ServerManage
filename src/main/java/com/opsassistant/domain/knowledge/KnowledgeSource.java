package com.opsassistant.domain.knowledge;

public enum KnowledgeSource {
    MANUAL("手写"),
    AI_REFINED("AI 回答整理"),
    IMPORTED("历史记录导入");

    private final String displayName;

    KnowledgeSource(String displayName) {
        this.displayName = displayName;
    }

    public String getDisplayName() {
        return displayName;
    }
}
