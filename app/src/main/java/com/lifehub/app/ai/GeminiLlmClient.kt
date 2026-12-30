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
 * Google Gemini generateContent 协议客户端。
 *
 * API Key 通过 `x-goog-api-key` 头发送，不进入 URL；
 * 工具调用没有服务端 ID，这里按顺序生成稳定 ID 供会话引擎去重。
 */
class GeminiLlmClient(
    private val settingsProvider: () -> AiSettings,
    private val apiKeyProvider: () -> String?,
    private val transport: LlmHttpTransport = HttpUrlLlmTransport(),
    private val streamTransport: LlmStreamTransport = HttpUrlLlmStreamTransport(),
    private val allowInsecure: Boolean = false,
    private val timeoutMs: Int = DEFAULT_TIMEOUT_MS,
) : LlmClient {

    override suspend fun complete(request: LlmRequest): LlmResponse = withContext(Dispatchers.IO) {
        val settings = settingsProvider()
        if (!settings.enabled) return@withContext LlmResponse.Failure(AiLlmErrors.DISABLED)
        if (!settings.isConfigured) return@withContext LlmResponse.Failure(AiLlmErrors.UNCONFIGURED)
        val apiKey = apiKeyProvider()?.takeIf { it.isNotBlank() }
        if (apiKey == null && !AiEndpointRules.isLocalHost(settings.baseUrl)) {
            return@withContext LlmResponse.Failure(AiLlmErrors.MISSING_KEY)
        }
        val url = AiEndpointRules.resolveGeminiGenerateContentUrl(
            baseUrl = settings.baseUrl,
            model = settings.model,
            allowInsecure = allowInsecure,
        ).getOrElse { return@withContext LlmResponse.Failure(AiLlmErrors.INVALID_ENDPOINT) }

        val payload = buildRequestBody(request).toString()
        val headers = buildMap {
            if (apiKey != null) put("x-goog-api-key", apiKey)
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
        val url = AiEndpointRules.resolveGeminiStreamUrl(
            baseUrl = settings.baseUrl,
            model = settings.model,
            allowInsecure = allowInsecure,
        ).getOrElse { return@withContext LlmResponse.Failure(AiLlmErrors.INVALID_ENDPOINT) }

        val payload = buildRequestBody(request).toString()
        val text = StringBuilder()
        val raw = StringBuilder()
        val functionCalls = mutableListOf<JsonObject>()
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
            if (root["error"] != null) {
                modelError = true
                return@onLine
            }
            val candidate = runCatching {
                root["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
            }.getOrNull()
            if (candidate?.get("finishReason").textOrNull()?.isNotBlank() == true) finished = true
            val parts = runCatching {
                candidate?.get("content")?.jsonObject?.get("parts")?.jsonArray
            }.getOrNull() ?: return@onLine
            parts.filterIsInstance<JsonObject>().forEach { part ->
                val isThought = part["thought"].textOrNull() == "true"
                if (!isThought) {
                    val piece = part["text"].textOrNull().orEmpty()
                    if (piece.isNotEmpty()) {
                        text.append(piece)
                        onTextDelta(piece)
                    }
                }
                (part["functionCall"] as? JsonObject)?.let { functionCalls += it }
            }
        }

        var transportFailed = false
        val response = try {
            streamTransport.stream(
                url = url,
                headers = buildMap {
                    if (apiKey != null) put("x-goog-api-key", apiKey)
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
            // 已收到 finishReason 就按正常结束处理，否则按连接失败处理。
            val hasContent = text.isNotEmpty() || functionCalls.isNotEmpty()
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
        val calls = functionCalls.mapIndexedNotNull { index, call ->
            val name = call["name"].textOrNull().orEmpty()
            if (name.isBlank()) return@mapIndexedNotNull null
            LlmToolCall(
                id = "gemini_call_${index + 1}",
                modelName = name.take(MAX_NAME_LENGTH),
                argumentsJson = (call["args"] ?: buildJsonObject { }).toString(),
            )
        }
        if (text.isBlank() && calls.isEmpty()) {
            return@withContext LlmResponse.Failure(AiLlmErrors.NO_CONTENT)
        }
        LlmResponse.Assistant(text = text.toString(), toolCalls = calls)
    }

    private fun buildRequestBody(request: LlmRequest): JsonObject = buildJsonObject {
        putJsonObject("systemInstruction") {
            putJsonArray("parts") {
                add(buildJsonObject { put("text", request.systemPrompt) })
            }
        }
        putJsonArray("contents") {
            mergeContents(request.messages).forEach { add(it) }
        }
        if (request.tools.isNotEmpty()) {
            putJsonArray("tools") {
                add(
                    buildJsonObject {
                        putJsonArray("functionDeclarations") {
                            request.tools.forEach { tool ->
                                add(
                                    buildJsonObject {
                                        put("name", tool.name)
                                        put("description", tool.description)
                                        put("parameters", parseSchemaOrEmptyObject(tool.inputSchemaJson))
                                    },
                                )
                            }
                        }
                    },
                )
            }
            putJsonObject("toolConfig") {
                putJsonObject("functionCallingConfig") { put("mode", "AUTO") }
            }
        }
    }

    /** Gemini 要求 user / model 交替出现，连续同角色内容合并为一个 content。 */
    private fun mergeContents(messages: List<LlmMessage>): List<JsonObject> {
        val merged = mutableListOf<Pair<String, MutableList<JsonElement>>>()
        messages.forEach { message ->
            val role: String
            val parts: MutableList<JsonElement>
            when (message) {
                is LlmMessage.User -> {
                    role = "user"
                    parts = mutableListOf<JsonElement>().apply {
                        if (message.text.isNotBlank()) {
                            add(buildJsonObject { put("text", message.text) })
                        }
                        message.images.forEach { image ->
                            add(
                                buildJsonObject {
                                    putJsonObject("inlineData") {
                                        put("mimeType", image.mimeType)
                                        put("data", image.base64)
                                    }
                                },
                            )
                        }
                    }
                }

                is LlmMessage.Assistant -> {
                    role = "model"
                    parts = mutableListOf<JsonElement>().apply {
                        if (message.text.isNotBlank()) {
                            add(buildJsonObject { put("text", message.text) })
                        }
                        message.toolCalls.forEach { call ->
                            add(
                                buildJsonObject {
                                    putJsonObject("functionCall") {
                                        put("name", call.modelName)
                                        put("args", parseArgumentsOrEmptyObject(call.argumentsJson))
                                    }
                                },
                            )
                        }
                    }
                }

                is LlmMessage.Tool -> {
                    role = "user"
                    parts = mutableListOf(
                        buildJsonObject {
                            putJsonObject("functionResponse") {
                                put("name", message.toolName)
                                put("response", toolResponse(message.content))
                            }
                        },
                    )
                }
            }
            val last = merged.lastOrNull()
            if (last != null && last.first == role) {
                last.second += parts
            } else {
                merged += role to parts
            }
        }
        return merged.map { (role, parts) ->
            buildJsonObject {
                put("role", role)
                putJsonArray("parts") { parts.forEach { add(it) } }
            }
        }
    }

    /** functionResponse.response 必须是对象；工具结果本身是 JSON 信封字符串。 */
    private fun toolResponse(content: String): JsonObject =
        runCatching { Json.parseToJsonElement(content) as? JsonObject }.getOrNull()
            ?: buildJsonObject { put("result", content) }

    private fun parseResponse(body: String): LlmResponse {
        val root = runCatching { Json.parseToJsonElement(body).jsonObject }.getOrNull()
            ?: return LlmResponse.Failure(AiLlmErrors.MALFORMED_RESPONSE)
        if (root["error"] != null) {
            return LlmResponse.Failure(AiLlmErrors.MODEL_ERROR)
        }
        val parts = runCatching {
            root["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
                ?.get("content")?.jsonObject
                ?.get("parts")?.jsonArray
        }.getOrNull() ?: return LlmResponse.Failure(AiLlmErrors.NO_CONTENT)

        val objects = parts.filterIsInstance<JsonObject>()
        val text = objects
            .filterNot { it["thought"].textOrNull() == "true" }
            .joinToString(separator = "") { it["text"].textOrNull().orEmpty() }
        val toolCalls = objects
            .mapNotNull { it["functionCall"] as? JsonObject }
            .mapIndexedNotNull { index, call ->
                val name = call["name"].textOrNull().orEmpty()
                if (name.isBlank()) return@mapIndexedNotNull null
                LlmToolCall(
                    id = "gemini_call_${index + 1}",
                    modelName = name.take(MAX_NAME_LENGTH),
                    argumentsJson = (call["args"] ?: buildJsonObject { }).toString(),
                )
            }
        if (text.isBlank() && toolCalls.isEmpty()) {
            return LlmResponse.Failure(AiLlmErrors.NO_CONTENT)
        }
        return LlmResponse.Assistant(text = text, toolCalls = toolCalls)
    }

    private companion object {
        const val DEFAULT_TIMEOUT_MS = 30_000
        const val MAX_NAME_LENGTH = 128
    }
}
