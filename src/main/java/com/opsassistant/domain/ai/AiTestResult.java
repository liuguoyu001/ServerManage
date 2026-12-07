package com.opsassistant.domain.ai;

public record AiTestResult(
        boolean success,
        AiCapability capability,
        AiTestErrorType errorType,
        String userMessage,
        String technicalDetail,
        long latencyMs,
        Integer embeddingDimension
) {
    public static AiTestResult okChat(long latencyMs, String preview) {
        return new AiTestResult(true, AiCapability.CHAT, AiTestErrorType.NONE,
                "聊天能力测试通过（耗时 " + latencyMs + " ms）", preview, latencyMs, null);
    }

    public static AiTestResult okEmbedding(long latencyMs, int dim) {
        return new AiTestResult(true, AiCapability.EMBEDDING, AiTestErrorType.NONE,
                "向量能力测试通过（维度 " + dim + "，耗时 " + latencyMs + " ms）", "dim=" + dim, latencyMs, dim);
    }

    public static AiTestResult fail(AiCapability capability, AiTestErrorType errorType,
                                    String userMessage, String technicalDetail, long latencyMs) {
        return new AiTestResult(false, capability, errorType, userMessage, technicalDetail, latencyMs, null);
    }
}
