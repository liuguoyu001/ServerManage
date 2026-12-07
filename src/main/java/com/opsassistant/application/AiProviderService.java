package com.opsassistant.application;

import com.opsassistant.domain.ai.AiCapability;
import com.opsassistant.domain.ai.AiProviderProfile;
import com.opsassistant.domain.ai.AiProviderType;
import com.opsassistant.domain.ai.AiTestErrorType;
import com.opsassistant.domain.ai.AiTestResult;
import com.opsassistant.infrastructure.ai.AiClient;
import com.opsassistant.infrastructure.ai.AiException;
import com.opsassistant.infrastructure.ai.AiProviderPresets;
import com.opsassistant.infrastructure.persistence.AiProviderRepository;
import com.opsassistant.infrastructure.persistence.AppSettingRepository;
import com.opsassistant.infrastructure.security.SessionSecretStore;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

public class AiProviderService {
    public record ModelListResult(
            boolean success,
            List<String> chatModels,
            List<String> embeddingModels,
            List<String> allModels,
            AiTestErrorType errorType,
            String userMessage,
            String technicalDetail
    ) {}

    private final AiProviderRepository repository;
    private final AppSettingRepository settingRepository;
    private final SessionSecretStore secretStore;
    private final AiClient aiClient;

    public AiProviderService(AiProviderRepository repository,
                             AppSettingRepository settingRepository,
                             SessionSecretStore secretStore,
                             AiClient aiClient) {
        this.repository = repository;
        this.settingRepository = settingRepository;
        this.secretStore = secretStore;
        this.aiClient = aiClient;
    }

    public void ensureDefaultPresetsIfEmpty() {
        List<AiProviderProfile> existing = repository.findAll();
        if (existing.isEmpty()) {
            AiProviderProfile deepSeek = AiProviderPresets.deepSeekPreset();
            AiProviderProfile qwen = AiProviderPresets.qwenPreset();
            repository.save(deepSeek);
            repository.save(qwen);
            settingRepository.set(AppSettingRepository.KEY_ACTIVE_CHAT_PROVIDER, deepSeek.getId());
            settingRepository.set(AppSettingRepository.KEY_ACTIVE_EMBEDDING_PROVIDER, qwen.getId());
        }
    }

    public List<AiProviderProfile> listProviders() {
        return repository.findAll();
    }

    public Optional<AiProviderProfile> findProvider(String id) {
        return repository.findById(id);
    }

    public AiProviderProfile createPreset(AiProviderType type) {
        return AiProviderPresets.forType(type);
    }

    public AiProviderProfile saveProvider(AiProviderProfile profile, String sessionApiKey) {
        validateProfileFormat(profile);
        repository.save(profile);
        if (sessionApiKey != null) {
            secretStore.putAiApiKey(profile.getId(), sessionApiKey);
        }
        return profile;
    }

    public void deleteProvider(String id) {
        secretStore.clearAiApiKey(id);
        repository.deleteById(id);
        if (getActiveChatProviderId().map(id::equals).orElse(false)) {
            settingRepository.delete(AppSettingRepository.KEY_ACTIVE_CHAT_PROVIDER);
        }
        if (getActiveEmbeddingProviderId().map(id::equals).orElse(false)) {
            settingRepository.delete(AppSettingRepository.KEY_ACTIVE_EMBEDDING_PROVIDER);
        }
    }

    public void setSessionApiKey(String providerId, String apiKey) {
        secretStore.putAiApiKey(providerId, apiKey);
    }

    public Optional<String> getSessionApiKey(String providerId) {
        return secretStore.getAiApiKey(providerId);
    }

    public boolean hasSessionApiKey(String providerId) {
        return secretStore.hasAiApiKey(providerId);
    }

    public Optional<String> getActiveChatProviderId() {
        return settingRepository.get(AppSettingRepository.KEY_ACTIVE_CHAT_PROVIDER);
    }

    public Optional<String> getActiveEmbeddingProviderId() {
        return settingRepository.get(AppSettingRepository.KEY_ACTIVE_EMBEDDING_PROVIDER);
    }

    public Optional<AiProviderProfile> getActiveChatProvider() {
        return getActiveChatProviderId().flatMap(repository::findById);
    }

    public Optional<AiProviderProfile> getActiveEmbeddingProvider() {
        return getActiveEmbeddingProviderId().flatMap(repository::findById);
    }

    public void setActiveChatProvider(String providerId) {
        if (providerId == null || providerId.isBlank()) {
            settingRepository.delete(AppSettingRepository.KEY_ACTIVE_CHAT_PROVIDER);
            return;
        }
        AiProviderProfile p = repository.findById(providerId)
                .orElseThrow(() -> new IllegalArgumentException("未找到指定的聊天服务商配置。"));
        if (!p.isChatEnabled()) {
            throw new IllegalArgumentException("服务商 [" + p.getName() + "] 未启用聊天能力。");
        }
        settingRepository.set(AppSettingRepository.KEY_ACTIVE_CHAT_PROVIDER, providerId);
    }

    public void setActiveEmbeddingProvider(String providerId) {
        if (providerId == null || providerId.isBlank()) {
            settingRepository.delete(AppSettingRepository.KEY_ACTIVE_EMBEDDING_PROVIDER);
            return;
        }
        AiProviderProfile p = repository.findById(providerId)
                .orElseThrow(() -> new IllegalArgumentException("未找到指定的向量服务商配置。"));
        if (!p.isEmbeddingEnabled()) {
            throw new IllegalArgumentException("服务商 [" + p.getName() + "] 不支持或未启用向量能力。");
        }
        settingRepository.set(AppSettingRepository.KEY_ACTIVE_EMBEDDING_PROVIDER, providerId);
    }

    public int getRagTopK() {
        return Math.max(1, Math.min(20, settingRepository.getInt(AppSettingRepository.KEY_RAG_TOP_K, 5)));
    }

    public void setRagTopK(int topK) {
        int clamped = Math.max(1, Math.min(20, topK));
        settingRepository.set(AppSettingRepository.KEY_RAG_TOP_K, String.valueOf(clamped));
    }

    public AiTestResult testChat(AiProviderProfile profile, String apiKeyOverride) {
        long start = System.currentTimeMillis();
        if (!profile.isChatEnabled()) {
            return AiTestResult.fail(AiCapability.CHAT, AiTestErrorType.CAPABILITY_NOT_SUPPORTED,
                    "该服务商未启用聊天能力。", "chatEnabled=false", 0);
        }
        String key = resolveApiKey(profile.getId(), apiKeyOverride);
        try {
            String reply = aiClient.chatCompletion(profile, key,
                    List.of(new AiClient.ChatMessage("user", "Reply with OK")), 0.0);
            long elapsed = System.currentTimeMillis() - start;
            String preview = reply == null ? "" : (reply.length() > 80 ? reply.substring(0, 80) : reply);
            return AiTestResult.okChat(elapsed, preview);
        } catch (AiException e) {
            long elapsed = System.currentTimeMillis() - start;
            return AiTestResult.fail(AiCapability.CHAT, e.getErrorType(), e.getUserMessage(), e.getTechnicalDetail(), elapsed);
        } catch (Exception e) {
            long elapsed = System.currentTimeMillis() - start;
            return AiTestResult.fail(AiCapability.CHAT, AiTestErrorType.UNKNOWN,
                    "聊天测试发生异常：" + e.getMessage(), e.toString(), elapsed);
        }
    }

    public AiTestResult testEmbedding(AiProviderProfile profile, String apiKeyOverride) {
        long start = System.currentTimeMillis();
        if (!profile.isEmbeddingEnabled()) {
            return AiTestResult.fail(AiCapability.EMBEDDING, AiTestErrorType.CAPABILITY_NOT_SUPPORTED,
                    "该服务商不支持或未启用向量能力，请选择其他向量服务商或使用关键词检索。", "embeddingEnabled=false", 0);
        }
        String key = resolveApiKey(profile.getId(), apiKeyOverride);
        try {
            List<float[]> vectors = aiClient.createEmbeddings(profile, key, List.of("health check"));
            long elapsed = System.currentTimeMillis() - start;
            if (vectors.isEmpty() || vectors.get(0) == null || vectors.get(0).length == 0) {
                return AiTestResult.fail(AiCapability.EMBEDDING, AiTestErrorType.INCOMPATIBLE_RESPONSE,
                        "向量接口返回了空向量。", "Empty vector", elapsed);
            }
            return AiTestResult.okEmbedding(elapsed, vectors.get(0).length);
        } catch (AiException e) {
            long elapsed = System.currentTimeMillis() - start;
            return AiTestResult.fail(AiCapability.EMBEDDING, e.getErrorType(), e.getUserMessage(), e.getTechnicalDetail(), elapsed);
        } catch (Exception e) {
            long elapsed = System.currentTimeMillis() - start;
            return AiTestResult.fail(AiCapability.EMBEDDING, AiTestErrorType.UNKNOWN,
                    "向量测试发生异常：" + e.getMessage(), e.toString(), elapsed);
        }
    }

    public ModelListResult fetchModels(AiProviderProfile profile, String apiKeyOverride) {
        String key = resolveApiKey(profile.getId(), apiKeyOverride);
        try {
            List<String> all = aiClient.listModels(profile, key);
            List<String> chatModels = new ArrayList<>();
            List<String> embeddingModels = new ArrayList<>();
            for (String m : all) {
                if (isEmbeddingModelId(m)) {
                    embeddingModels.add(m);
                } else if (!isNonChatUtilityModelId(m)) {
                    chatModels.add(m);
                }
            }
            if (chatModels.isEmpty()) {
                chatModels.addAll(all);
            }
            String summary = "成功获取 " + all.size() + " 个模型（聊天 " + chatModels.size()
                    + " 个，向量 " + embeddingModels.size() + " 个）";
            return new ModelListResult(true, chatModels, embeddingModels, all,
                    AiTestErrorType.NONE, summary, "");
        } catch (AiException e) {
            return new ModelListResult(false, List.of(), List.of(), List.of(),
                    e.getErrorType(), e.getUserMessage(), e.getTechnicalDetail());
        } catch (Exception e) {
            return new ModelListResult(false, List.of(), List.of(), List.of(),
                    AiTestErrorType.UNKNOWN, "获取模型列表失败：" + e.getMessage(), e.toString());
        }
    }

    public List<String> getRecommendedChatModels(AiProviderType type) {
        return AiProviderPresets.recommendedChatModels(type);
    }

    public List<String> getRecommendedEmbeddingModels(AiProviderType type) {
        return AiProviderPresets.recommendedEmbeddingModels(type);
    }

    private boolean isEmbeddingModelId(String modelId) {
        String lower = modelId.toLowerCase(Locale.ROOT);
        return lower.contains("embed") || lower.contains("bge-") || lower.contains("gte-")
                || lower.contains("m3e-") || lower.contains("e5-");
    }

    private boolean isNonChatUtilityModelId(String modelId) {
        String lower = modelId.toLowerCase(Locale.ROOT);
        return lower.contains("rerank") || lower.contains("tts") || lower.contains("whisper")
                || lower.contains("dall-e") || lower.contains("moderation") || lower.contains("wanx");
    }

    public String resolveApiKey(String providerId, String override) {
        if (override != null && !override.isBlank()) {
            return override.trim();
        }
        return secretStore.getAiApiKey(providerId).orElse("");
    }

    public void validateProfileFormat(AiProviderProfile profile) {
        if (profile.getName() == null || profile.getName().isBlank()) {
            throw new IllegalArgumentException("配置显示名称不能为空。");
        }
        if (!profile.isChatEnabled() && !profile.isEmbeddingEnabled()) {
            throw new IllegalArgumentException("至少需要启用聊天或向量能力之一。");
        }
        if (profile.isChatEnabled()) {
            validateHttpUrl(profile.getChatBaseUrl(), "Chat Base URL");
            if (profile.getChatModel() == null || profile.getChatModel().isBlank()) {
                throw new IllegalArgumentException("启用聊天能力时必须填写 Chat 模型名称。");
            }
        }
        if (profile.isEmbeddingEnabled()) {
            validateHttpUrl(profile.effectiveEmbeddingBaseUrl(), "Embedding Base URL");
            if (profile.getEmbeddingModel() == null || profile.getEmbeddingModel().isBlank()) {
                throw new IllegalArgumentException("启用向量能力时必须填写 Embedding 模型名称。");
            }
        }
        if (profile.getTimeoutSeconds() < 5 || profile.getTimeoutSeconds() > 300) {
            throw new IllegalArgumentException("请求超时时间需在 5 到 300 秒之间。");
        }
    }

    private void validateHttpUrl(String url, String fieldName) {
        if (url == null || url.isBlank()) {
            throw new IllegalArgumentException(fieldName + " 不能为空。");
        }
        try {
            URI uri = URI.create(url.trim());
            if (uri.getScheme() == null || (!"http".equalsIgnoreCase(uri.getScheme()) && !"https".equalsIgnoreCase(uri.getScheme()))
                    || uri.getHost() == null || uri.getHost().isBlank()) {
                throw new IllegalArgumentException(fieldName + " 必须是有效的 http:// 或 https:// 地址。");
            }
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(fieldName + " 格式无效：" + url);
        }
    }
}
