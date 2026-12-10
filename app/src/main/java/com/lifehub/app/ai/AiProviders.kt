package com.lifehub.app.ai

/** 预置模型：名称用于界面展示，[supportsTools] 表示是否支持函数调用。 */
data class AiModelPreset(
    val id: String,
    val label: String,
    val supportsTools: Boolean = true,
)

/** 预置的模型服务商；[keyHint] 说明 API Key 的申请位置。 */
data class AiProviderPreset(
    val id: String,
    val displayName: String,
    val baseUrl: String,
    val models: List<AiModelPreset>,
    val wireFormat: AiWireFormat = AiWireFormat.OPENAI_CHAT,
    val keyHint: String? = null,
)

/**
 * 内置服务商预设。
 *
 * 预设只提供地址、协议与常用模型，模型 ID 以各平台控制台为准；
 * 用户可在设置页刷新服务商的模型列表，也可以完全自定义 Endpoint 与模型名。
 */
object AiProviders {

    const val SILICON_FLOW_ID = "siliconflow"
    const val DEEPSEEK_ID = "deepseek"
    const val CUSTOM_ID = "custom"

    val siliconFlow = AiProviderPreset(
        id = SILICON_FLOW_ID,
        displayName = "硅基流动",
        baseUrl = "https://api.siliconflow.cn/v1",
        models = listOf(
            AiModelPreset("Qwen/Qwen2.5-72B-Instruct", "Qwen2.5 72B"),
            AiModelPreset("Qwen/Qwen2.5-32B-Instruct", "Qwen2.5 32B"),
            AiModelPreset("Qwen/Qwen3-8B", "Qwen3 8B"),
            AiModelPreset("deepseek-ai/DeepSeek-V3", "DeepSeek V3"),
            AiModelPreset("deepseek-ai/DeepSeek-R1", "DeepSeek R1", supportsTools = false),
        ),
        keyHint = "在 cloud.siliconflow.cn 创建 API Key，模型 ID 以硅基流动控制台为准。",
    )

    val deepSeek = AiProviderPreset(
        id = DEEPSEEK_ID,
        displayName = "DeepSeek",
        baseUrl = "https://api.deepseek.com/v1",
        models = listOf(
            AiModelPreset("deepseek-chat", "DeepSeek Chat"),
            AiModelPreset("deepseek-reasoner", "DeepSeek Reasoner", supportsTools = false),
        ),
        keyHint = "在 platform.deepseek.com 创建 API Key；deepseek-chat 支持工具调用。",
    )

    val openAi = AiProviderPreset(
        id = "openai",
        displayName = "OpenAI",
        baseUrl = "https://api.openai.com/v1",
        models = listOf(
            AiModelPreset("gpt-4o-mini", "GPT-4o mini"),
            AiModelPreset("gpt-4o", "GPT-4o"),
        ),
        keyHint = "在 platform.openai.com 创建 API Key。",
    )

    val moonshot = AiProviderPreset(
        id = "moonshot",
        displayName = "Moonshot",
        baseUrl = "https://api.moonshot.cn/v1",
        models = listOf(
            AiModelPreset("kimi-latest", "Kimi 最新"),
            AiModelPreset("moonshot-v1-32k", "Moonshot v1 32K"),
        ),
        keyHint = "在 platform.moonshot.cn 创建 API Key。",
    )

    val zhipu = AiProviderPreset(
        id = "zhipu",
        displayName = "智谱 GLM",
        baseUrl = "https://open.bigmodel.cn/api/paas/v4",
        models = listOf(
            AiModelPreset("glm-4-flash", "GLM-4 Flash"),
            AiModelPreset("glm-4-plus", "GLM-4 Plus"),
        ),
        keyHint = "在 open.bigmodel.cn 创建 API Key。",
    )

    val qwen = AiProviderPreset(
        id = "qwen",
        displayName = "通义千问",
        baseUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1",
        models = listOf(
            AiModelPreset("qwen-plus", "Qwen Plus"),
            AiModelPreset("qwen-turbo", "Qwen Turbo"),
        ),
        keyHint = "在 dashscope.console.aliyun.com 创建 API Key，使用 OpenAI 兼容地址。",
    )

    val openRouter = AiProviderPreset(
        id = "openrouter",
        displayName = "OpenRouter",
        baseUrl = "https://openrouter.ai/api/v1",
        models = listOf(
            AiModelPreset("openai/gpt-4o-mini", "GPT-4o mini"),
        ),
        keyHint = "在 openrouter.ai 创建 API Key；刷新模型列表可查看全部可用模型。",
    )

    val groq = AiProviderPreset(
        id = "groq",
        displayName = "Groq",
        baseUrl = "https://api.groq.com/openai/v1",
        models = listOf(
            AiModelPreset("llama-3.3-70b-versatile", "Llama 3.3 70B"),
        ),
        keyHint = "在 console.groq.com 创建 API Key。",
    )

    val anthropic = AiProviderPreset(
        id = "anthropic",
        displayName = "Anthropic",
        baseUrl = "https://api.anthropic.com/v1",
        models = listOf(
            AiModelPreset("claude-3-5-haiku-latest", "Claude 3.5 Haiku"),
            AiModelPreset("claude-3-5-sonnet-latest", "Claude 3.5 Sonnet"),
        ),
        wireFormat = AiWireFormat.ANTHROPIC_MESSAGES,
        keyHint = "在 console.anthropic.com 创建 API Key，使用 Anthropic Messages 协议。",
    )

    val gemini = AiProviderPreset(
        id = "gemini",
        displayName = "Google Gemini",
        baseUrl = "https://generativelanguage.googleapis.com/v1beta",
        models = listOf(
            AiModelPreset("gemini-2.0-flash", "Gemini 2.0 Flash"),
            AiModelPreset("gemini-2.5-flash", "Gemini 2.5 Flash"),
        ),
        wireFormat = AiWireFormat.GEMINI,
        keyHint = "在 aistudio.google.com 创建 API Key，使用 Gemini generateContent 协议。",
    )

    val ollama = AiProviderPreset(
        id = "ollama",
        displayName = "Ollama 本地",
        baseUrl = "http://127.0.0.1:11434/v1",
        models = listOf(
            AiModelPreset("qwen2.5:7b", "Qwen2.5 7B"),
        ),
        keyHint = "本地服务通常不需要 API Key；明文地址只在 debug 构建可用。",
    )

    val all: List<AiProviderPreset> = listOf(
        siliconFlow,
        deepSeek,
        openAi,
        moonshot,
        zhipu,
        qwen,
        openRouter,
        groq,
        anthropic,
        gemini,
        ollama,
    )

    fun byId(id: String): AiProviderPreset? = all.firstOrNull { it.id == id }

    /** 按 Endpoint 反查预置服务商；自定义地址返回 null。 */
    fun match(baseUrl: String): AiProviderPreset? {
        val normalized = baseUrl.trim().trimEnd('/')
        if (normalized.isEmpty()) return null
        return all.firstOrNull { it.baseUrl.equals(normalized, ignoreCase = true) }
    }
}
