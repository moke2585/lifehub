package com.lifehub.aiharness

/**
 * 与具体厂商无关的 LLM 客户端抽象。
 *
 * `:app` 负责把这里的数据结构适配到 OpenAI 兼容或其它模型协议；
 * `:ai-harness` 不处理 Endpoint、API Key 或 HTTP。
 */
interface LlmClient {
    suspend fun complete(request: LlmRequest): LlmResponse

    /**
     * 流式生成：每收到一段文本增量就回调 [onTextDelta]，结束时返回完整响应。
     *
     * 默认实现回落到 [complete]，因此只实现 [complete] 的客户端（含现有测试替身）无需改动。
     * [stopped] 返回 true 时实现应尽快结束并返回已生成的内容，引擎会丢弃未完成的工具调用。
     */
    suspend fun stream(
        request: LlmRequest,
        onTextDelta: (String) -> Unit,
        stopped: () -> Boolean = { false },
    ): LlmResponse {
        val response = complete(request)
        if (response is LlmResponse.Assistant && response.text.isNotEmpty()) {
            onTextDelta(response.text)
        }
        return response
    }
}

data class LlmRequest(
    val systemPrompt: String,
    val messages: List<LlmMessage>,
    val tools: List<LlmTool>,
)

/**
 * 用户消息附带的图片：Base64 编码的原始字节（不含 `data:` 前缀）。
 *
 * 具体协议由 `:app` 侧客户端适配为 `image_url` / `inlineData` / `image` 块；
 * `:ai-harness` 只做数量、MIME 与体积校验。
 */
data class LlmImage(
    val mimeType: String,
    val base64: String,
) {
    companion object {
        const val MAX_IMAGES_PER_MESSAGE: Int = 4

        /** 单张图片 Base64 文本上限（约 1.1 MiB 原始字节）。 */
        const val MAX_BASE64_CHARS: Int = 1_500_000

        val MIME_PATTERN: Regex = Regex("^image/[a-z0-9.+-]+$")
    }
}

sealed interface LlmMessage {
    data class User(
        val text: String,
        val images: List<LlmImage> = emptyList(),
    ) : LlmMessage

    data class Assistant(
        val text: String,
        val toolCalls: List<LlmToolCall> = emptyList(),
    ) : LlmMessage

    data class Tool(
        val toolCallId: String,
        val toolName: String,
        val content: String,
    ) : LlmMessage
}

data class LlmToolCall(
    val id: String,
    val modelName: String,
    val argumentsJson: String,
)

data class LlmTool(
    val name: String,
    val description: String,
    val inputSchemaJson: String,
)

sealed interface LlmResponse {
    data class Assistant(
        val text: String,
        val toolCalls: List<LlmToolCall> = emptyList(),
    ) : LlmResponse

    data class Failure(
        val message: String,
    ) : LlmResponse
}
