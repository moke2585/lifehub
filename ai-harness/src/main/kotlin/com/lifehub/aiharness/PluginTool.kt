package com.lifehub.aiharness

import com.lifehub.pluginapi.PluginAiToolRiskLevels

/**
 * 宿主实现的插件工具执行器。
 *
 * 目录与执行都必须经过宿主授权、参数校验与 provider 桥接；
 * `:ai-harness` 只负责对话编排，不直接访问 Android 或插件数据。
 */
interface PluginToolExecutor {
    /** 所有通过静态校验的工具，用于 AI 设置页；不启动插件进程。 */
    suspend fun catalog(): List<PluginToolDescriptor>

    /** 当前已授权、可注入模型的工具。 */
    suspend fun authorizedTools(): List<PluginToolDescriptor>

    /** 执行一次工具调用；实现负责授权复核、参数校验、确认、provider 调用与审计。 */
    suspend fun execute(request: PluginToolRequest): PluginToolResult
}

data class PluginToolDescriptor(
    val pluginId: String,
    val toolName: String,
    val modelName: String,
    val description: String,
    val riskLevel: PluginToolRisk,
    val inputSchemaJson: String,
)

enum class PluginToolRisk {
    READ_ONLY,
    MUTATE,
    DESTRUCTIVE;

    companion object {
        fun fromManifest(value: String): PluginToolRisk? = when (value) {
            PluginAiToolRiskLevels.READ_ONLY -> READ_ONLY
            PluginAiToolRiskLevels.MUTATE -> MUTATE
            PluginAiToolRiskLevels.DESTRUCTIVE -> DESTRUCTIVE
            else -> null
        }
    }
}

data class PluginToolRequest(
    val pluginId: String,
    val toolName: String,
    val argumentsJson: String,
    val requestId: String,
    val confirmed: Boolean,
)

sealed interface PluginToolResult {
    data class Success(
        val summary: String,
        val dataJson: String?,
        val truncated: Boolean,
        val refreshSourceIds: List<String> = emptyList(),
    ) : PluginToolResult

    data class Failure(
        val code: PluginToolErrorCode,
        val message: String,
    ) : PluginToolResult
}

enum class PluginToolErrorCode {
    PLUGIN_NOT_FOUND,
    PLUGIN_DISABLED,
    PLUGIN_QUARANTINED,
    TOOL_NOT_FOUND,
    TOOL_NOT_AUTHORIZED,
    CONFIRMATION_REQUIRED,
    INVALID_ARGUMENTS,
    INVALID_RESULT,
    RESULT_TOO_LARGE,
    TIMEOUT,
    PROVIDER_UNAVAILABLE,
    INTERNAL_ERROR,
}
