package com.opsassistant.infrastructure.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.opsassistant.domain.ai.AiCapability;
import com.opsassistant.domain.ai.AiProviderProfile;
import com.opsassistant.domain.ai.AiProviderType;
import com.opsassistant.domain.ai.AiTestErrorType;
import com.opsassistant.infrastructure.security.LogSanitizer;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class OpenAiCompatibleAiClient implements AiClient {
    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;

    public OpenAiCompatibleAiClient(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(15))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    @Override
    public String chatCompletion(AiProviderProfile profile, String apiKey, List<ChatMessage> messages, double temperature) {
        if (!profile.isChatEnabled()) {
            throw new AiException(AiCapability.CHAT, AiTestErrorType.CAPABILITY_NOT_SUPPORTED,
                    "当前服务商 [" + profile.getName() + "] 未启用聊天能力。", "chatEnabled=false");
        }
        URI uri = buildEndpointUri(profile.getChatBaseUrl(), "/chat/completions", AiCapability.CHAT);
        if (profile.getChatModel() == null || profile.getChatModel().isBlank()) {
            throw new AiException(AiCapability.CHAT, AiTestErrorType.MODEL_NOT_FOUND,
                    "未配置聊天模型名称。", "Empty chatModel");
        }

        ObjectNode payload = objectMapper.createObjectNode();
        payload.put("model", profile.getChatModel().trim());
        payload.put("temperature", temperature);
        ArrayNode msgArray = payload.putArray("messages");
        for (ChatMessage m : messages) {
            ObjectNode item = msgArray.addObject();
            item.put("role", m.role());
            item.put("content", m.content());
        }

        HttpResponse<String> response = sendJsonPost(uri, profile, apiKey, payload, AiCapability.CHAT);
        validateHttpStatus(response, profile, apiKey, AiCapability.CHAT);

        try {
            JsonNode root = objectMapper.readTree(response.body());
            JsonNode choices = root.path("choices");
            if (!choices.isArray() || choices.isEmpty()) {
                throw new AiException(AiCapability.CHAT, AiTestErrorType.INCOMPATIBLE_RESPONSE,
                        "聊天接口返回格式不兼容（缺少 choices 字段）。", truncateBody(response.body(), apiKey));
            }
            JsonNode content = choices.get(0).path("message").path("content");
            if (content.isMissingNode() || content.isNull()) {
                throw new AiException(AiCapability.CHAT, AiTestErrorType.INCOMPATIBLE_RESPONSE,
                        "聊天接口返回格式不兼容（缺少 message.content）。", truncateBody(response.body(), apiKey));
            }
            return content.asText();
        } catch (AiException e) {
            throw e;
        } catch (Exception e) {
            throw new AiException(AiCapability.CHAT, AiTestErrorType.INCOMPATIBLE_RESPONSE,
                    "解析聊天接口 JSON 响应失败。", LogSanitizer.sanitize(e.getMessage(), apiKey), e);
        }
    }

    @Override
    public List<float[]> createEmbeddings(AiProviderProfile profile, String apiKey, List<String> inputs) {
        if (!profile.isEmbeddingEnabled()) {
            throw new AiException(AiCapability.EMBEDDING, AiTestErrorType.CAPABILITY_NOT_SUPPORTED,
                    "服务商 [" + profile.getName() + "] 未启用或不支持向量能力，请选择支持向量的服务商或使用关键词检索。",
                    "embeddingEnabled=false");
        }
        if (inputs == null || inputs.isEmpty()) {
            return List.of();
        }
        URI uri = buildEndpointUri(profile.effectiveEmbeddingBaseUrl(), "/embeddings", AiCapability.EMBEDDING);
        if (profile.getEmbeddingModel() == null || profile.getEmbeddingModel().isBlank()) {
            throw new AiException(AiCapability.EMBEDDING, AiTestErrorType.MODEL_NOT_FOUND,
                    "未配置向量模型名称。", "Empty embeddingModel");
        }

        ObjectNode payload = objectMapper.createObjectNode();
        payload.put("model", profile.getEmbeddingModel().trim());
        ArrayNode inputArr = payload.putArray("input");
        for (String text : inputs) {
            inputArr.add(text == null ? "" : text);
        }

        HttpResponse<String> response = sendJsonPost(uri, profile, apiKey, payload, AiCapability.EMBEDDING);
        validateHttpStatus(response, profile, apiKey, AiCapability.EMBEDDING);

        try {
            JsonNode root = objectMapper.readTree(response.body());
            JsonNode data = root.path("data");
            if (!data.isArray() || data.size() != inputs.size()) {
                throw new AiException(AiCapability.EMBEDDING, AiTestErrorType.INCOMPATIBLE_RESPONSE,
                        "向量接口返回格式不兼容或条数不匹配。", truncateBody(response.body(), apiKey));
            }
            List<float[]> vectors = new ArrayList<>(inputs.size());
            for (int i = 0; i < data.size(); i++) {
                vectors.add(null);
            }
            for (int i = 0; i < data.size(); i++) {
                JsonNode item = data.get(i);
                int idx = item.has("index") ? item.get("index").asInt(i) : i;
                JsonNode emb = item.path("embedding");
                if (!emb.isArray() || emb.isEmpty()) {
                    throw new AiException(AiCapability.EMBEDDING, AiTestErrorType.INCOMPATIBLE_RESPONSE,
                            "向量接口返回缺少有效 embedding 数组。", truncateBody(response.body(), apiKey));
                }
                float[] vec = new float[emb.size()];
                for (int j = 0; j < emb.size(); j++) {
                    vec[j] = (float) emb.get(j).asDouble();
                }
                if (idx >= 0 && idx < vectors.size()) {
                    vectors.set(idx, vec);
                } else {
                    vectors.set(i, vec);
                }
            }
            return vectors;
        } catch (AiException e) {
            throw e;
        } catch (Exception e) {
            throw new AiException(AiCapability.EMBEDDING, AiTestErrorType.INCOMPATIBLE_RESPONSE,
                    "解析向量接口 JSON 响应失败。", LogSanitizer.sanitize(e.getMessage(), apiKey), e);
        }
    }

    @Override
    public List<String> listModels(AiProviderProfile profile, String apiKey) {
        String base = (profile.getChatBaseUrl() != null && !profile.getChatBaseUrl().isBlank())
                ? profile.getChatBaseUrl()
                : profile.effectiveEmbeddingBaseUrl();
        URI uri = buildEndpointUri(base, "/models", AiCapability.CHAT);

        int timeoutSec = Math.max(5, Math.min(30, profile.getTimeoutSeconds()));
        HttpResponse<String> response;
        try {
            HttpRequest.Builder reqBuilder = HttpRequest.newBuilder(uri)
                    .timeout(Duration.ofSeconds(timeoutSec))
                    .header("Accept", "application/json")
                    .GET();
            if (apiKey != null && !apiKey.isBlank()) {
                reqBuilder.header("Authorization", "Bearer " + apiKey.trim());
                if (profile.getProviderType() == AiProviderType.ANTHROPIC) {
                    reqBuilder.header("x-api-key", apiKey.trim());
                    reqBuilder.header("anthropic-version", "2023-06-01");
                }
            }
            if (profile.getExtraHeaders() != null) {
                for (Map.Entry<String, String> entry : profile.getExtraHeaders().entrySet()) {
                    if (entry.getKey() != null && !entry.getKey().isBlank() && entry.getValue() != null) {
                        reqBuilder.header(entry.getKey().trim(), entry.getValue().trim());
                    }
                }
            }
            response = httpClient.send(reqBuilder.build(), HttpResponse.BodyHandlers.ofString());
        } catch (HttpTimeoutException e) {
            throw new AiException(AiCapability.CHAT, AiTestErrorType.TIMEOUT,
                    "获取模型列表超时（" + timeoutSec + " 秒），请检查网络或接口地址。",
                    LogSanitizer.sanitize(e.getMessage(), apiKey), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AiException(AiCapability.CHAT, AiTestErrorType.TIMEOUT,
                    "获取模型列表已取消。", "Interrupted", e);
        } catch (IOException e) {
            throw new AiException(AiCapability.CHAT, AiTestErrorType.NETWORK_ERROR,
                    "无法连接 " + profile.getName() + "（" + uri.getHost() + "），请检查网络或 Base URL。",
                    LogSanitizer.sanitize(e.getMessage(), apiKey), e);
        }

        validateHttpStatus(response, profile, apiKey, AiCapability.CHAT);

        try {
            JsonNode root = objectMapper.readTree(response.body());
            JsonNode data = root.isArray() ? root : root.path("data");
            if (!data.isArray()) {
                data = root.path("models");
            }
            if (!data.isArray()) {
                throw new AiException(AiCapability.CHAT, AiTestErrorType.INCOMPATIBLE_RESPONSE,
                        "模型列表接口返回格式不兼容（未找到 data 数组），可手动输入模型名称。",
                        truncateBody(response.body(), apiKey));
            }
            List<String> models = new ArrayList<>();
            for (JsonNode item : data) {
                String id = item.isTextual() ? item.asText()
                        : (item.has("id") ? item.get("id").asText() : item.path("name").asText(""));
                if (id != null && !id.isBlank()) {
                    String cleaned = id.trim();
                    if (profile.getProviderType() == AiProviderType.GOOGLE_GEMINI && cleaned.startsWith("models/")) {
                        cleaned = cleaned.substring("models/".length());
                    }
                    if (!cleaned.isBlank() && !models.contains(cleaned)) {
                        models.add(cleaned);
                    }
                }
            }
            models.sort(String.CASE_INSENSITIVE_ORDER);
            return models;
        } catch (AiException e) {
            throw e;
        } catch (Exception e) {
            throw new AiException(AiCapability.CHAT, AiTestErrorType.INCOMPATIBLE_RESPONSE,
                    "解析模型列表 JSON 响应失败。", LogSanitizer.sanitize(e.getMessage(), apiKey), e);
        }
    }

    private URI buildEndpointUri(String baseUrl, String suffix, AiCapability capability) {
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new AiException(capability, AiTestErrorType.INVALID_URL,
                    "未配置 " + capability.getDisplayName() + " Base URL。", "Empty baseUrl");
        }
        String trimmed = baseUrl.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        String full = trimmed.endsWith(suffix) ? trimmed : trimmed + suffix;
        try {
            URI uri = URI.create(full);
            if (uri.getScheme() == null || (!"http".equalsIgnoreCase(uri.getScheme()) && !"https".equalsIgnoreCase(uri.getScheme()))
                    || uri.getHost() == null || uri.getHost().isBlank()) {
                throw new IllegalArgumentException("Missing http/https scheme or host");
            }
            return uri;
        } catch (Exception e) {
            throw new AiException(capability, AiTestErrorType.INVALID_URL,
                    capability.getDisplayName() + "接口地址格式错误：" + baseUrl, e.getMessage(), e);
        }
    }

    private HttpResponse<String> sendJsonPost(URI uri, AiProviderProfile profile, String apiKey,
                                              ObjectNode payload, AiCapability capability) {
        int timeoutSec = Math.max(5, profile.getTimeoutSeconds());
        try {
            String body = objectMapper.writeValueAsString(payload);
            HttpRequest.Builder reqBuilder = HttpRequest.newBuilder(uri)
                    .timeout(Duration.ofSeconds(timeoutSec))
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body));

            if (apiKey != null && !apiKey.isBlank()) {
                reqBuilder.header("Authorization", "Bearer " + apiKey.trim());
                if (profile.getProviderType() == AiProviderType.ANTHROPIC) {
                    reqBuilder.header("x-api-key", apiKey.trim());
                    reqBuilder.header("anthropic-version", "2023-06-01");
                }
            }
            if (profile.getExtraHeaders() != null) {
                for (Map.Entry<String, String> entry : profile.getExtraHeaders().entrySet()) {
                    if (entry.getKey() != null && !entry.getKey().isBlank() && entry.getValue() != null) {
                        reqBuilder.header(entry.getKey().trim(), entry.getValue().trim());
                    }
                }
            }
            return httpClient.send(reqBuilder.build(), HttpResponse.BodyHandlers.ofString());
        } catch (HttpTimeoutException e) {
            throw new AiException(capability, AiTestErrorType.TIMEOUT,
                    profile.getName() + " " + capability.getDisplayName() + "请求超时（" + timeoutSec + " 秒）。",
                    LogSanitizer.sanitize(e.getMessage(), apiKey), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AiException(capability, AiTestErrorType.TIMEOUT,
                    capability.getDisplayName() + "请求已取消。", "Interrupted", e);
        } catch (IOException e) {
            throw new AiException(capability, AiTestErrorType.NETWORK_ERROR,
                    "无法连接 " + profile.getName() + "（" + uri.getHost() + "），请检查网络或接口地址。",
                    LogSanitizer.sanitize(e.getMessage(), apiKey), e);
        }
    }

    private void validateHttpStatus(HttpResponse<String> response, AiProviderProfile profile,
                                    String apiKey, AiCapability capability) {
        int status = response.statusCode();
        if (status >= 200 && status < 300) {
            return;
        }
        String rawBody = truncateBody(response.body(), apiKey);
        String lower = rawBody.toLowerCase(Locale.ROOT);
        String capLabel = capability.getDisplayName() + "服务 [" + profile.getName() + "]";

        if (status == 401 || status == 403) {
            throw new AiException(capability, AiTestErrorType.AUTH_FAILED,
                    capLabel + " 认证失败（HTTP " + status + "），请检查当前会话输入的 API Key 是否正确。", rawBody);
        }
        if (status == 429) {
            throw new AiException(capability, AiTestErrorType.RATE_LIMITED,
                    capLabel + " 触发限流或额度不足（HTTP 429），请稍后重试。", rawBody);
        }
        if (status == 404 || lower.contains("model_not_found") || lower.contains("model not found")
                || lower.contains("does not exist")) {
            if (lower.contains("embedding") && (lower.contains("not support") || lower.contains("not implemented"))) {
                throw new AiException(capability, AiTestErrorType.CAPABILITY_NOT_SUPPORTED,
                        capLabel + " 不支持向量接口（HTTP " + status + "）。", rawBody);
            }
            if (status == 404 && !lower.contains("model")) {
                throw new AiException(capability, AiTestErrorType.INVALID_URL,
                        capLabel + " 接口地址不存在（HTTP 404），请检查 Base URL。", rawBody);
            }
            throw new AiException(capability, AiTestErrorType.MODEL_NOT_FOUND,
                    capLabel + " 指定的模型不存在或无权访问（HTTP " + status + "）。", rawBody);
        }
        if (status == 400 && (lower.contains("model") || lower.contains("invalid_model"))) {
            throw new AiException(capability, AiTestErrorType.MODEL_NOT_FOUND,
                    capLabel + " 模型参数无效（HTTP 400），请检查模型名称。", rawBody);
        }
        if (status == 501) {
            throw new AiException(capability, AiTestErrorType.CAPABILITY_NOT_SUPPORTED,
                    capLabel + " 不支持该能力（HTTP 501）。", rawBody);
        }
        throw new AiException(capability, AiTestErrorType.UNKNOWN,
                capLabel + " 调用失败（HTTP " + status + "）。", rawBody);
    }

    private String truncateBody(String body, String apiKey) {
        if (body == null) return "";
        String sanitized = LogSanitizer.sanitize(body, apiKey);
        return sanitized.length() <= 500 ? sanitized : sanitized.substring(0, 500) + "...";
    }
}
