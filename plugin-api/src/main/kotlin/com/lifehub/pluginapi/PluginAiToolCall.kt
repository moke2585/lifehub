package com.lifehub.pluginapi

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * APK 插件 `aiTool` provider 方法的请求体。
 *
 * 宿主只在本轮工具白名单内调用；`arguments` 已通过 JSON Schema 子集校验。
 */
@Serializable
data class PluginAiToolCallRequest(
    val pluginId: String,
    val tool: String,
    val arguments: JsonObject,
    val requestId: String,
    val confirmed: Boolean,
    val protocol: Int = 1,
)

@Serializable
data class PluginAiToolCallResponse(
    val ok: Boolean,
    val result: PluginAiToolResultPayload? = null,
    val error: PluginAiToolErrorPayload? = null,
    val refreshSourceIds: List<String> = emptyList(),
)

@Serializable
data class PluginAiToolResultPayload(
    val summary: String,
    val data: JsonElement? = null,
    val truncated: Boolean = false,
)

@Serializable
data class PluginAiToolErrorPayload(
    val code: String,
    val message: String,
)

object PluginAiToolErrorCodes {
    const val TOOL_NOT_FOUND: String = "TOOL_NOT_FOUND"
    const val INVALID_ARGUMENTS: String = "INVALID_ARGUMENTS"
    const val DENIED: String = "DENIED"
    const val CONFIRMATION_REQUIRED: String = "CONFIRMATION_REQUIRED"
    const val RESULT_TOO_LARGE: String = "RESULT_TOO_LARGE"
    const val TIMEOUT: String = "TIMEOUT"
    const val INTERNAL_ERROR: String = "INTERNAL_ERROR"
}
