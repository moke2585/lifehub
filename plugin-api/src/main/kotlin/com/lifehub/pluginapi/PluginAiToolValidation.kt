package com.lifehub.pluginapi

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject

enum class AiToolIssueCode {
    TOO_MANY_TOOLS,
    INVALID_NAME,
    DUPLICATE_NAME,
    INVALID_DESCRIPTION,
    INVALID_RISK_LEVEL,
    INDEX_TOO_LARGE,
    MISSING_FILE,
    UNEXPECTED_FILE,
    UNSAFE_FILE_PATH,
    INVALID_FILE,
    INVALID_FILE_VERSION,
    TOOL_SET_MISMATCH,
    INVALID_SCHEMA,
    RISK_LEVEL_MISMATCH,
}

data class AiToolIssue(
    val code: AiToolIssueCode,
    val message: String,
)

data class AiToolValidation(
    val issues: List<AiToolIssue>,
) {
    val isValid: Boolean get() = issues.isEmpty()
}

/**
 * 校验 manifest 里的 AI 工具轻量索引。
 *
 * 与 [PluginManifestValidator] 分开：AI 工具声明错误只禁用该插件的 AI 能力，
 * 不产生 [PluginIssue]，也不把插件升级为 INCOMPATIBLE。
 */
object PluginAiToolManifestValidator {
    private val namePattern = Regex("^[a-z][a-z0-9_]{1,31}$")
    private val json = Json { encodeDefaults = true }

    fun validate(manifest: PluginManifest): AiToolValidation {
        val issues = mutableListOf<AiToolIssue>()
        val tools = manifest.aiTools
        val file = manifest.aiToolsFile

        if (tools.isEmpty()) {
            if (!file.isNullOrBlank()) {
                issues += AiToolIssue(
                    AiToolIssueCode.UNEXPECTED_FILE,
                    "未声明 aiTools 时不应提供 aiToolsFile",
                )
            }
            return AiToolValidation(issues)
        }

        if (tools.size > PluginAiToolLimits.MAX_TOOLS_PER_PLUGIN) {
            issues += AiToolIssue(
                AiToolIssueCode.TOO_MANY_TOOLS,
                "AI 工具数量 ${tools.size} 超过上限 ${PluginAiToolLimits.MAX_TOOLS_PER_PLUGIN}",
            )
        }

        val names = mutableSetOf<String>()
        tools.forEachIndexed { index, tool ->
            if (!namePattern.matches(tool.name)) {
                issues += AiToolIssue(
                    AiToolIssueCode.INVALID_NAME,
                    "aiTools[$index].name 必须匹配 ${namePattern.pattern}",
                )
            } else if (!names.add(tool.name)) {
                issues += AiToolIssue(
                    AiToolIssueCode.DUPLICATE_NAME,
                    "AI 工具名重复：${tool.name}",
                )
            }

            if (tool.description.isBlank()) {
                issues += AiToolIssue(
                    AiToolIssueCode.INVALID_DESCRIPTION,
                    "AI 工具 ${tool.name} 的 description 不能为空",
                )
            } else if (tool.description.length > PluginAiToolLimits.MAX_DESCRIPTION_LENGTH) {
                issues += AiToolIssue(
                    AiToolIssueCode.INVALID_DESCRIPTION,
                    "AI 工具 ${tool.name} 的 description 超过 " +
                        "${PluginAiToolLimits.MAX_DESCRIPTION_LENGTH} 字符",
                )
            } else if (tool.description.contains('\n') || tool.description.contains('\r')) {
                issues += AiToolIssue(
                    AiToolIssueCode.INVALID_DESCRIPTION,
                    "AI 工具 ${tool.name} 的 description 必须为单行",
                )
            }

            if (tool.riskLevel !in PluginAiToolRiskLevels.all) {
                issues += AiToolIssue(
                    AiToolIssueCode.INVALID_RISK_LEVEL,
                    "AI 工具 ${tool.name} 的 riskLevel 非法：${tool.riskLevel}",
                )
            }
        }

        if (file.isNullOrBlank()) {
            issues += AiToolIssue(
                AiToolIssueCode.MISSING_FILE,
                "声明 aiTools 时必须提供 aiToolsFile",
            )
        } else if (!PluginPathRules.isSafeRelativePath(file)) {
            issues += AiToolIssue(
                AiToolIssueCode.UNSAFE_FILE_PATH,
                "aiToolsFile 路径不安全：$file",
            )
        }

        val encoded = json.encodeToString(ListSerializer(PluginAiTool.serializer()), tools)
        val indexBytes = encoded.toByteArray(Charsets.UTF_8).size
        if (indexBytes > PluginAiToolLimits.MAX_INDEX_BYTES) {
            issues += AiToolIssue(
                AiToolIssueCode.INDEX_TOO_LARGE,
                "aiTools 索引 $indexBytes 字节，超过上限 ${PluginAiToolLimits.MAX_INDEX_BYTES}",
            )
        }

        return AiToolValidation(issues)
    }
}

/**
 * 校验 [PluginManifest.aiToolsFile] 指向的 ai_tools.json。
 *
 * 解析失败、工具集合不一致、schema 非法或 riskLevel 冲突时返回问题列表；
 * 调用方应只禁用该插件的 AI 能力，不改变插件本体状态。
 */
@Serializable
data class PluginAiToolsDocument(
    val version: Int,
    val tools: List<PluginAiToolDefinition> = emptyList(),
)

@Serializable
data class PluginAiToolDefinition(
    val name: String,
    val inputSchema: JsonElement = JsonNull,
    val riskLevel: String? = null,
)

object PluginAiToolsFileParser {
    private val json = Json {
        ignoreUnknownKeys = false
        isLenient = false
    }

    fun parse(rawJson: String): Result<PluginAiToolsDocument> = runCatching {
        json.decodeFromString<PluginAiToolsDocument>(rawJson)
    }
}

object PluginAiToolsFileValidator {
    private val namePattern = Regex("^[a-z][a-z0-9_]{1,31}$")

    fun validate(manifest: PluginManifest, rawJson: String): AiToolValidation {
        val issues = mutableListOf<AiToolIssue>()
        val rawBytes = rawJson.toByteArray(Charsets.UTF_8).size
        if (rawBytes > PluginAiToolLimits.MAX_FILE_BYTES) {
            return AiToolValidation(
                listOf(
                    AiToolIssue(
                        AiToolIssueCode.INVALID_FILE,
                        "ai_tools.json 为 $rawBytes 字节，超过上限 " +
                            "${PluginAiToolLimits.MAX_FILE_BYTES}",
                    ),
                ),
            )
        }

        val file = PluginAiToolsFileParser.parse(rawJson).getOrElse { error ->
            return AiToolValidation(
                listOf(
                    AiToolIssue(
                        AiToolIssueCode.INVALID_FILE,
                        "ai_tools.json 解析失败：${error.message ?: "未知错误"}",
                    ),
                ),
            )
        }

        if (file.version != 1) {
            issues += AiToolIssue(
                AiToolIssueCode.INVALID_FILE_VERSION,
                "ai_tools.json 的 version 必须为 1，实际为 ${file.version}",
            )
        }
        if (file.tools.size > PluginAiToolLimits.MAX_TOOLS_PER_PLUGIN) {
            issues += AiToolIssue(
                AiToolIssueCode.TOO_MANY_TOOLS,
                "ai_tools.json 工具数量 ${file.tools.size} 超过上限 " +
                    "${PluginAiToolLimits.MAX_TOOLS_PER_PLUGIN}",
            )
        }

        val manifestTools = manifest.aiTools.associateBy { it.name }
        if (manifestTools.isEmpty()) {
            issues += AiToolIssue(
                AiToolIssueCode.TOOL_SET_MISMATCH,
                "manifest 未声明 aiTools，不应提供 ai_tools.json",
            )
        }

        val seen = mutableSetOf<String>()
        file.tools.forEach { entry ->
            if (!namePattern.matches(entry.name)) {
                issues += AiToolIssue(
                    AiToolIssueCode.INVALID_NAME,
                    "ai_tools.json 工具名非法：${entry.name}",
                )
            } else if (!seen.add(entry.name)) {
                issues += AiToolIssue(
                    AiToolIssueCode.DUPLICATE_NAME,
                    "ai_tools.json 工具名重复：${entry.name}",
                )
            }

            val declared = manifestTools[entry.name]

            val schema = entry.inputSchema as? JsonObject
            if (schema == null) {
                issues += AiToolIssue(
                    AiToolIssueCode.INVALID_SCHEMA,
                    "工具 ${entry.name} 的 inputSchema 必须是 JSON 对象",
                )
            } else {
                val schemaBytes = schema.toString().toByteArray(Charsets.UTF_8).size
                if (schemaBytes > PluginAiToolLimits.MAX_SCHEMA_BYTES) {
                    issues += AiToolIssue(
                        AiToolIssueCode.INVALID_SCHEMA,
                        "工具 ${entry.name} 的 inputSchema 为 $schemaBytes 字节，超过上限 " +
                            "${PluginAiToolLimits.MAX_SCHEMA_BYTES}",
                    )
                }
                PluginToolSchemaValidator.validateSchema(schema).forEach { issue ->
                    issues += AiToolIssue(
                        AiToolIssueCode.INVALID_SCHEMA,
                        "工具 ${entry.name} 的 schema ${issue.path}：${issue.message}",
                    )
                }
            }

            entry.riskLevel?.let { risk ->
                if (risk !in PluginAiToolRiskLevels.all) {
                    issues += AiToolIssue(
                        AiToolIssueCode.INVALID_RISK_LEVEL,
                        "工具 ${entry.name} 的 riskLevel 非法：$risk",
                    )
                } else if (declared != null && risk != declared.riskLevel) {
                    issues += AiToolIssue(
                        AiToolIssueCode.RISK_LEVEL_MISMATCH,
                        "工具 ${entry.name} 的 riskLevel「$risk」与 manifest「${declared.riskLevel}」不一致",
                    )
                }
            }
        }

        (manifestTools.keys - seen).forEach { missing ->
            issues += AiToolIssue(
                AiToolIssueCode.TOOL_SET_MISMATCH,
                "ai_tools.json 缺少 manifest 声明的工具：$missing",
            )
        }
        (seen - manifestTools.keys).forEach { extra ->
            issues += AiToolIssue(
                AiToolIssueCode.TOOL_SET_MISMATCH,
                "ai_tools.json 多出未在 manifest 声明的工具：$extra",
            )
        }

        return AiToolValidation(issues)
    }
}
