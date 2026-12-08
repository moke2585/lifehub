package com.lifehub.app.ai

import android.content.SharedPreferences
import androidx.core.content.edit
import java.net.URI
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 用户可见的 AI 模型配置；API Key 不在此结构中，单独加密保存。 */
data class AiSettings(
    val enabled: Boolean = false,
    val baseUrl: String = "",
    val model: String = "",
) {
    val isConfigured: Boolean
        get() = baseUrl.isNotBlank() && model.isNotBlank()
}

/**
 * Endpoint 规则：强制 HTTPS，只有 debug 构建允许本机明文地址。
 *
 * 这里不引入网络库，规则同时被设置页与 LLM 客户端复用。
 */
object AiEndpointRules {

    private val LOCAL_HOSTS = setOf("localhost", "127.0.0.1", "::1", "10.0.2.2")

    /**
     * 校验并返回可用的 chat completions 地址；非法时返回原因。
     *
     * 允许用户填写 `https://host/v1` 或完整的 `https://host/v1/chat/completions`。
     */
    fun resolveChatCompletionsUrl(baseUrl: String, allowInsecure: Boolean): Result<String> {
        val trimmed = baseUrl.trim()
        if (trimmed.isEmpty()) return Result.failure(IllegalArgumentException("Endpoint 不能为空"))
        val uri = runCatching { URI(trimmed) }.getOrNull()
            ?: return Result.failure(IllegalArgumentException("Endpoint 格式不正确"))
        val scheme = uri.scheme?.lowercase().orEmpty()
        val host = uri.host?.lowercase().orEmpty()
        if (host.isBlank()) {
            return Result.failure(IllegalArgumentException("Endpoint 缺少主机名"))
        }
        when (scheme) {
            "https" -> Unit
            "http" -> if (!allowInsecure || host !in LOCAL_HOSTS) {
                return Result.failure(IllegalArgumentException("Endpoint 必须使用 HTTPS"))
            }

            else -> return Result.failure(IllegalArgumentException("Endpoint 只支持 HTTPS"))
        }
        if (uri.userInfo != null || uri.query != null || uri.fragment != null) {
            return Result.failure(IllegalArgumentException("Endpoint 不能包含账号、查询参数或片段"))
        }
        val path = uri.path.orEmpty().trimEnd('/')
        val resolved = if (path.endsWith("/chat/completions")) {
            "$scheme://${uri.authority}$path"
        } else {
            "$scheme://${uri.authority}$path/chat/completions"
        }
        return Result.success(resolved)
    }

    fun validate(baseUrl: String, allowInsecure: Boolean): String? =
        resolveChatCompletionsUrl(baseUrl, allowInsecure).exceptionOrNull()?.message
}

/**
 * AI 设置持久化：总开关、Endpoint 与模型名。
 *
 * 默认关闭；升级不改变用户已有选择。API Key 由 [AiSecretStore] 单独保存。
 */
class AiSettingsStore(
    private val preferences: SharedPreferences,
    val allowInsecure: Boolean = false,
) {
    private val _state = MutableStateFlow(read())
    val state: StateFlow<AiSettings> = _state.asStateFlow()

    fun current(): AiSettings = _state.value

    fun setEnabled(enabled: Boolean) {
        preferences.edit { putBoolean(KEY_ENABLED, enabled) }
        _state.value = _state.value.copy(enabled = enabled)
    }

    /** 保存配置；Endpoint 非法时返回错误原因且不写入。 */
    fun save(baseUrl: String, model: String): String? {
        val error = AiEndpointRules.validate(baseUrl, allowInsecure)
        if (error != null) return error
        if (model.isBlank()) return "模型名不能为空"
        preferences.edit {
            putString(KEY_BASE_URL, baseUrl.trim())
            putString(KEY_MODEL, model.trim())
        }
        _state.value = _state.value.copy(baseUrl = baseUrl.trim(), model = model.trim())
        return null
    }

    private fun read(): AiSettings = AiSettings(
        enabled = preferences.getBoolean(KEY_ENABLED, false),
        baseUrl = preferences.getString(KEY_BASE_URL, null).orEmpty(),
        model = preferences.getString(KEY_MODEL, null).orEmpty(),
    )

    private companion object {
        const val KEY_ENABLED = "ai_enabled"
        const val KEY_BASE_URL = "ai_base_url"
        const val KEY_MODEL = "ai_model"
    }
}
