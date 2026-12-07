package com.opsassistant;

import com.opsassistant.app.AppContext;
import com.opsassistant.domain.ai.AiProviderProfile;
import com.opsassistant.domain.ai.AiProviderType;
import com.opsassistant.domain.ai.AiTestErrorType;
import com.opsassistant.domain.ai.AiTestResult;
import com.opsassistant.domain.ai.RagAnswer;
import com.opsassistant.domain.ai.RagQueryRequest;
import com.opsassistant.domain.ai.RagSearchMode;
import com.opsassistant.domain.knowledge.KnowledgeEntry;
import com.opsassistant.domain.knowledge.KnowledgeStatus;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

class AiAndRagIntegrationTest {

    @TempDir
    Path tempDir;

    private HttpServer mockServer;
    private AppContext ctx;
    private final AtomicBoolean failEmbeddings = new AtomicBoolean(false);
    private String baseUrl;

    @BeforeEach
    void setUp() throws Exception {
        mockServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        baseUrl = "http://127.0.0.1:" + mockServer.getAddress().getPort() + "/v1";

        mockServer.createContext("/v1/chat/completions", exchange -> {
            String auth = exchange.getRequestHeaders().getFirst("Authorization");
            if (!"Bearer valid-chat-key".equals(auth)) {
                sendJson(exchange, 401, "{\"error\":{\"message\":\"Invalid API key\"}}");
                return;
            }
            String reqBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            if (reqBody.contains("missing-model")) {
                sendJson(exchange, 404, "{\"error\":{\"message\":\"model_not_found\"}}");
                return;
            }
            String reply = "## 1. 简短结论\\n基于手册 [REF-1]，请按步骤升级订单服务至 2.4.0。";
            sendJson(exchange, 200,
                    "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"" + reply + "\"}}]}");
        });

        mockServer.createContext("/v1/embeddings", exchange -> {
            if (failEmbeddings.get()) {
                sendJson(exchange, 503, "{\"error\":{\"message\":\"Embedding service unavailable\"}}");
                return;
            }
            String auth = exchange.getRequestHeaders().getFirst("Authorization");
            if (!"Bearer valid-emb-key".equals(auth)) {
                sendJson(exchange, 401, "{\"error\":{\"message\":\"Invalid Embedding API key\"}}");
                return;
            }
            String reqBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            // Count inputs simply by checking if multiple chunks or single query
            int count = countInputs(reqBody);
            StringBuilder data = new StringBuilder("[");
            for (int i = 0; i < count; i++) {
                if (i > 0) data.append(',');
                data.append("{\"index\":").append(i).append(",\"embedding\":[0.8, 0.2, 0.4, 0.1]}");
            }
            data.append("]");
            sendJson(exchange, 200, "{\"data\":" + data + "}");
        });

        mockServer.createContext("/v1/models", exchange -> {
            String auth = exchange.getRequestHeaders().getFirst("Authorization");
            String anthropicKey = exchange.getRequestHeaders().getFirst("x-api-key");
            String anthropicVer = exchange.getRequestHeaders().getFirst("anthropic-version");
            if ("anthropic-key".equals(anthropicKey) && anthropicVer != null) {
                sendJson(exchange, 200, "{\"data\":[{\"id\":\"claude-sonnet-4-5\"}]}");
                return;
            }
            if ("Bearer gemini-key".equals(auth)) {
                sendJson(exchange, 200, "{\"data\":[{\"id\":\"models/gemini-2.5-flash\"},{\"id\":\"models/text-embedding-004\"}]}");
                return;
            }
            if (!"Bearer valid-chat-key".equals(auth) && !"Bearer valid-emb-key".equals(auth)) {
                sendJson(exchange, 401, "{\"error\":{\"message\":\"Invalid API key\"}}");
                return;
            }
            sendJson(exchange, 200, """
                    {
                      "object": "list",
                      "data": [
                        {"id": "qwen-plus"},
                        {"id": "qwen-max"},
                        {"id": "text-embedding-v3"},
                        {"id": "deepseek-chat"}
                      ]
                    }
                    """);
        });

        mockServer.start();
        ctx = new AppContext(tempDir);
    }

    @AfterEach
    void tearDown() {
        if (ctx != null) ctx.shutdown();
        if (mockServer != null) mockServer.stop(0);
    }

    @Test
    void multiProviderSplitChatAndEmbeddingWithRagAndDegradation() {
        // Provider A: DeepSeek-style (Chat only, NO embedding)
        AiProviderProfile chatProvider = ctx.getAiProviderService().createPreset(AiProviderType.DEEPSEEK);
        chatProvider.setName("DeepSeek-Mock");
        chatProvider.setChatBaseUrl(baseUrl);
        chatProvider.setChatModel("deepseek-chat");
        chatProvider.setChatEnabled(true);
        chatProvider.setEmbeddingEnabled(false);
        ctx.getAiProviderService().saveProvider(chatProvider, "valid-chat-key");

        // Provider B: Qwen-style (Embedding enabled with separate API key)
        AiProviderProfile embProvider = ctx.getAiProviderService().createPreset(AiProviderType.QWEN);
        embProvider.setName("Qwen-Mock");
        embProvider.setChatBaseUrl(baseUrl);
        embProvider.setChatModel("qwen-plus");
        embProvider.setEmbeddingBaseUrl(baseUrl);
        embProvider.setEmbeddingModel("text-embedding-v3");
        embProvider.setChatEnabled(true);
        embProvider.setEmbeddingEnabled(true);
        ctx.getAiProviderService().saveProvider(embProvider, "valid-emb-key");

        // Test capabilities & error classification
        AiTestResult chatOk = ctx.getAiProviderService().testChat(chatProvider, null);
        assertTrue(chatOk.success());

        AiTestResult chatBadKey = ctx.getAiProviderService().testChat(chatProvider, "wrong-key");
        assertFalse(chatBadKey.success());
        assertEquals(AiTestErrorType.AUTH_FAILED, chatBadKey.errorType());

        AiTestResult deepSeekEmbUnsupported = ctx.getAiProviderService().testEmbedding(chatProvider, null);
        assertFalse(deepSeekEmbUnsupported.success());
        assertEquals(AiTestErrorType.CAPABILITY_NOT_SUPPORTED, deepSeekEmbUnsupported.errorType());

        AiTestResult embOk = ctx.getAiProviderService().testEmbedding(embProvider, null);
        assertTrue(embOk.success());
        assertEquals(4, embOk.embeddingDimension());

        // Fetch models dynamically via GET /v1/models and verify chat vs embedding classification
        var fetched = ctx.getAiProviderService().fetchModels(embProvider, null);
        assertTrue(fetched.success());
        assertTrue(fetched.chatModels().contains("qwen-plus"));
        assertTrue(fetched.chatModels().contains("deepseek-chat"));
        assertEquals(List.of("text-embedding-v3"), fetched.embeddingModels());

        var fetchBadKey = ctx.getAiProviderService().fetchModels(embProvider, "bad-key");
        assertFalse(fetchBadKey.success());
        assertEquals(AiTestErrorType.AUTH_FAILED, fetchBadKey.errorType());

        // Verify third-party Anthropic & Google Gemini presets fetch models properly
        AiProviderProfile anthropic = ctx.getAiProviderService().createPreset(AiProviderType.ANTHROPIC);
        anthropic.setChatBaseUrl(baseUrl);
        var anthropicModels = ctx.getAiProviderService().fetchModels(anthropic, "anthropic-key");
        assertTrue(anthropicModels.success());
        assertEquals(List.of("claude-sonnet-4-5"), anthropicModels.chatModels());

        AiProviderProfile gemini = ctx.getAiProviderService().createPreset(AiProviderType.GOOGLE_GEMINI);
        gemini.setChatBaseUrl(baseUrl);
        var geminiModels = ctx.getAiProviderService().fetchModels(gemini, "gemini-key");
        assertTrue(geminiModels.success());
        assertEquals(List.of("gemini-2.5-flash"), geminiModels.chatModels());
        assertEquals(List.of("text-embedding-004"), geminiModels.embeddingModels());

        // Activate split combination: DeepSeek for Chat + Qwen for Embedding
        ctx.getAiProviderService().setActiveChatProvider(chatProvider.getId());
        ctx.getAiProviderService().setActiveEmbeddingProvider(embProvider.getId());

        // 1. Empty KB must return NO_KNOWLEDGE without fabricating citations
        RagAnswer noKnowledge = ctx.getRagService().ask(
                new RagQueryRequest("如何把订单服务升级到 2.4.0", null, null, null, false));
        assertEquals(RagSearchMode.NO_KNOWLEDGE, noKnowledge.searchMode());
        assertTrue(noKnowledge.citations().isEmpty());
        assertFalse(noKnowledge.verifiedKnowledgeUsed());

        // 2. Explicit opt-in to general advice returns GENERAL_ADVICE with zero citations
        RagAnswer general = ctx.getRagService().ask(
                new RagQueryRequest("如何把订单服务升级到 2.4.0", null, null, null, true));
        assertEquals(RagSearchMode.GENERAL_ADVICE, general.searchMode());
        assertTrue(general.generalAdviceOnly());
        assertTrue(general.citations().isEmpty());

        // 3. Save verified upgrade manual -> triggers chunking + embedding -> RAG returns HYBRID with citation
        KnowledgeEntry manual = new KnowledgeEntry();
        manual.setTitle("订单服务 2.4.0 升级记录");
        manual.setAppName("order-service");
        manual.setServerTags(List.of("prod-01"));
        manual.setApplicableVersion("2.4.0");
        manual.setStatus(KnowledgeStatus.VERIFIED);
        manual.setContentMarkdown("""
                ## 前置检查
                确认 /opt/order-service/releases 磁盘空间大于 2GB。
                ## 升级步骤
                上传 app-2.4.0.jar 后执行 systemctl restart order-service。
                """);
        var saveRes = ctx.getKnowledgeService().saveEntry(manual);
        assertTrue(saveRes.embedded());
        assertEquals(2, saveRes.chunkCount());

        RagAnswer grounded = ctx.getRagService().ask(
                new RagQueryRequest("如何把订单服务升级到 2.4.0", "order-service", null, null, false));
        assertEquals(RagSearchMode.HYBRID, grounded.searchMode());
        assertTrue(grounded.verifiedKnowledgeUsed());
        assertFalse(grounded.citations().isEmpty());
        assertEquals(manual.getId(), grounded.citations().get(0).entryId());

        // 4. Embedding service outage degrades cleanly to KEYWORD_ONLY with explicit notice
        failEmbeddings.set(true);
        RagAnswer degraded = ctx.getRagService().ask(
                new RagQueryRequest("如何把订单服务升级到 2.4.0", "order-service", null, null, false));
        assertEquals(RagSearchMode.KEYWORD_ONLY, degraded.searchMode());
        assertTrue(degraded.noticeBanner().contains("关键词检索"));
        assertFalse(degraded.citations().isEmpty());
        failEmbeddings.set(false);

        // 5. Switching embedding model requires rebuild and never mixes vectors
        AiProviderProfile embProvider2 = ctx.getAiProviderService().createPreset(AiProviderType.CUSTOM_OPENAI);
        embProvider2.setName("Custom-Embed-2");
        embProvider2.setChatBaseUrl(baseUrl);
        embProvider2.setChatModel("deepseek-chat");
        embProvider2.setEmbeddingBaseUrl(baseUrl);
        embProvider2.setEmbeddingModel("custom-embed-v2");
        embProvider2.setEmbeddingEnabled(true);
        ctx.getAiProviderService().saveProvider(embProvider2, "valid-emb-key");
        ctx.getAiProviderService().setActiveEmbeddingProvider(embProvider2.getId());

        assertTrue(ctx.getKnowledgeService().isIndexRebuildRequired());
        RagAnswer beforeRebuild = ctx.getRagService().ask(
                new RagQueryRequest("如何把订单服务升级到 2.4.0", "order-service", null, null, false));
        assertEquals(RagSearchMode.KEYWORD_ONLY, beforeRebuild.searchMode());

        var rebuildRes = ctx.getKnowledgeService().rebuildAllIndexes();
        assertTrue(rebuildRes.success());
        assertFalse(ctx.getKnowledgeService().isIndexRebuildRequired());

        RagAnswer afterRebuild = ctx.getRagService().ask(
                new RagQueryRequest("如何把订单服务升级到 2.4.0", "order-service", null, null, false));
        assertEquals(RagSearchMode.HYBRID, afterRebuild.searchMode());

        // 6. External Gemini Chrome prompt package works even with ZERO active AI providers/keys
        ctx.getAiProviderService().setActiveChatProvider(null);
        ctx.getAiProviderService().setActiveEmbeddingProvider(null);
        var pkg = ctx.getRagService().buildExternalPromptPackage(
                new RagQueryRequest("如何把订单服务升级到 2.4.0", "order-service", null, null, false));
        assertFalse(pkg.citations().isEmpty());
        assertTrue(pkg.promptText().contains("app-2.4.0.jar"));
        assertTrue(pkg.promptText().contains("REF-1"));

        var launcher = ctx.getChromeAppLauncher();
        List<String> cmd = launcher.buildAppWindowCommand(Path.of("C:\\chrome.exe"),
                com.opsassistant.infrastructure.browser.ChromeAppLauncher.GEMINI_WEB_URL);
        assertEquals("--app=https://gemini.google.com/app", cmd.get(1));
        assertFalse(launcher.openInStandaloneWindow("javascript:alert(1)").success());
    }

    private int countInputs(String body) {
        int start = body.indexOf('[');
        int end = body.lastIndexOf(']');
        if (start < 0 || end <= start) return 1;
        String arr = body.substring(start + 1, end);
        int count = 1;
        boolean inQuotes = false;
        for (int i = 0; i < arr.length(); i++) {
            char c = arr.charAt(i);
            if (c == '"' && (i == 0 || arr.charAt(i - 1) != '\\')) {
                inQuotes = !inQuotes;
            } else if (c == ',' && !inQuotes) {
                count++;
            }
        }
        return count;
    }

    private void sendJson(com.sun.net.httpserver.HttpExchange exchange, int status, String json) throws java.io.IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }
}
