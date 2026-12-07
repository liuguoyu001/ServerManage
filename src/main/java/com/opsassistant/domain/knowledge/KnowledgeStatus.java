package com.opsassistant.domain.knowledge;

public enum KnowledgeStatus {
    DRAFT("草稿"),
    VERIFIED("已验证"),
    OUTDATED("已过时"),
    ARCHIVED("已归档");

    private final String displayName;

    KnowledgeStatus(String displayName) {
        this.displayName = displayName;
    }

    public String getDisplayName() {
        return displayName;
    }
}
