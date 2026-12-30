package com.lifehub.app.ai

import com.lifehub.aiharness.LlmClient
import com.lifehub.aiharness.LlmMessage
import com.lifehub.aiharness.LlmRequest
import com.lifehub.aiharness.LlmResponse
import com.lifehub.aiharness.LlmToolCall
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Anthropic Messages 协议客户端。
 *
 * 工具描述、参数与结果同样只进入 user / assistant 消息，不进入 system 指令；
 * 错误只返回脱敏文案，绝不包含 API Key 或服务端原始响应。
 */
class AnthropicMessagesLlmClient(
    private val settingsProvider: () -> AiSettings,
    private val apiKeyProvider: () -> String?,
    private val transport: LlmHttpTransport = HttpUrlLlmTransport(),
    private val streamTransport: LlmStreamTransport = HttpUrlLlmStreamTransport(),
    private val allowInsecure: Boolean = false,
    private val timeoutMs: Int = DEFAULT_TIMEOUT_MS,
    private val maxTokens: Int = DEFAULT_MAX_TOKENS,
) : LlmClient {

    override suspend fun complete(request: LlmRequest): LlmResponse = withContext(Dispatchers.IO) {
        val settings = settingsProvider()
        if (!settings.enabled) return@withContext LlmResponse.Failure(AiLlmErrors.DISABLED)
        if (!settings.isConfigured) return@withContext LlmResponse.Failure(AiLlmErrors.UNCONFIGURED)
        val apiKey = apiKeyProvider()?.takeIf { it.isNotBlank() }
        if (apiKey == null && !AiEndpointRules.isLocalHost(settings.baseUrl)) {
            return@withContext LlmResponse.Failure(AiLlmErrors.MISSING_KEY)
        }
        val url = AiEndpointRules.resolveAnthropicMessagesUrl(settings.baseUrl, allowInsecure)
            .getOrElse { return@withContext LlmResponse.Failure(AiLlmErrors.INVALID_ENDPOINT) }

        val payload = buildRequestBody(settings.model, request).toString()
        val headers = buildMap {
            if (apiKey != null) put("x-api-key", apiKey)
            put("anthropic-version", ANTHROPIC_VERSION)
            put("Content-Type", "application/json")
            put("Accept", "application/json")
        }
        val response = try {
            transport.post(
                url = url,
                headers = headers,
                body = payload.toByteArray(Charsets.UTF_8),
                timeoutMs = timeoutMs,
            )
        } catch (_: Exception) {
            return@withContext LlmResponse.Failure(AiLlmErrors.UNREACHABLE)
        }

        if (response.status !in 200..299) {
            return@withContext LlmResponse.Failure(AiLlmErrors.httpMessage(response.status))
        }
        val body = response.body?.takeIf { it.isNotBlank() }
            ?: return@withContext LlmResponse.Failure(AiLlmErrors.EMPTY_RESPONSE)
        parseResponse(body)
    }

    override suspend fun stream(
        request: LlmRequest,
        onTextDelta: (String) -> Unit,
        stopped: () -> Boolean,
    ): LlmResponse = withContext(Dispatchers.IO) {
        val settings = settingsProvider()
        if (!settings.enabled) return@withContext LlmResponse.Failure(AiLlmErrors.DISABLED)
        if (!settings.isConfigured) return@withContext LlmResponse.Failure(AiLlmErrors.UNCONFIGURED)
        val apiKey = apiKeyProvider()?.takeIf { it.isNotBlank() }
        if (apiKey == null && !AiEndpointRules.isLocalHost(settings.baseUrl)) {
            return@withContext LlmResponse.Failure(AiLlmErrors.MISSING_KEY)
        }
        val url = AiEndpointRules.resolveAnthropicMessagesUrl(settings.baseUrl, allowInsecure)
            .getOrElse { return@withContext LlmResponse.Failure(AiLlmErrors.INVALID_ENDPOINT) }

        val payload = buildRequestBody(settings.model, request, stream = true).toString()
        val text = StringBuilder()
        val raw = StringBuilder()
        val blocks = linkedMapOf<Int, StreamToolUse>()
        var sawData = false
        var finished = false
        var malformed = false
        var modelError = false

        val onLine: (String) -> Unit = onLine@{ line ->
            val trimmed = line.trim()
            if (!sawData) raw.append(line).append('\n')
            if (trimmed.isEmpty() || trimmed.startsWith(":")) return@onLine
            if (!trimmed.startsWith("data:")) return@onLine
            sawData = true
            val chunk = trimmed.removePrefix("data:").trimStart()
            if (chunk.isEmpty() || chunk == "[DONE]") return@onLine
            val root = runCatching { Json.parseToJsonElement(chunk).jsonObject }.getOrNull()
            if (root == null) {
                malformed = true
                return@onLine
            }
            when (root["type"].textOrNull()) {
                "error" -> modelError = true
                // message_delta 只有带 stop_reason 时才算收尾；普通用量增量不能当成流已结束。
                "message_stop" -> finished = true
                "message_delta" -> {
                    val stopReason = root["delta"]?.let { runCatching { it.jsonObject }.getOrNull() }
                        ?.get("stop_reason")
                        .textOrNull()
                    if (!stopReason.isNullOrBlank()) finished = true
                }
                "content_block_start" -> {
                    val index = root["index"].textOrNull()?.toIntOrNull() ?: blocks.size
                    val block = root["content_block"]?.let { runCatching { it.jsonObject }.getOrNull() }
                    if (block != null && block["type"].textOrNull() == "tool_use") {
                        val slot = blocks.getOrPut(index) { StreamToolUse() }
                        block["id"].textOrNull()?.takeIf { it.isNotBlank() }?.let { slot.id = it }
                        block["name"].textOrNull()?.takeIf { it.isNotBlank() }?.let { slot.name = it }
                    }
                }

                "content_block_delta" -> {
                    val index = root["index"].textOrNull()?.toIntOrNull() ?: 0
                    val delta = root["delta"]?.let { runCatching { it.jsonObject }.getOrNull() }
                        ?: return@onLine
                    when (delta["type"].textOrNull()) {
                        "text_delta" -> {
                            val piece = delta["text"].textOrNull().orEmpty()
                            if (piece.isNotEmpty()) {
                                text.append(piece)
                                onTextDelta(piece)
                            }
                        }

                        "input_json_delta" -> blocks.getOrPut(index) { StreamToolUse() }
                            .arguments.append(delta["partial_json"].textOrNull().orEmpty())
                    }
                }

                else -> Unit // message_start / content_block_stop / message_delta / message_stop / ping
            }
        }

        var transportFailed = false
        val response = try {
            streamTransport.stream(
                url = url,
                headers = buildMap {
                    if (apiKey != null) put("x-api-key", apiKey)
                    put("anthropic-version", ANTHROPIC_VERSION)
                    put("Content-Type", "application/json")
                    put("Accept", "text/event-stream")
                },
                body = payload.toByteArray(Charsets.UTF_8),
                timeoutMs = timeoutMs,
                stopped = stopped,
                onLine = onLine,
            )
        } catch (_: Exception) {
            transportFailed = true
            null
        }

        if (transportFailed) {
            // 已收到结束事件就按正常结束处理，否则按连接失败处理。
            val hasContent = text.isNotEmpty() || blocks.isNotEmpty()
            if (!finished || !hasContent) {
                return@withContext LlmResponse.Failure(AiLlmErrors.UNREACHABLE)
            }
        } else if (response!!.status !in 200..299) {
            return@withContext LlmResponse.Failure(AiLlmErrors.httpMessage(response.status))
        }
        if (modelError) return@withContext LlmResponse.Failure(AiLlmErrors.MODEL_ERROR)
        if (!sawData) {
            // 服务商忽略 stream：整段按非流式响应解析。
            val body = raw.toString().trim()
            if (body.isBlank()) return@withContext LlmResponse.Failure(AiLlmErrors.EMPTY_RESPONSE)
            return@withContext parseResponse(body)
        }
        if (malformed) return@withContext LlmResponse.Failure(AiLlmErrors.MALFORMED_RESPONSE)
        val calls = blocks.entries
            .sortedBy { it.key }
            .mapNotNull { (_, slot) ->
                if (slot.id.isBlank() || slot.name.isBlank()) return@mapNotNull null
                LlmToolCall(
                    id = slot.id.take(MAX_ID_LENGTH),
                    modelName = slot.name.take(MAX_NAME_LENGTH),
                    argumentsJson = normalizeArguments(slot.arguments.toString()),
                )
            }
        if (text.isBlank() && calls.isEmpty()) {
            return@withContext LlmResponse.Failure(AiLlmErrors.NO_CONTENT)
        }
        LlmResponse.Assistant(text = text.toString(), toolCalls = calls)
    }

    /** 增量参数拼完后必须是 JSON 对象；不合法时退化为空对象，由插件侧 schema 校验兜底。 */
    private fun normalizeArguments(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return "{}"
        val element = runCatching { Json.parseToJsonElement(trimmed) }.getOrNull()
        return (element as? JsonObject)?.toString() ?: "{}"
    }

    private fun buildRequestBody(
        model: String,
        request: LlmRequest,
        stream: Boolean = false,
    ): JsonObject = buildJsonObject {
        put("model", model)
        put("max_tokens", maxTokens)
        put("stream", stream)
        put("system", request.systemPrompt)
        putJsonArray("messages") {
            mergeMessages(request.messages).forEach { add(it) }
        }
        if (request.tools.isNotEmpty()) {
            putJsonArray("tools") {
                request.tools.forEach { tool ->
                    add(
                        buildJsonObject {
                            put("name", tool.name)
                            put("description", tool.description)
                            put("input_schema", parseSchemaOrEmptyObject(tool.inputSchemaJson))
                        },
                    )
                }
            }
        }
    }

    /** Anthropic 要求 user / assistant 交替出现，连续同角色消息合并为一条。 */
    private fun mergeMessages(messages: List<LlmMessage>): List<JsonObject> {
        val merged = mutableListOf<Pair<String, MutableList<JsonElement>>>()
        messages.forEach { message ->
            val role: String
            val blocks: MutableList<JsonElement>
            when (message) {
                is LlmMessage.User -> {
                    role = "user"
                    blocks = mutableListOf<JsonElement>().apply {
                        message.images.forEach { image ->
                            add(
                                buildJsonObject {
                                    put("type", "image")
                                    putJsonObject("source") {
                                        put("type", "base64")
                                        put("media_type", image.mimeType)
                                        put("data", image.base64)
                                    }
                                },
                            )
                        }
                        if (message.text.isNotBlank()) add(textBlock(message.text))
                    }
                }

                is LlmMessage.Assistant -> {
                    role = "assistant"
                    blocks = mutableListOf<JsonElement>().apply {
                        if (message.text.isNotBlank()) add(textBlock(message.text))
                        message.toolCalls.forEach { call ->
                            add(
                                buildJsonObject {
                                    put("type", "tool_use")
                                    put("id", call.id)
                                    put("name", call.modelName)
                                    put("input", parseArgumentsOrEmptyObject(call.argumentsJson))
                                },
                            )
                        }
                    }
                }

                is LlmMessage.Tool -> {
                    role = "user"
                    blocks = mutableListOf(
                        buildJsonObject {
                            put("type", "tool_result")
                            put("tool_use_id", message.toolCallId)
                            put("content", message.content)
                        },
                    )
                }
            }
            val last = merged.lastOrNull()
            if (last != null && last.first == role) {
                last.second += blocks
            } else {
                merged += role to blocks
            }
        }
        return merged.map { (role, blocks) ->
            buildJsonObject {
                put("role", role)
                putJsonArray("content") { blocks.forEach { add(it) } }
            }
        }
    }

    private fun textBlock(text: String): JsonElement = buildJsonObject {
        put("type", "text")
        put("text", text)
    }

    private fun parseResponse(body: String): LlmResponse {
        val root = runCatching { Json.parseToJsonElement(body).jsonObject }.getOrNull()
            ?: return LlmResponse.Failure(AiLlmErrors.MALFORMED_RESPONSE)
        if (root["error"] != null || root["type"].textOrNull() == "error") {
            return LlmResponse.Failure(AiLlmErrors.MODEL_ERROR)
        }
        val blocks = runCatching { root["content"]?.jsonArray }.getOrNull()
            ?: return LlmResponse.Failure(AiLlmErrors.NO_CONTENT)
        val objects = blocks.filterIsInstance<JsonObject>()
        val text = objects
            .filter { it["type"].textOrNull() == "text" }
            .joinToString(separator = "") { it["text"].textOrNull().orEmpty() }
        val toolCalls = objects
            .filter { it["type"].textOrNull() == "tool_use" }
            .mapNotNull { block ->
                val id = block["id"].textOrNull().orEmpty()
                val name = block["name"].textOrNull().orEmpty()
                if (id.isBlank() || name.isBlank()) return@mapNotNull null
                LlmToolCall(
                    id = id.take(MAX_ID_LENGTH),
                    modelName = name.take(MAX_NAME_LENGTH),
                    argumentsJson = (block["input"] ?: buildJsonObject { }).toString(),
                )
            }
        if (text.isBlank() && toolCalls.isEmpty()) {
            return LlmResponse.Failure(AiLlmErrors.NO_CONTENT)
        }
        return LlmResponse.Assistant(text = text, toolCalls = toolCalls)
    }

    private companion object {
        const val DEFAULT_TIMEOUT_MS = 30_000
        const val DEFAULT_MAX_TOKENS = 2048
        const val MAX_ID_LENGTH = 128
        const val MAX_NAME_LENGTH = 128
    }
}

/** 流式 tool_use 块累积：按 index 归并 id、名称与增量参数。 */
private class StreamToolUse {
    var id: String = ""
    var name: String = ""
    val arguments = StringBuilder()
}
