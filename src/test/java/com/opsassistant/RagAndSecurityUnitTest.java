package com.opsassistant;

import com.opsassistant.domain.knowledge.KnowledgeChunk;
import com.opsassistant.infrastructure.rag.ChineseKeywordScorer;
import com.opsassistant.infrastructure.rag.CosineSimilarity;
import com.opsassistant.infrastructure.rag.MarkdownChunker;
import com.opsassistant.infrastructure.rag.VectorCodec;
import com.opsassistant.infrastructure.security.LogSanitizer;
import com.opsassistant.infrastructure.security.SessionSecretStore;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class RagAndSecurityUnitTest {

    @Test
    void markdownChunkerPreservesHeadingsAndOffsets() {
        String md = """
                ## 前置检查
                检查磁盘空间与内存使用情况。

                ## 升级步骤
                1. 备份 /opt/order-service/app.jar
                2. 替换为 app-2.4.0.jar
                3. 重启服务

                ## 回滚方式
                恢复备份并重启。
                """;

        MarkdownChunker chunker = new MarkdownChunker(400, 50);
        List<KnowledgeChunk> chunks = chunker.chunk("entry-1", md);

        assertEquals(3, chunks.size());
        assertEquals("前置检查", chunks.get(0).getSectionTitle());
        assertEquals("升级步骤", chunks.get(1).getSectionTitle());
        assertEquals("回滚方式", chunks.get(2).getSectionTitle());
        assertTrue(chunks.get(1).getContent().contains("app-2.4.0.jar"));
        assertTrue(chunks.get(2).getCharOffset() > chunks.get(0).getCharOffset());
    }

    @Test
    void chineseKeywordScorerRanksRelevantManualHighest() {
        ChineseKeywordScorer scorer = new ChineseKeywordScorer();
        Map<String, String> docs = Map.of(
                "order", "订单服务 order-service 2.4.0 升级步骤：上传 app-2.4.0.jar 并重启 systemd 服务",
                "redis", "Redis 7.0 集群主从切换与内存监控手册",
                "nginx", "Nginx HTTPS 证书续期与 reload 操作记录"
        );

        Map<String, Double> scores = scorer.scoreAll("如何把订单服务升级到 2.4.0", docs);
        assertTrue(scores.getOrDefault("order", 0.0) > scores.getOrDefault("redis", 0.0));
        assertTrue(scores.getOrDefault("order", 0.0) > scores.getOrDefault("nginx", 0.0));
        assertTrue(scores.get("order") > 0.4);
    }

    @Test
    void vectorCodecAndCosineSimilarityWorkAccurately() {
        float[] v1 = {0.5f, -0.25f, 1.0f, 0.0f};
        byte[] encoded = VectorCodec.encode(v1);
        float[] decoded = VectorCodec.decode(encoded);
        assertArrayEquals(v1, decoded, 1e-6f);

        assertEquals(1.0, CosineSimilarity.compute(v1, decoded), 1e-6);
        assertEquals(0.0, CosineSimilarity.compute(new float[]{1f, 0f}, new float[]{0f, 1f}), 1e-6);
    }

    @Test
    void logSanitizerAndSecretStoreProtectCredentials() {
        String raw = "Authorization: Bearer sk-secret1234567890 password=mySuperSecretPassword";
        String cleaned = LogSanitizer.sanitize(raw, "mySuperSecretPassword");
        assertFalse(cleaned.contains("sk-secret1234567890"));
        assertFalse(cleaned.contains("mySuperSecretPassword"));

        SessionSecretStore store = new SessionSecretStore();
        store.putServerPassword("srv-1", "pwd-123");
        store.putAiApiKey("ai-1", "sk-abc123456789");
        assertEquals("pwd-123", store.getServerPassword("srv-1").orElseThrow());
        assertTrue(store.hasAiApiKey("ai-1"));

        store.clearAll();
        assertTrue(store.getServerPassword("srv-1").isEmpty());
        assertFalse(store.hasAiApiKey("ai-1"));
    }
}
