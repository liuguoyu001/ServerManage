package com.opsassistant.infrastructure.document;

import java.util.List;

public record ParsedDocument(
        String suggestedTitle,
        String suggestedAppName,
        String suggestedVersion,
        List<String> suggestedServerTags,
        String contentMarkdown,
        String originalFileName,
        String detectedFormat,
        List<String> warnings
) {}
