package com.lifehub.app.ai

import com.lifehub.aiharness.PluginToolDescriptor
import com.lifehub.aiharness.PluginToolErrorCode
import com.lifehub.aiharness.PluginToolRisk
import com.lifehub.pluginapi.PluginDescriptor
import com.lifehub.pluginapi.PluginStatus

sealed interface AiToolDecision {
    data object Granted : AiToolDecision

    data class Denied(
        val code: PluginToolErrorCode,
        val reason: String,
    ) : AiToolDecision
}

/**
 * AI 工具的独立授权链，不复用 PluginCapabilityBroker。
 *
 * 顺序固定为：插件存在 → 已启用 → 未隔离 → 工具仍声明 → 风险级别一致 →
 * 插件级开关 → 写工具工具级授权；执行前还会检查本次确认。
 */
class AiToolAuthorizer(
    private val descriptorProvider: (String) -> PluginDescriptor?,
    private val grants: AiToolGrantStore,
    private val quarantinedProvider: (String) -> Boolean = { false },
) {

    /** 用于 authorizedTools()：写工具要求已授权，但不要求本次确认。 */
    fun isGranted(tool: PluginToolDescriptor): Boolean =
        check(tool) is AiToolDecision.Granted

    /** 用于 execute()：写工具除工具级授权外，还必须带本次用户确认。 */
    fun authorize(tool: PluginToolDescriptor, confirmed: Boolean): AiToolDecision {
        when (val decision = check(tool)) {
            is AiToolDecision.Denied -> return decision
            AiToolDecision.Granted -> Unit
        }
        if (tool.riskLevel != PluginToolRisk.READ_ONLY && !confirmed) {
            return AiToolDecision.Denied(
                PluginToolErrorCode.CONFIRMATION_REQUIRED,
                "写操作需要用户确认",
            )
        }
        return AiToolDecision.Granted
    }

    private fun check(tool: PluginToolDescriptor): AiToolDecision {
        val descriptor = descriptorProvider(tool.pluginId)
            ?: return denied(PluginToolErrorCode.PLUGIN_NOT_FOUND, "插件不存在：${tool.pluginId}")
        if (descriptor.status != PluginStatus.ENABLED) {
            return denied(PluginToolErrorCode.PLUGIN_DISABLED, "插件未启用：${tool.pluginId}")
        }
        if (quarantinedProvider(tool.pluginId)) {
            return denied(PluginToolErrorCode.PLUGIN_QUARANTINED, "插件已被隔离：${tool.pluginId}")
        }
        val manifest = descriptor.manifest
            ?: return denied(PluginToolErrorCode.TOOL_NOT_FOUND, "插件清单不可用")
        val declared = manifest.aiTools.firstOrNull { it.name == tool.toolName }
            ?: return denied(PluginToolErrorCode.TOOL_NOT_FOUND, "工具未声明：${tool.toolName}")
        val risk = PluginToolRisk.fromManifest(declared.riskLevel)
            ?: return denied(PluginToolErrorCode.TOOL_NOT_FOUND, "工具风险级别非法")
        if (risk != tool.riskLevel) {
            return denied(PluginToolErrorCode.TOOL_NOT_AUTHORIZED, "工具风险级别已变化")
        }
        if (!grants.isPluginEnabled(tool.pluginId)) {
            return denied(PluginToolErrorCode.TOOL_NOT_AUTHORIZED, "插件 AI 工具总开关未开启")
        }
        if (risk != PluginToolRisk.READ_ONLY &&
            tool.toolName !in grants.grantedToolNames(tool.pluginId)
        ) {
            return denied(PluginToolErrorCode.TOOL_NOT_AUTHORIZED, "写工具需要单独授权")
        }
        return AiToolDecision.Granted
    }

    private fun denied(code: PluginToolErrorCode, reason: String): AiToolDecision =
        AiToolDecision.Denied(code, reason)
}
