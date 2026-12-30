package com.lifehub.app.ai

import com.lifehub.aiharness.LlmClient
import com.lifehub.aiharness.LlmImage
import com.lifehub.aiharness.LlmMessage
import com.lifehub.aiharness.LlmRequest
import com.lifehub.aiharness.LlmResponse
import com.lifehub.aiharness.LlmToolCall
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** 已发送的 HTTP 响应；[body] 仅用于解析，不写日志。 */
data class LlmHttpResponse(
    val status: Int,
    val body: String?,
)

fun interface LlmHttpTransport {
    fun post(
        url: String,
        headers: Map<String, String>,
        body: ByteArray,
        timeoutMs: Int,
    ): LlmHttpResponse
}

/** 最小 HTTP 实现：非流式、固定超时，不跟随重定向，避免密钥被带到其它主机。 */
class HttpUrlLlmTransport(
    private val maxBytes: Int = MAX_RESPONSE_BYTES,
) : LlmHttpTransport {

    override fun post(
        url: String,
        headers: Map<String, String>,
        body: ByteArray,
        timeoutMs: Int,
    ): LlmHttpResponse {
        val uri = URI(url)
        val connection = uri.toURL().openConnection() as HttpURLConnection
        return try {
            connection.requestMethod = "POST"
            connection.instanceFollowRedirects = false
            connection.connectTimeout = timeoutMs
            connection.readTimeout = timeoutMs
            connection.doOutput = true
            headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
            connection.outputStream.use { it.write(body) }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8 * 1024)
                var total = 0
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > maxBytes) throw IOException("响应超过上限")
                    output.write(buffer, 0, read)
                }
                String(output.toByteArray(), Charsets.UTF_8)
            }
            LlmHttpResponse(status, text)
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val MAX_RESPONSE_BYTES = 1024 * 1024
    }
}

/**
 * OpenAI 兼容的对话补全客户端。
 *
 * 配置、密钥与端点每次调用时读取，设置页修改后立即生效。
 * 错误只返回稳定、脱敏的文案，绝不包含 API Key、请求正文或服务端原始响应。
 */
class OpenAiCompatibleLlmClient(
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
        val url = AiEndpointRules.resolveChatCompletionsUrl(settings.baseUrl, allowInsecure)
            .getOrElse { return@withContext LlmResponse.Failure(AiLlmErrors.INVALID_ENDPOINT) }

        val payload = buildRequestBody(settings.model, request).toString()
        val headers = buildMap {
            if (apiKey != null) put("Authorization", "Bearer $apiKey")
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
        val url = AiEndpointRules.resolveChatCompletionsUrl(settings.baseUrl, allowInsecure)
            .getOrElse { return@withContext LlmResponse.Failure(AiLlmErrors.INVALID_ENDPOINT) }

        val payload = buildRequestBody(settings.model, request, stream = true).toString()
        val text = StringBuilder()
        val raw = StringBuilder()
        val toolCalls = linkedMapOf<Int, StreamToolCall>()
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
            if (chunk.isEmpty()) return@onLine
            if (chunk == "[DONE]") {
                finished = true
                return@onLine
            }
            val root = runCatching { Json.parseToJsonElement(chunk).jsonObject }.getOrNull()
            if (root == null) {
                malformed = true
                return@onLine
            }
            if (root["error"] != null) {
                modelError = true
                return@onLine
            }
            val choice = runCatching { root["choices"]?.jsonArray?.firstOrNull()?.jsonObject }.getOrNull()
            if (choice?.get("finish_reason").textOrNull()?.isNotBlank() == true) finished = true
            val delta = runCatching { choice?.get("delta")?.jsonObject }.getOrNull() ?: return@onLine
            val piece = delta["content"]?.let(::jsonText).orEmpty()
            if (piece.isNotEmpty()) {
                text.append(piece)
                onTextDelta(piece)
            }
            val deltas = runCatching { delta["tool_calls"]?.jsonArray }.getOrNull().orEmpty()
            deltas.forEach { element ->
                val item = runCatching { element.jsonObject }.getOrNull() ?: return@forEach
                val index = item["index"].textOrNull()?.toIntOrNull() ?: toolCalls.size
                val slot = toolCalls.getOrPut(index) { StreamToolCall() }
                item["id"]?.let(::jsonText)?.takeIf { it.isNotBlank() }?.let { slot.id = it }
                val function = runCatching { item["function"]?.jsonObject }.getOrNull()
                    ?: return@forEach
                function["name"]?.let(::jsonText)?.takeIf { it.isNotBlank() }?.let { slot.name = it }
                function["arguments"]?.let { arguments ->
                    if (arguments is JsonPrimitive) arguments.contentOrNull.orEmpty() else arguments.toString()
                }?.let { slot.arguments.append(it) }
            }
        }

        var transportFailed = false
        val response = try {
            streamTransport.stream(
                url = url,
                headers = buildMap {
                    if (apiKey != null) put("Authorization", "Bearer $apiKey")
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
            // 服务商常在最后一帧后直接断开；已收到结束标记就按正常结束处理，否则按连接失败处理。
            val hasContent = text.isNotEmpty() || toolCalls.isNotEmpty()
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
        val calls = toolCalls.entries
            .sortedBy { it.key }
            .mapNotNull { (_, slot) ->
                parseToolCall(
                    buildJsonObject {
                        put("id", slot.id)
                        putJsonObject("function") {
                            put("name", slot.name)
                            put("arguments", slot.arguments.toString())
                        }
                    },
                )
            }
        if (text.isBlank() && calls.isEmpty()) {
            return@withContext LlmResponse.Failure(AiLlmErrors.NO_CONTENT)
        }
        LlmResponse.Assistant(text = text.toString(), toolCalls = calls)
    }

    private fun buildRequestBody(
        model: String,
        request: LlmRequest,
        stream: Boolean = false,
    ): JsonObject = buildJsonObject {
        put("model", model)
        put("stream", stream)
        putJsonArray("messages") {
            add(
                buildJsonObject {
                    put("role", "system")
                    put("content", request.systemPrompt)
                },
            )
            request.messages.forEach { message -> add(message.toJson()) }
        }
        if (request.tools.isNotEmpty()) {
            putJsonArray("tools") {
                request.tools.forEach { tool ->
                    add(
                        buildJsonObject {
                            put("type", "function")
                            putJsonObject("function") {
                                put("name", tool.name)
                                put("description", tool.description)
                                put("parameters", parseSchemaOrEmptyObject(tool.inputSchemaJson))
                            }
                        },
                    )
                }
            }
            put("tool_choice", "auto")
        }
    }

    private fun LlmMessage.toJson(): JsonObject = when (this) {
        is LlmMessage.User -> buildJsonObject {
            put("role", "user")
            if (images.isEmpty()) {
                put("content", text)
            } else {
                // 带图片时 content 必须是分段数组；纯文本保持字符串，兼容不支持多模态的服务商。
                putJsonArray("content") {
                    if (text.isNotBlank()) {
                        add(
                            buildJsonObject {
                                put("type", "text")
                                put("text", text)
                            },
                        )
                    }
                    images.forEach { image ->
                        add(
                            buildJsonObject {
                                put("type", "image_url")
                                putJsonObject("image_url") {
                                    put("url", image.toDataUrl())
                                }
                            },
                        )
                    }
                }
            }
        }

        is LlmMessage.Assistant -> buildJsonObject {
            put("role", "assistant")
            if (text.isNotBlank()) put("content", text)
            if (toolCalls.isNotEmpty()) {
                putJsonArray("tool_calls") {
                    toolCalls.forEach { call ->
                        add(
                            buildJsonObject {
                                put("id", call.id)
                                put("type", "function")
                                putJsonObject("function") {
                                    put("name", call.modelName)
                                    put("arguments", call.argumentsJson)
                                }
                            },
                        )
                    }
                }
            }
        }

        is LlmMessage.Tool -> buildJsonObject {
            put("role", "tool")
            put("tool_call_id", toolCallId)
            put("content", content)
        }
    }

    private fun parseResponse(body: String): LlmResponse {
        val root = runCatching { Json.parseToJsonElement(body).jsonObject }.getOrNull()
            ?: return LlmResponse.Failure(AiLlmErrors.MALFORMED_RESPONSE)
        if (root["error"] != null) {
            return LlmResponse.Failure(AiLlmErrors.MODEL_ERROR)
        }
        val choices = runCatching { root["choices"]?.jsonArray }.getOrNull()
        val message = choices?.firstOrNull()
            ?.let { runCatching { it.jsonObject["message"]?.jsonObject }.getOrNull() }
            ?: return LlmResponse.Failure(AiLlmErrors.NO_CONTENT)

        val text = message["content"]?.let(::jsonText).orEmpty()
        val toolCalls = runCatching {
            message["tool_calls"]?.jsonArray?.mapNotNull(::parseToolCall).orEmpty()
        }.getOrElse { return LlmResponse.Failure(AiLlmErrors.MALFORMED_RESPONSE) }
        if (text.isBlank() && toolCalls.isEmpty()) {
            return LlmResponse.Failure(AiLlmErrors.NO_CONTENT)
        }
        return LlmResponse.Assistant(text = text, toolCalls = toolCalls)
    }

    private fun parseToolCall(element: JsonElement): LlmToolCall? {
        val item = runCatching { element.jsonObject }.getOrNull() ?: return null
        val id = item["id"]?.let(::jsonText).orEmpty()
        val function = runCatching { item["function"]?.jsonObject }.getOrNull() ?: return null
        val name = function["name"]?.let(::jsonText).orEmpty()
        if (id.isBlank() || name.isBlank()) return null
        val arguments = function["arguments"]?.let { raw ->
            if (raw is JsonPrimitive) raw.contentOrNull.orEmpty() else raw.toString()
        }.orEmpty()
        return LlmToolCall(
            id = id.take(MAX_ID_LENGTH),
            modelName = name.take(MAX_NAME_LENGTH),
            argumentsJson = arguments.ifBlank { "{}" },
        )
    }

    private fun LlmImage.toDataUrl(): String = "data:$mimeType;base64,$base64"

    private fun jsonText(element: JsonElement): String = when (element) {
        is JsonPrimitive -> element.contentOrNull.orEmpty()
        is JsonArray -> element.joinToString(separator = "") { part ->
            runCatching {
                part.jsonObject["text"]?.jsonPrimitive?.contentOrNull
            }.getOrNull().orEmpty()
        }

        is JsonObject -> runCatching {
            element["text"]?.jsonPrimitive?.contentOrNull
        }.getOrNull().orEmpty()
    }

    private companion object {
        const val DEFAULT_TIMEOUT_MS = 30_000
        const val MAX_ID_LENGTH = 128
        const val MAX_NAME_LENGTH = 128
    }
}

/** 流式工具调用分片累积：按 index 归并 id、名称与增量参数。 */
private class StreamToolCall {
    var id: String = ""
    var name: String = ""
    val arguments = StringBuilder()
}
