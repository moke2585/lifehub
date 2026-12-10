package com.lifehub.app.ai

import java.util.UUID
import kotlinx.serialization.Serializable

/** 旧版单配置迁移生成的档案 ID；密钥存储沿用同一 ID 读取历史 Key。 */
internal const val AI_LEGACY_PROFILE_ID = "default"

/**
 * 模型服务的消息协议。
 *
 * 三种协议共用同一套工具描述与对话语义，差异只在请求体、鉴权头与响应解析；
 * 工具白名单、确认卡片与结果截断由 `:ai-harness` 统一处理，不随协议变化。
 */
enum class AiWireFormat(val id: String, val label: String) {
    OPENAI_CHAT("openai_chat", "OpenAI 兼容"),
    ANTHROPIC_MESSAGES("anthropic_messages", "Anthropic Messages"),
    GEMINI("gemini", "Google Gemini");

    companion object {
        fun fromId(value: String?): AiWireFormat =
            entries.firstOrNull { it.id == value } ?: OPENAI_CHAT
    }
}

/**
 * 一套可切换的模型服务配置。
 *
 * API Key 不在此结构中，由 [AiSecretStore] 按 [id] 加密保存；
 * [models] 是最近一次刷新得到的模型列表，只用于设置页选择，不参与请求。
 */
@Serializable
data class AiProviderProfile(
    val id: String,
    val name: String,
    val baseUrl: String,
    val model: String,
    val wireFormat: AiWireFormat = AiWireFormat.OPENAI_CHAT,
    /** 来自预置服务商时记录预设 ID；自定义配置为 null。 */
    val presetId: String? = null,
    val models: List<String> = emptyList(),
)

/** 档案字段的纯规则校验，设置页与存储层共用。 */
object AiProfileRules {

    const val MAX_PROFILES = 12
    const val MAX_NAME_LENGTH = 24
    const val MAX_MODEL_LENGTH = 128
    const val MAX_MODELS = 200

    private val ID_PATTERN = Regex("^[a-z0-9][a-z0-9_-]{1,31}$")
    private val MODEL_PATTERN = Regex("^[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}$")

    fun newId(): String = "p_" + UUID.randomUUID().toString().replace("-", "").take(16)

    fun validateId(id: String): String? =
        if (ID_PATTERN.matches(id)) null else "配置 ID 不合法"

    fun validateName(name: String): String? {
        val trimmed = name.trim()
        return when {
            trimmed.isEmpty() -> "名称不能为空"
            trimmed.length > MAX_NAME_LENGTH -> "名称不能超过 $MAX_NAME_LENGTH 个字符"
            trimmed.contains('\n') || trimmed.contains('\r') -> "名称不能包含换行"
            else -> null
        }
    }

    fun validateModel(model: String): String? {
        val trimmed = model.trim()
        return when {
            trimmed.isEmpty() -> "模型名不能为空"
            trimmed.length > MAX_MODEL_LENGTH -> "模型名过长"
            trimmed.contains("..") -> "模型名不合法"
            !MODEL_PATTERN.matches(trimmed) -> "模型名包含不支持的字符"
            else -> null
        }
    }
}
