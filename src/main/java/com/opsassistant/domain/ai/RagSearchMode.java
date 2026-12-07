package com.opsassistant.domain.ai;

public enum RagSearchMode {
    HYBRID("语义 + 关键词混合检索"),
    KEYWORD_ONLY("关键词检索（降级）"),
    GENERAL_ADVICE("模型通用建议（未经本机知识库验证）"),
    NO_KNOWLEDGE("未检索到已验证知识");

    private final String displayName;

    RagSearchMode(String displayName) {
        this.displayName = displayName;
    }

    public String getDisplayName() {
        return displayName;
    }
}
