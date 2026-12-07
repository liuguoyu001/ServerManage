package com.opsassistant.domain.ai;

public enum AiProviderType {
    DEEPSEEK("DeepSeek (deepseek)"),
    QWEN("通义千问 DashScope (qwen)"),
    QWEN_CODING_CN("通义千问 Token Plan CN (qwen-token-plan-cn)"),
    OPENAI("OpenAI (openai)"),
    ANTHROPIC("Anthropic Claude (anthropic)"),
    GOOGLE_GEMINI("Google Gemini (google)"),
    OPENROUTER("OpenRouter (openrouter)"),
    MOONSHOT_CN("月之暗面 Kimi (moonshotai-cn)"),
    KIMI_CODING("Kimi Coding (kimi-coding)"),
    ZAI_CN("智谱 BigModel / Z.AI 国内 (zai-coding-cn)"),
    ZAI("智谱 Z.AI 国际 (zai)"),
    MINIMAX_CN("MiniMax 国内 (minimax-cn)"),
    MINIMAX("MiniMax 国际 (minimax)"),
    XIAOMI("小米 MiMo (xiaomi)"),
    SILICONFLOW("硅基流动 SiliconFlow"),
    VOLCENGINE("火山方舟 / 豆包 (Volcengine Ark)"),
    XAI("xAI Grok (xai)"),
    GROQ("Groq (groq)"),
    MISTRAL("Mistral AI (mistral)"),
    TOGETHER("Together AI (together)"),
    FIREWORKS("Fireworks AI (fireworks)"),
    CEREBRAS("Cerebras (cerebras)"),
    NVIDIA("NVIDIA NIM (nvidia)"),
    HUGGINGFACE("Hugging Face (huggingface)"),
    VERCEL_AI_GATEWAY("Vercel AI Gateway (vercel-ai-gateway)"),
    GITHUB_MODELS("GitHub Models (github-copilot)"),
    AZURE_OPENAI("Azure OpenAI (azure)"),
    CLOUDFLARE_AI("Cloudflare Workers AI / Gateway"),
    OLLAMA("Ollama 本地模型"),
    CUSTOM_OPENAI("自定义 OpenAI 兼容服务（第三方中转 / OneAPI）");

    private final String displayName;

    AiProviderType(String displayName) {
        this.displayName = displayName;
    }

    public String getDisplayName() {
        return displayName;
    }

    public boolean requiresCustomEndpoint() {
        return this == CUSTOM_OPENAI || this == AZURE_OPENAI || this == CLOUDFLARE_AI || this == OLLAMA;
    }
}
