package com.opsassistant.infrastructure.ai;

import com.opsassistant.domain.ai.AiProviderProfile;
import com.opsassistant.domain.ai.AiProviderType;

import java.util.List;

public final class AiProviderPresets {
    private AiProviderPresets() {}

    public static AiProviderProfile deepSeekPreset() {
        return build("DeepSeek", AiProviderType.DEEPSEEK,
                "https://api.deepseek.com/v1", "deepseek-chat",
                "", "", true, false);
    }

    public static AiProviderProfile qwenPreset() {
        return build("通义千问 (DashScope)", AiProviderType.QWEN,
                "https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus",
                "https://dashscope.aliyuncs.com/compatible-mode/v1", "text-embedding-v3",
                true, true);
    }

    public static AiProviderProfile customPreset() {
        return build("自定义 OpenAI 兼容服务", AiProviderType.CUSTOM_OPENAI,
                "https://api.openai.com/v1", "",
                "", "", true, false);
    }

    public static AiProviderProfile forType(AiProviderType type) {
        if (type == null) return customPreset();
        return switch (type) {
            case DEEPSEEK -> deepSeekPreset();
            case QWEN -> qwenPreset();
            case QWEN_CODING_CN -> build("通义千问 Token Plan CN", type,
                    "https://coding.dashscope.aliyuncs.com/v1", "qwen3-coder-plus",
                    "", "", true, false);
            case OPENAI -> build("OpenAI", type,
                    "https://api.openai.com/v1", "gpt-4o-mini",
                    "https://api.openai.com/v1", "text-embedding-3-small", true, true);
            case ANTHROPIC -> build("Anthropic Claude", type,
                    "https://api.anthropic.com/v1", "claude-sonnet-4-5",
                    "", "", true, false);
            case GOOGLE_GEMINI -> build("Google Gemini", type,
                    "https://generativelanguage.googleapis.com/v1beta/openai", "gemini-2.5-flash",
                    "https://generativelanguage.googleapis.com/v1beta/openai", "text-embedding-004", true, true);
            case OPENROUTER -> build("OpenRouter", type,
                    "https://openrouter.ai/api/v1", "openai/gpt-4o-mini",
                    "", "", true, false);
            case MOONSHOT_CN -> build("月之暗面 Kimi", type,
                    "https://api.moonshot.cn/v1", "kimi-k2-0711-preview",
                    "", "", true, false);
            case KIMI_CODING -> build("Kimi Coding", type,
                    "https://api.kimi.com/coding/v1", "kimi-for-coding",
                    "", "", true, false);
            case ZAI_CN -> build("智谱 BigModel / Z.AI 国内", type,
                    "https://open.bigmodel.cn/api/paas/v4", "glm-4.5",
                    "https://open.bigmodel.cn/api/paas/v4", "embedding-3", true, true);
            case ZAI -> build("智谱 Z.AI 国际", type,
                    "https://api.z.ai/api/paas/v4", "glm-4.5",
                    "", "", true, false);
            case MINIMAX_CN -> build("MiniMax 国内", type,
                    "https://api.minimaxi.com/v1", "MiniMax-M1",
                    "", "", true, false);
            case MINIMAX -> build("MiniMax 国际", type,
                    "https://api.minimax.io/v1", "MiniMax-M1",
                    "", "", true, false);
            case XIAOMI -> build("小米 MiMo", type,
                    "https://api.xiaomimimo.com/v1", "mimo-v2-flash",
                    "", "", true, false);
            case SILICONFLOW -> build("硅基流动 SiliconFlow", type,
                    "https://api.siliconflow.cn/v1", "Qwen/Qwen2.5-72B-Instruct",
                    "https://api.siliconflow.cn/v1", "BAAI/bge-m3", true, true);
            case VOLCENGINE -> build("火山方舟 / 豆包", type,
                    "https://ark.cn-beijing.volces.com/api/v3", "doubao-1-5-pro-32k",
                    "", "", true, false);
            case XAI -> build("xAI Grok", type,
                    "https://api.x.ai/v1", "grok-3-mini",
                    "", "", true, false);
            case GROQ -> build("Groq", type,
                    "https://api.groq.com/openai/v1", "llama-3.3-70b-versatile",
                    "", "", true, false);
            case MISTRAL -> build("Mistral AI", type,
                    "https://api.mistral.ai/v1", "mistral-large-latest",
                    "https://api.mistral.ai/v1", "mistral-embed", true, true);
            case TOGETHER -> build("Together AI", type,
                    "https://api.together.xyz/v1", "meta-llama/Llama-3.3-70B-Instruct-Turbo",
                    "https://api.together.xyz/v1", "BAAI/bge-large-en-v1.5", true, true);
            case FIREWORKS -> build("Fireworks AI", type,
                    "https://api.fireworks.ai/inference/v1", "accounts/fireworks/models/deepseek-v3",
                    "", "", true, false);
            case CEREBRAS -> build("Cerebras", type,
                    "https://api.cerebras.ai/v1", "llama-3.3-70b",
                    "", "", true, false);
            case NVIDIA -> build("NVIDIA NIM", type,
                    "https://integrate.api.nvidia.com/v1", "meta/llama-3.3-70b-instruct",
                    "", "", true, false);
            case HUGGINGFACE -> build("Hugging Face", type,
                    "https://router.huggingface.co/v1", "Qwen/Qwen2.5-72B-Instruct",
                    "", "", true, false);
            case VERCEL_AI_GATEWAY -> build("Vercel AI Gateway", type,
                    "https://ai-gateway.vercel.sh/v1", "openai/gpt-4o-mini",
                    "", "", true, false);
            case GITHUB_MODELS -> build("GitHub Models", type,
                    "https://models.inference.ai.azure.com", "gpt-4o-mini",
                    "", "", true, false);
            case AZURE_OPENAI -> build("Azure OpenAI", type,
                    "https://<your-resource>.openai.azure.com/openai/v1", "gpt-4o",
                    "", "", true, false);
            case CLOUDFLARE_AI -> build("Cloudflare Workers AI", type,
                    "https://api.cloudflare.com/client/v4/accounts/<account-id>/ai/v1", "@cf/meta/llama-3.3-70b-instruct-fp8-fast",
                    "", "", true, false);
            case OLLAMA -> build("Ollama 本地模型", type,
                    "http://localhost:11434/v1", "qwen2.5:7b",
                    "http://localhost:11434/v1", "nomic-embed-text", true, true);
            case CUSTOM_OPENAI -> customPreset();
        };
    }

    public static List<String> recommendedChatModels(AiProviderType type) {
        if (type == null) return List.of();
        return switch (type) {
            case DEEPSEEK -> List.of("deepseek-chat", "deepseek-reasoner");
            case QWEN -> List.of("qwen-plus", "qwen-max", "qwen-turbo", "qwen-long");
            case QWEN_CODING_CN -> List.of("qwen3-coder-plus", "qwen-plus");
            case OPENAI -> List.of("gpt-4o-mini", "gpt-4o", "o3-mini");
            case ANTHROPIC -> List.of("claude-sonnet-4-5", "claude-3-7-sonnet-latest", "claude-3-5-haiku-latest");
            case GOOGLE_GEMINI -> List.of("gemini-2.5-flash", "gemini-2.5-pro", "gemini-2.0-flash");
            case OPENROUTER -> List.of("openai/gpt-4o-mini", "anthropic/claude-sonnet-4", "deepseek/deepseek-chat");
            case MOONSHOT_CN -> List.of("kimi-k2-0711-preview", "moonshot-v1-8k", "moonshot-v1-32k");
            case KIMI_CODING -> List.of("kimi-for-coding");
            case ZAI_CN, ZAI -> List.of("glm-4.5", "glm-4-plus", "glm-4-flash");
            case MINIMAX_CN, MINIMAX -> List.of("MiniMax-M1", "MiniMax-Text-01");
            case XIAOMI -> List.of("mimo-v2-flash");
            case SILICONFLOW -> List.of("Qwen/Qwen2.5-72B-Instruct", "deepseek-ai/DeepSeek-V3");
            case VOLCENGINE -> List.of("doubao-1-5-pro-32k", "deepseek-v3-250324");
            case XAI -> List.of("grok-3-mini", "grok-3");
            case GROQ -> List.of("llama-3.3-70b-versatile", "qwen-qwq-32b");
            case MISTRAL -> List.of("mistral-large-latest", "mistral-small-latest");
            case TOGETHER -> List.of("meta-llama/Llama-3.3-70B-Instruct-Turbo", "deepseek-ai/DeepSeek-V3");
            case FIREWORKS -> List.of("accounts/fireworks/models/deepseek-v3");
            case CEREBRAS -> List.of("llama-3.3-70b", "qwen-3-32b");
            case NVIDIA -> List.of("meta/llama-3.3-70b-instruct", "deepseek-ai/deepseek-r1");
            case HUGGINGFACE -> List.of("Qwen/Qwen2.5-72B-Instruct");
            case VERCEL_AI_GATEWAY -> List.of("openai/gpt-4o-mini", "anthropic/claude-sonnet-4");
            case GITHUB_MODELS -> List.of("gpt-4o-mini", "gpt-4o");
            case AZURE_OPENAI -> List.of("gpt-4o", "gpt-4o-mini");
            case CLOUDFLARE_AI -> List.of("@cf/meta/llama-3.3-70b-instruct-fp8-fast");
            case OLLAMA -> List.of("qwen2.5:7b", "deepseek-r1:8b");
            case CUSTOM_OPENAI -> List.of();
        };
    }

    public static List<String> recommendedEmbeddingModels(AiProviderType type) {
        if (type == null) return List.of();
        return switch (type) {
            case QWEN -> List.of("text-embedding-v3", "text-embedding-v2");
            case OPENAI -> List.of("text-embedding-3-small", "text-embedding-3-large");
            case GOOGLE_GEMINI -> List.of("text-embedding-004");
            case ZAI_CN -> List.of("embedding-3", "embedding-2");
            case SILICONFLOW -> List.of("BAAI/bge-m3", "BAAI/bge-large-zh-v1.5");
            case MISTRAL -> List.of("mistral-embed");
            case TOGETHER -> List.of("BAAI/bge-large-en-v1.5");
            case OLLAMA -> List.of("nomic-embed-text", "bge-m3");
            default -> List.of();
        };
    }

    private static AiProviderProfile build(String name, AiProviderType type,
                                           String chatUrl, String chatModel,
                                           String embUrl, String embModel,
                                           boolean chatEnabled, boolean embEnabled) {
        AiProviderProfile p = new AiProviderProfile();
        p.setName(name);
        p.setProviderType(type);
        p.setChatBaseUrl(chatUrl);
        p.setChatModel(chatModel);
        p.setEmbeddingBaseUrl(embUrl);
        p.setEmbeddingModel(embModel);
        p.setChatEnabled(chatEnabled);
        p.setEmbeddingEnabled(embEnabled);
        p.setTimeoutSeconds(60);
        return p;
    }
}
