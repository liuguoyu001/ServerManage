package com.opsassistant.infrastructure.ai;

import com.opsassistant.domain.ai.AiProviderProfile;

import java.util.List;

public interface AiClient {
    record ChatMessage(String role, String content) {}

    String chatCompletion(AiProviderProfile profile, String apiKey, List<ChatMessage> messages, double temperature);

    List<float[]> createEmbeddings(AiProviderProfile profile, String apiKey, List<String> inputs);

    List<String> listModels(AiProviderProfile profile, String apiKey);
}
