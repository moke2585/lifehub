package com.lifehub.app.ui

import com.lifehub.aiharness.PluginToolRisk
import com.lifehub.pluginapi.PluginAiToolRiskLevels

/** 风险级别的统一中文标签，设置页与聊天页共用。 */
internal fun aiRiskLabel(riskLevel: String): String = when (riskLevel) {
    PluginAiToolRiskLevels.READ_ONLY -> "只读"
    PluginAiToolRiskLevels.MUTATE -> "会修改数据"
    PluginAiToolRiskLevels.DESTRUCTIVE -> "会删除数据"
    else -> riskLevel
}

internal fun aiRiskLabel(risk: PluginToolRisk): String = when (risk) {
    PluginToolRisk.READ_ONLY -> "只读"
    PluginToolRisk.MUTATE -> "会修改数据"
    PluginToolRisk.DESTRUCTIVE -> "会删除数据"
}
