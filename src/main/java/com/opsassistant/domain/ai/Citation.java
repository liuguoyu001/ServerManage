package com.opsassistant.domain.ai;

import com.opsassistant.domain.knowledge.KnowledgeStatus;

public record Citation(
        String chunkId,
        String entryId,
        String entryTitle,
        String appName,
        String sectionTitle,
        KnowledgeStatus entryStatus,
        double score,
        String snippet
) {}
