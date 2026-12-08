package com.lifehub.app.ai

import com.lifehub.aiharness.LlmClient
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
    private val allowInsecure: Boolean = false,
    private val timeoutMs: Int = DEFAULT_TIMEOUT_MS,
) : LlmClient {

    override suspend fun complete(request: LlmRequest): LlmResponse = withContext(Dispatchers.IO) {
        val settings = settingsProvider()
        if (!settings.enabled) return@withContext LlmResponse.Failure("AI 助手未开启")
        if (!settings.isConfigured) return@withContext LlmResponse.Failure("尚未配置模型")
        val apiKey = apiKeyProvider()?.takeIf { it.isNotBlank() }
            ?: return@withContext LlmResponse.Failure("尚未配置 API Key")
        val url = AiEndpointRules.resolveChatCompletionsUrl(settings.baseUrl, allowInsecure)
            .getOrElse { return@withContext LlmResponse.Failure("Endpoint 配置无效") }

        val payload = buildRequestBody(settings.model, request).toString()
        val response = try {
            transport.post(
                url = url,
                headers = mapOf(
                    "Authorization" to "Bearer $apiKey",
                    "Content-Type" to "application/json",
                    "Accept" to "application/json",
                ),
                body = payload.toByteArray(Charsets.UTF_8),
                timeoutMs = timeoutMs,
            )
        } catch (_: Exception) {
            return@withContext LlmResponse.Failure("无法连接模型服务")
        }

        if (response.status !in 200..299) {
            return@withContext LlmResponse.Failure(httpErrorMessage(response.status))
        }
        val body = response.body?.takeIf { it.isNotBlank() }
            ?: return@withContext LlmResponse.Failure("模型响应为空")
        parseResponse(body)
    }

    private fun buildRequestBody(model: String, request: LlmRequest): JsonObject = buildJsonObject {
        put("model", model)
        put("stream", false)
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
                                put("parameters", parseSchema(tool.inputSchemaJson))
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
            put("content", text)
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

    private fun parseSchema(raw: String): JsonElement =
        runCatching { Json.parseToJsonElement(raw) }.getOrElse {
            buildJsonObject { put("type", "object") }
        }

    private fun parseResponse(body: String): LlmResponse {
        val root = runCatching { Json.parseToJsonElement(body).jsonObject }.getOrNull()
            ?: return LlmResponse.Failure("模型响应格式不正确")
        if (root["error"] != null) {
            return LlmResponse.Failure("模型返回错误")
        }
        val choices = runCatching { root["choices"]?.jsonArray }.getOrNull()
        val message = choices?.firstOrNull()
            ?.let { runCatching { it.jsonObject["message"]?.jsonObject }.getOrNull() }
            ?: return LlmResponse.Failure("模型没有返回内容")

        val text = message["content"]?.let(::jsonText).orEmpty()
        val toolCalls = runCatching {
            message["tool_calls"]?.jsonArray?.mapNotNull(::parseToolCall).orEmpty()
        }.getOrElse { return LlmResponse.Failure("模型响应格式不正确") }
        if (text.isBlank() && toolCalls.isEmpty()) {
            return LlmResponse.Failure("模型没有返回内容")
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

    private fun httpErrorMessage(status: Int): String = when (status) {
        401, 403 -> "模型鉴权失败，请检查 API Key"
        404 -> "模型接口不存在，请检查 Endpoint"
        408, 504 -> "模型请求超时"
        429 -> "模型请求过于频繁，请稍后再试"
        in 500..599 -> "模型服务暂时不可用"
        else -> "模型请求失败（HTTP $status）"
    }

    private companion object {
        const val DEFAULT_TIMEOUT_MS = 30_000
        const val MAX_ID_LENGTH = 128
        const val MAX_NAME_LENGTH = 128
    }
}
