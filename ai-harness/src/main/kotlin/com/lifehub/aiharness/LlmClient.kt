package com.lifehub.aiharness

/**
 * 与具体厂商无关的 LLM 客户端抽象。
 *
 * `:app` 负责把这里的数据结构适配到 OpenAI 兼容或其它模型协议；
 * `:ai-harness` 不处理 Endpoint、API Key 或 HTTP。
 */
interface LlmClient {
    suspend fun complete(request: LlmRequest): LlmResponse
}

data class LlmRequest(
    val systemPrompt: String,
    val messages: List<LlmMessage>,
    val tools: List<LlmTool>,
)

sealed interface LlmMessage {
    data class User(val text: String) : LlmMessage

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
