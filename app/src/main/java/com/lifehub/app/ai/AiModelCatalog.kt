package com.lifehub.app.ai

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** 模型列表查询的 HTTP 抽象；单测可替换。 */
fun interface AiModelListTransport {
    fun get(url: String, headers: Map<String, String>, timeoutMs: Int): LlmHttpResponse
}

/** 最小 GET 实现：不跟随重定向，避免密钥被带到其它主机。 */
class HttpUrlModelListTransport(
    private val maxBytes: Int = MAX_RESPONSE_BYTES,
) : AiModelListTransport {

    override fun get(
        url: String,
        headers: Map<String, String>,
        timeoutMs: Int,
    ): LlmHttpResponse {
        val connection = URI(url).toURL().openConnection() as HttpURLConnection
        return try {
            connection.requestMethod = "GET"
            connection.instanceFollowRedirects = false
            connection.connectTimeout = timeoutMs
            connection.readTimeout = timeoutMs
            headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            LlmHttpResponse(status, stream?.use { readBounded(it) })
        } finally {
            connection.disconnect()
        }
    }

    private fun readBounded(input: java.io.InputStream): String {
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
        return String(output.toByteArray(), Charsets.UTF_8)
    }

    private companion object {
        const val MAX_RESPONSE_BYTES = 512 * 1024
    }
}

/**
 * 刷新服务商的可用模型列表。
 *
 * 只读取模型 ID，不发送任何对话内容；鉴权头按协议区分，API Key 不进入 URL。
 * 返回的列表已去重、排序并限制数量，供设置页直接选择。
 */
class AiModelCatalog(
    private val transport: AiModelListTransport = HttpUrlModelListTransport(),
    private val allowInsecure: Boolean = false,
    private val timeoutMs: Int = DEFAULT_TIMEOUT_MS,
) {

    suspend fun fetch(profile: AiProviderProfile, apiKey: String?): Result<List<String>> =
        withContext(Dispatchers.IO) {
            val url = AiEndpointRules.resolveModelsUrl(profile.baseUrl, allowInsecure)
                .getOrElse {
                    return@withContext Result.failure(
                        IllegalStateException(AiLlmErrors.INVALID_ENDPOINT),
                    )
                }
            val key = apiKey?.takeIf { it.isNotBlank() }
            if (key == null && !AiEndpointRules.isLocalHost(profile.baseUrl)) {
                return@withContext Result.failure(IllegalStateException(AiLlmErrors.MISSING_KEY))
            }
            val response = try {
                transport.get(url, headers(profile.wireFormat, key), timeoutMs)
            } catch (_: Exception) {
                return@withContext Result.failure(IllegalStateException(AiLlmErrors.UNREACHABLE))
            }
            if (response.status !in 200..299) {
                return@withContext Result.failure(
                    IllegalStateException(AiLlmErrors.httpMessage(response.status)),
                )
            }
            val body = response.body?.takeIf { it.isNotBlank() }
                ?: return@withContext Result.failure(
                    IllegalStateException(AiLlmErrors.EMPTY_RESPONSE),
                )
            val models = parse(body)
            if (models.isEmpty()) {
                return@withContext Result.failure(
                    IllegalStateException("服务商未返回模型列表"),
                )
            }
            Result.success(models)
        }

    private fun headers(wireFormat: AiWireFormat, apiKey: String?): Map<String, String> =
        buildMap {
            put("Accept", "application/json")
            if (apiKey == null) return@buildMap
            when (wireFormat) {
                AiWireFormat.OPENAI_CHAT -> put("Authorization", "Bearer $apiKey")
                AiWireFormat.ANTHROPIC_MESSAGES -> {
                    put("x-api-key", apiKey)
                    put("anthropic-version", ANTHROPIC_VERSION)
                }

                AiWireFormat.GEMINI -> put("x-goog-api-key", apiKey)
            }
        }

    private fun parse(body: String): List<String> {
        val root = runCatching { Json.parseToJsonElement(body).jsonObject }.getOrNull()
            ?: return emptyList()
        val entries = sequenceOf(root["data"], root["models"])
            .mapNotNull { runCatching { it?.jsonArray }.getOrNull() }
            .flatten()
        return entries
            .mapNotNull { it.modelId() }
            .map { it.removePrefix("models/").trim() }
            .filter { it.isNotBlank() && it.length <= AiProfileRules.MAX_MODEL_LENGTH }
            .distinct()
            .sorted()
            .take(AiProfileRules.MAX_MODELS)
            .toList()
    }

    private fun JsonElement.modelId(): String? = when (this) {
        is JsonPrimitive -> contentOrNull
        is JsonObject -> runCatching { this["id"]?.jsonPrimitive?.contentOrNull }.getOrNull()
            ?: runCatching { this["name"]?.jsonPrimitive?.contentOrNull }.getOrNull()

        else -> null
    }

    private companion object {
        const val DEFAULT_TIMEOUT_MS = 15_000
    }
}
