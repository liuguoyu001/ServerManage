package com.opsassistant.infrastructure.persistence;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opsassistant.domain.ai.AiProviderProfile;
import com.opsassistant.domain.ai.AiProviderType;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public class AiProviderRepository {
    private static final TypeReference<LinkedHashMap<String, String>> MAP_TYPE = new TypeReference<>() {};
    private final DatabaseManager dbManager;
    private final ObjectMapper objectMapper;

    public AiProviderRepository(DatabaseManager dbManager, ObjectMapper objectMapper) {
        this.dbManager = dbManager;
        this.objectMapper = objectMapper;
    }

    public List<AiProviderProfile> findAll() {
        String sql = "SELECT * FROM ai_provider_profile ORDER BY created_at ASC";
        List<AiProviderProfile> list = new ArrayList<>();
        try (Connection conn = dbManager.openConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                list.add(mapRow(rs));
            }
            return list;
        } catch (SQLException e) {
            throw new IllegalStateException("查询 AI 服务商配置失败: " + e.getMessage(), e);
        }
    }

    public Optional<AiProviderProfile> findById(String id) {
        if (id == null || id.isBlank()) return Optional.empty();
        String sql = "SELECT * FROM ai_provider_profile WHERE id = ?";
        try (Connection conn = dbManager.openConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(mapRow(rs)) : Optional.empty();
            }
        } catch (SQLException e) {
            throw new IllegalStateException("查询 AI 服务商配置失败: " + e.getMessage(), e);
        }
    }

    public void save(AiProviderProfile profile) {
        Instant now = Instant.now();
        if (profile.getCreatedAt() == null) {
            profile.setCreatedAt(now);
        }
        profile.setUpdatedAt(now);

        String headersJson;
        try {
            headersJson = objectMapper.writeValueAsString(profile.getExtraHeaders());
        } catch (Exception e) {
            headersJson = "{}";
        }

        String sql = """
                INSERT INTO ai_provider_profile (
                    id, name, provider_type, chat_base_url, chat_model,
                    embedding_base_url, embedding_model, extra_headers_json,
                    timeout_seconds, chat_enabled, embedding_enabled,
                    created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT(id) DO UPDATE SET
                    name = excluded.name,
                    provider_type = excluded.provider_type,
                    chat_base_url = excluded.chat_base_url,
                    chat_model = excluded.chat_model,
                    embedding_base_url = excluded.embedding_base_url,
                    embedding_model = excluded.embedding_model,
                    extra_headers_json = excluded.extra_headers_json,
                    timeout_seconds = excluded.timeout_seconds,
                    chat_enabled = excluded.chat_enabled,
                    embedding_enabled = excluded.embedding_enabled,
                    updated_at = excluded.updated_at
                """;
        try (Connection conn = dbManager.openConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, profile.getId());
            ps.setString(2, profile.getName());
            ps.setString(3, profile.getProviderType().name());
            ps.setString(4, profile.getChatBaseUrl());
            ps.setString(5, profile.getChatModel());
            ps.setString(6, profile.getEmbeddingBaseUrl());
            ps.setString(7, profile.getEmbeddingModel());
            ps.setString(8, headersJson);
            ps.setInt(9, profile.getTimeoutSeconds());
            ps.setInt(10, profile.isChatEnabled() ? 1 : 0);
            ps.setInt(11, profile.isEmbeddingEnabled() ? 1 : 0);
            ps.setString(12, profile.getCreatedAt().toString());
            ps.setString(13, profile.getUpdatedAt().toString());
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("保存 AI 服务商配置失败: " + e.getMessage(), e);
        }
    }

    public void deleteById(String id) {
        try (Connection conn = dbManager.openConnection();
             PreparedStatement ps = conn.prepareStatement("DELETE FROM ai_provider_profile WHERE id = ?")) {
            ps.setString(1, id);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("删除 AI 服务商配置失败: " + e.getMessage(), e);
        }
    }

    private AiProviderProfile mapRow(ResultSet rs) throws SQLException {
        AiProviderProfile p = new AiProviderProfile();
        p.setId(rs.getString("id"));
        p.setName(rs.getString("name"));
        String rawType = rs.getString("provider_type");
        try {
            p.setProviderType(AiProviderType.valueOf(rawType));
        } catch (Exception ignored) {
            p.setProviderType(AiProviderType.CUSTOM_OPENAI);
        }
        p.setChatBaseUrl(rs.getString("chat_base_url"));
        p.setChatModel(rs.getString("chat_model"));
        p.setEmbeddingBaseUrl(rs.getString("embedding_base_url"));
        p.setEmbeddingModel(rs.getString("embedding_model"));
        String headersJson = rs.getString("extra_headers_json");
        if (headersJson != null && !headersJson.isBlank()) {
            try {
                Map<String, String> headers = objectMapper.readValue(headersJson, MAP_TYPE);
                p.setExtraHeaders(headers);
            } catch (Exception ignored) {
                p.setExtraHeaders(new LinkedHashMap<>());
            }
        }
        p.setTimeoutSeconds(rs.getInt("timeout_seconds"));
        p.setChatEnabled(rs.getInt("chat_enabled") == 1);
        p.setEmbeddingEnabled(rs.getInt("embedding_enabled") == 1);
        p.setCreatedAt(Instant.parse(rs.getString("created_at")));
        p.setUpdatedAt(Instant.parse(rs.getString("updated_at")));
        return p;
    }
}
