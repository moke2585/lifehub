package com.lifehub.app.ai

import com.lifehub.aiharness.AiAuditEvent
import com.lifehub.aiharness.PluginToolDescriptor
import com.lifehub.aiharness.PluginToolErrorCode
import com.lifehub.aiharness.PluginToolExecutor
import com.lifehub.aiharness.PluginToolRequest
import com.lifehub.aiharness.PluginToolResult
import com.lifehub.aiharness.PluginToolRisk
import com.lifehub.pluginapi.PluginAiToolCallRequest
import com.lifehub.pluginapi.PluginAiToolCallResponse
import com.lifehub.pluginapi.PluginAiToolLimits
import com.lifehub.pluginapi.PluginToolSchemaValidator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * 宿主侧 AI 工具执行器。
 *
 * 负责目录查询、授权复核、参数二次校验、provider 调用、超时、结果裁剪与审计；
 * 同一插件的调用串行，不同插件可并行。provider 返回的异常与文案不会直接
 * 暴露给模型，只映射为稳定错误码和安全文案。
 */
class PluginToolExecutorImpl(
    private val catalogProvider: suspend () -> List<PluginToolDescriptor>,
    private val authorizer: AiToolAuthorizer,
    private val invoke: (PluginAiToolCallRequest) -> PluginAiToolCallResponse?,
    private val onRefresh: (pluginId: String, sourceIds: List<String>) -> Unit = { _, _ -> },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val readOnlyTimeoutMillis: Long = 15_000L,
    private val writeTimeoutMillis: Long = 30_000L,
    private val audit: (AiAuditEvent) -> Unit = {},
    private val log: (String) -> Unit = {},
) : PluginToolExecutor {

    private val locks = ConcurrentHashMap<String, Mutex>()
    private val ipcExecutor = Executors.newCachedThreadPool { r ->
        Thread(r, "LifeHub-AiToolIpc").apply { isDaemon = true }
    }

    override suspend fun catalog(): List<PluginToolDescriptor> = catalogProvider()

    override suspend fun authorizedTools(): List<PluginToolDescriptor> =
        catalogProvider().filter { authorizer.isGranted(it) }

    override suspend fun execute(request: PluginToolRequest): PluginToolResult {
        val started = System.nanoTime()
        val tool = catalogProvider().firstOrNull {
            it.pluginId == request.pluginId && it.toolName == request.toolName
        } ?: return failure(
            request = request,
            tool = null,
            code = PluginToolErrorCode.TOOL_NOT_FOUND,
            message = "工具不存在",
            startedNanos = started,
        )

        when (val decision = authorizer.authorize(tool, request.confirmed)) {
            is AiToolDecision.Denied -> return failure(
                request = request,
                tool = tool,
                code = decision.code,
                message = decision.reason,
                startedNanos = started,
            )

            AiToolDecision.Granted -> Unit
        }

        if (!REQUEST_ID_PATTERN.matches(request.requestId)) {
            return failure(
                request = request,
                tool = tool,
                code = PluginToolErrorCode.INVALID_ARGUMENTS,
                message = "requestId 不合法",
                startedNanos = started,
            )
        }

        val argumentIssues = PluginToolSchemaValidator.validateArguments(
            tool.inputSchemaJson,
            request.argumentsJson,
        )
        if (argumentIssues.isNotEmpty()) {
            return failure(
                request = request,
                tool = tool,
                code = PluginToolErrorCode.INVALID_ARGUMENTS,
                message = argumentIssues.take(3).joinToString("；") {
                    "${it.path}: ${it.message}"
                },
                startedNanos = started,
            )
        }
        val arguments = runCatching {
            Json.parseToJsonElement(request.argumentsJson) as? JsonObject
        }.getOrNull() ?: return failure(
            request = request,
            tool = tool,
            code = PluginToolErrorCode.INVALID_ARGUMENTS,
            message = "参数必须是 JSON 对象",
            startedNanos = started,
        )

        val payload = PluginAiToolCallRequest(
            pluginId = request.pluginId,
            tool = request.toolName,
            arguments = arguments,
            requestId = request.requestId,
            confirmed = request.confirmed,
            protocol = 1,
        )
        val timeoutMillis = if (tool.riskLevel == PluginToolRisk.READ_ONLY) {
            readOnlyTimeoutMillis
        } else {
            writeTimeoutMillis
        }
        val mutex = locks.computeIfAbsent(request.pluginId) { Mutex() }
        val response = try {
            mutex.withLock {
                withContext(ioDispatcher) {
                    val future = ipcExecutor.submit<PluginAiToolCallResponse?> { invoke(payload) }
                    try {
                        future.get(timeoutMillis, TimeUnit.MILLISECONDS)
                    } catch (e: TimeoutException) {
                        future.cancel(true)
                        throw e
                    } catch (e: CancellationException) {
                        future.cancel(true)
                        throw e
                    }
                }
            }
        } catch (_: TimeoutException) {
            return failure(
                request = request,
                tool = tool,
                code = PluginToolErrorCode.TIMEOUT,
                message = "工具执行超时",
                startedNanos = started,
            )
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            return failure(
                request = request,
                tool = tool,
                code = PluginToolErrorCode.PROVIDER_UNAVAILABLE,
                message = "插件服务不可用",
                startedNanos = started,
            )
        } ?: return failure(
            request = request,
            tool = tool,
            code = PluginToolErrorCode.PROVIDER_UNAVAILABLE,
            message = "插件服务不可用",
            startedNanos = started,
        )

        val result = mapResponse(response)
        audit(
            AiAuditEvent(
                pluginId = tool.pluginId,
                toolName = tool.toolName,
                riskLevel = tool.riskLevel,
                confirmed = request.confirmed,
                success = result is PluginToolResult.Success,
                errorCode = (result as? PluginToolResult.Failure)?.code,
                durationMs = (System.nanoTime() - started) / 1_000_000,
            ),
        )
        if (result is PluginToolResult.Success && result.refreshSourceIds.isNotEmpty()) {
            onRefresh(request.pluginId, result.refreshSourceIds)
        }
        return result
    }

    private fun mapResponse(response: PluginAiToolCallResponse): PluginToolResult {
        if (!response.ok) {
            val code = response.error?.code?.toErrorCode() ?: PluginToolErrorCode.INTERNAL_ERROR
            val message = response.error?.message
                ?.takeIf { it.isNotBlank() }
                ?: "插件返回错误"
            return PluginToolResult.Failure(code, truncateUtf8(message, MAX_TEXT_BYTES))
        }
        val payload = response.result
            ?: return PluginToolResult.Failure(
                PluginToolErrorCode.INVALID_RESULT,
                "插件结果缺少 result",
            )
        if (payload.summary.isBlank()) {
            return PluginToolResult.Failure(
                PluginToolErrorCode.INVALID_RESULT,
                "插件结果缺少 summary",
            )
        }

        val summary = truncateUtf8(payload.summary, PluginAiToolLimits.MAX_SUMMARY_BYTES)
        var truncated = payload.truncated || summary != payload.summary
        val dataJson = payload.data?.toString()
        val size = buildJsonObject {
            put("summary", summary)
            payload.data?.let { put("data", it) }
        }.toString().toByteArray(Charsets.UTF_8).size
        if (size > PluginAiToolLimits.MAX_RESULT_BYTES) {
            truncated = true
            return PluginToolResult.Success(
                summary = summary,
                dataJson = null,
                truncated = truncated,
                refreshSourceIds = sanitizeRefreshIds(response.refreshSourceIds),
            )
        }
        return PluginToolResult.Success(
            summary = summary,
            dataJson = dataJson,
            truncated = truncated,
            refreshSourceIds = sanitizeRefreshIds(response.refreshSourceIds),
        )
    }

    private fun failure(
        request: PluginToolRequest,
        tool: PluginToolDescriptor?,
        code: PluginToolErrorCode,
        message: String,
        startedNanos: Long,
    ): PluginToolResult.Failure {
        val safe = truncateUtf8(message, MAX_TEXT_BYTES)
        if (tool == null) {
            log("ai_tool_${code.name.lowercase()} plugin=${request.pluginId} tool=${request.toolName}")
        } else {
            audit(
                AiAuditEvent(
                    pluginId = tool.pluginId,
                    toolName = tool.toolName,
                    riskLevel = tool.riskLevel,
                    confirmed = request.confirmed,
                    success = false,
                    errorCode = code,
                    durationMs = (System.nanoTime() - startedNanos) / 1_000_000,
                ),
            )
        }
        return PluginToolResult.Failure(code, safe)
    }

    private fun sanitizeRefreshIds(ids: List<String>): List<String> =
        ids.asSequence()
            .filter { it.isNotBlank() && it.length <= MAX_REFRESH_ID_LENGTH }
            .take(MAX_REFRESH_IDS)
            .toList()

    private fun String.toErrorCode(): PluginToolErrorCode =
        runCatching { PluginToolErrorCode.valueOf(this) }
            .getOrDefault(PluginToolErrorCode.INTERNAL_ERROR)

    private fun truncateUtf8(text: String, maxBytes: Int): String {
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (bytes.size <= maxBytes) return text
        val suffix = "…"
        val limit = (maxBytes - suffix.toByteArray(Charsets.UTF_8).size).coerceAtLeast(0)
        var end = limit
        while (end > 0 && (bytes[end].toInt() and 0xC0) == 0x80) {
            end--
        }
        return String(bytes, 0, end, Charsets.UTF_8) + suffix
    }

    private companion object {
        val REQUEST_ID_PATTERN = Regex("^[A-Za-z0-9_-]{1,64}$")
        const val MAX_TEXT_BYTES = 2 * 1024
        const val MAX_REFRESH_IDS = 20
        const val MAX_REFRESH_ID_LENGTH = 128
    }
}
