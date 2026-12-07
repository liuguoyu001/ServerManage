package com.opsassistant.domain.ai;

import java.util.List;

public record RagAnswer(
        String question,
        String answerMarkdown,
        RagSearchMode searchMode,
        boolean verifiedKnowledgeUsed,
        boolean generalAdviceOnly,
        String noticeBanner,
        List<Citation> citations,
        String chatProviderName,
        String chatModelName,
        String embeddingProviderName,
        String embeddingModelName
) {}
