package com.lifehub.pluginapi

import kotlinx.serialization.Serializable

/**
 * manifest 中的 AI 工具轻量索引。
 *
 * 完整参数 schema 放在 [PluginManifest.aiToolsFile] 指向的 assets 文件里，
 * manifest 只保留设置页与授权列表需要的摘要。
 */
@Serializable
data class PluginAiTool(
    val name: String,
    val description: String,
    val riskLevel: String,
)

object PluginAiToolRiskLevels {
    const val READ_ONLY: String = "read_only"
    const val MUTATE: String = "mutate"
    const val DESTRUCTIVE: String = "destructive"

    val all: Set<String> = setOf(READ_ONLY, MUTATE, DESTRUCTIVE)
}

/** AI 工具契约的资源上限，宿主与插件共用。 */
object PluginAiToolLimits {
    const val MAX_TOOLS_PER_PLUGIN: Int = 15
    const val MAX_INDEX_BYTES: Int = 8 * 1024
    const val MAX_FILE_BYTES: Int = 64 * 1024
    const val MAX_DESCRIPTION_LENGTH: Int = 200
    const val MAX_SCHEMA_BYTES: Int = 8 * 1024
    const val MAX_ARGUMENTS_BYTES: Int = 16 * 1024
    const val MAX_RESULT_BYTES: Int = 64 * 1024
    const val MAX_SUMMARY_BYTES: Int = 2 * 1024

    /** Schema 递归深度安全上限；超出时拒绝该工具。 */
    const val MAX_SCHEMA_DEPTH: Int = 8
}
