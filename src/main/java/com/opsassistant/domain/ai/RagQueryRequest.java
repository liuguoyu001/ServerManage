package com.opsassistant.domain.ai;

public record RagQueryRequest(
        String question,
        String appNameFilter,
        String serverTagFilter,
        String versionFilter,
        boolean allowGeneralAdviceFallback
) {}
