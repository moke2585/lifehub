package com.lifehub.app.ai

import android.content.SharedPreferences
import androidx.core.content.edit
import java.net.URI
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** 当前生效的模型配置快照；API Key 不在此结构中，单独加密保存。 */
data class AiSettings(
    val enabled: Boolean = false,
    val profileId: String = "",
    val profileName: String = "",
    val baseUrl: String = "",
    val model: String = "",
    val wireFormat: AiWireFormat = AiWireFormat.OPENAI_CHAT,
) {
    val isConfigured: Boolean
        get() = baseUrl.isNotBlank() && model.isNotBlank()
}

/**
 * Endpoint 规则：强制 HTTPS，只有 debug 构建允许本机明文地址。
 *
 * 这里不引入网络库，规则同时被设置页、模型列表刷新与三种协议的 LLM 客户端复用。
 */
object AiEndpointRules {

    private val LOCAL_HOSTS = setOf("localhost", "127.0.0.1", "::1", "10.0.2.2")
    private val GEMINI_MODEL_PATTERN = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$")

    /** OpenAI 兼容的 chat completions 地址。 */
    fun resolveChatCompletionsUrl(baseUrl: String, allowInsecure: Boolean): Result<String> =
        resolve(baseUrl, allowInsecure) { scheme, authority, path ->
            "$scheme://$authority${path.withSuffix("chat/completions")}"
        }

    /** Anthropic Messages 地址。 */
    fun resolveAnthropicMessagesUrl(baseUrl: String, allowInsecure: Boolean): Result<String> =
        resolve(baseUrl, allowInsecure) { scheme, authority, path ->
            "$scheme://$authority${path.withSuffix("messages")}"
        }

    /** Gemini generateContent 地址；模型名会进入路径，因此单独做严格校验。 */
    fun resolveGeminiGenerateContentUrl(
        baseUrl: String,
        model: String,
        allowInsecure: Boolean,
    ): Result<String> {
        val name = model.trim().removePrefix("models/")
        if (!GEMINI_MODEL_PATTERN.matches(name)) {
            return Result.failure(IllegalArgumentException("模型名不合法"))
        }
        return resolve(baseUrl, allowInsecure) { scheme, authority, path ->
            "$scheme://$authority$path/models/$name:generateContent"
        }
    }

    /** Gemini 流式地址；模型名同样进入路径，复用同一套严格校验。 */
    fun resolveGeminiStreamUrl(
        baseUrl: String,
        model: String,
        allowInsecure: Boolean,
    ): Result<String> {
        val name = model.trim().removePrefix("models/")
        if (!GEMINI_MODEL_PATTERN.matches(name)) {
            return Result.failure(IllegalArgumentException("模型名不合法"))
        }
        return resolve(baseUrl, allowInsecure) { scheme, authority, path ->
            "$scheme://$authority$path/models/$name:streamGenerateContent?alt=sse"
        }
    }

    /** 模型列表地址，三种协议都是 `{base}/models`。 */
    fun resolveModelsUrl(baseUrl: String, allowInsecure: Boolean): Result<String> =
        resolve(baseUrl, allowInsecure) { scheme, authority, path ->
            "$scheme://$authority${path.withSuffix("models")}"
        }

    fun validate(baseUrl: String, allowInsecure: Boolean): String? =
        resolveChatCompletionsUrl(baseUrl, allowInsecure).exceptionOrNull()?.message

    /** 按档案协议校验 Endpoint 与模型名；非法时返回原因。 */
    fun validateProfile(profile: AiProviderProfile, allowInsecure: Boolean): String? {
        val resolved = when (profile.wireFormat) {
            AiWireFormat.OPENAI_CHAT ->
                resolveChatCompletionsUrl(profile.baseUrl, allowInsecure)

            AiWireFormat.ANTHROPIC_MESSAGES ->
                resolveAnthropicMessagesUrl(profile.baseUrl, allowInsecure)

            AiWireFormat.GEMINI ->
                resolveGeminiGenerateContentUrl(profile.baseUrl, profile.model, allowInsecure)
        }
        return resolved.exceptionOrNull()?.message
    }

    /** 本机端点允许不携带 API Key。 */
    fun isLocalHost(baseUrl: String): Boolean {
        val host = runCatching { URI(baseUrl.trim()).host?.lowercase() }.getOrNull()
        return host != null && host in LOCAL_HOSTS
    }

    private fun String.withSuffix(suffix: String): String =
        if (endsWith("/$suffix")) this else "$this/$suffix"

    private fun resolve(
        baseUrl: String,
        allowInsecure: Boolean,
        build: (scheme: String, authority: String, path: String) -> String,
    ): Result<String> {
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
        return Result.success(build(scheme, uri.authority, path))
    }
}

/** 设置存储的最小抽象，让存储逻辑可以在纯 JVM 单测中验证。 */
interface AiPreferences {
    fun getString(key: String): String?
    fun putString(key: String, value: String?)
    fun getBoolean(key: String, defaultValue: Boolean): Boolean
    fun putBoolean(key: String, value: Boolean)
}

class SharedPreferencesAiPreferences(
    private val preferences: SharedPreferences,
) : AiPreferences {

    override fun getString(key: String): String? = preferences.getString(key, null)

    override fun putString(key: String, value: String?) {
        preferences.edit {
            if (value == null) remove(key) else putString(key, value)
        }
    }

    override fun getBoolean(key: String, defaultValue: Boolean): Boolean =
        preferences.getBoolean(key, defaultValue)

    override fun putBoolean(key: String, value: Boolean) {
        preferences.edit { putBoolean(key, value) }
    }
}

/** 档案列表的 JSON 编解码；解析失败或条目非法时丢弃该条目，不影响其它档案。 */
internal object AiProfileCodec {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encode(profiles: List<AiProviderProfile>): String = json.encodeToString(profiles)

    fun decode(raw: String?): List<AiProviderProfile> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<AiProviderProfile>>(raw) }
            .getOrElse { emptyList() }
            .filter { AiProfileRules.validateId(it.id) == null }
            .distinctBy { it.id }
    }
}

/**
 * AI 设置持久化：总开关、供应商档案列表与当前生效档案。
 *
 * 默认关闭；升级不改变用户已有选择。旧版单配置在首次读取时迁移为默认档案，
 * API Key 由 [AiSecretStore] 按档案 ID 单独保存。
 */
class AiSettingsStore(
    private val preferences: AiPreferences,
    val allowInsecure: Boolean = false,
) {

    private val _profiles = MutableStateFlow(loadProfiles())
    val profiles: StateFlow<List<AiProviderProfile>> = _profiles.asStateFlow()

    private val _activeProfileId = MutableStateFlow(loadActiveProfileId())
    val activeProfileId: StateFlow<String> = _activeProfileId.asStateFlow()

    private val _state = MutableStateFlow(snapshot())
    val state: StateFlow<AiSettings> = _state.asStateFlow()

    fun current(): AiSettings = _state.value

    fun profile(id: String): AiProviderProfile? = _profiles.value.firstOrNull { it.id == id }

    fun activeProfile(): AiProviderProfile? = profile(_activeProfileId.value)

    fun setEnabled(enabled: Boolean) {
        preferences.putBoolean(KEY_ENABLED, enabled)
        _state.value = _state.value.copy(enabled = enabled)
    }

    /** 新增或更新档案；非法时返回原因且不写入。 */
    fun saveProfile(profile: AiProviderProfile): String? {
        val normalized = profile.copy(
            name = profile.name.trim(),
            baseUrl = profile.baseUrl.trim(),
            model = profile.model.trim(),
            models = profile.models
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .distinct()
                .take(AiProfileRules.MAX_MODELS),
        )
        AiProfileRules.validateId(normalized.id)?.let { return it }
        AiProfileRules.validateName(normalized.name)?.let { return it }
        AiProfileRules.validateModel(normalized.model)?.let { return it }
        AiEndpointRules.validateProfile(normalized, allowInsecure)?.let { return it }

        val current = _profiles.value
        val exists = current.any { it.id == normalized.id }
        if (!exists && current.size >= AiProfileRules.MAX_PROFILES) {
            return "最多保存 ${AiProfileRules.MAX_PROFILES} 个服务"
        }
        val updated = if (exists) {
            current.map { if (it.id == normalized.id) normalized else it }
        } else {
            current + normalized
        }
        persistProfiles(updated)
        if (!exists && activeProfile() == null) {
            persistActiveProfileId(normalized.id)
        }
        return null
    }

    /** 删除档案；正在使用且仍有其它档案时需先切换。 */
    fun deleteProfile(id: String): String? {
        val current = _profiles.value
        if (current.none { it.id == id }) return "配置不存在"
        if (_activeProfileId.value == id && current.size > 1) {
            return "请先切换到其它服务再删除"
        }
        persistProfiles(current.filterNot { it.id == id })
        if (_activeProfileId.value == id) {
            persistActiveProfileId("")
        }
        return null
    }

    /** 切换当前生效档案。 */
    fun setActiveProfile(id: String): String? {
        if (profile(id) == null) return "配置不存在"
        persistActiveProfileId(id)
        return null
    }

    /** 缓存刷新得到的模型列表，仅用于设置页选择。 */
    fun cacheModels(id: String, models: List<String>) {
        val current = _profiles.value
        if (current.none { it.id == id }) return
        persistProfiles(
            current.map { profile ->
                if (profile.id == id) {
                    profile.copy(
                        models = models
                            .map { it.trim() }
                            .filter { it.isNotBlank() }
                            .distinct()
                            .take(AiProfileRules.MAX_MODELS),
                    )
                } else {
                    profile
                }
            },
        )
    }

    private fun persistProfiles(profiles: List<AiProviderProfile>) {
        preferences.putString(KEY_PROFILES, AiProfileCodec.encode(profiles))
        _profiles.value = profiles
        refreshState()
    }

    private fun persistActiveProfileId(id: String) {
        preferences.putString(KEY_ACTIVE_PROFILE, id)
        _activeProfileId.value = id
        refreshState()
    }

    private fun refreshState() {
        _state.value = snapshot()
    }

    private fun snapshot(): AiSettings {
        val profile = activeProfile()
        return AiSettings(
            enabled = preferences.getBoolean(KEY_ENABLED, false),
            profileId = profile?.id.orEmpty(),
            profileName = profile?.name.orEmpty(),
            baseUrl = profile?.baseUrl.orEmpty(),
            model = profile?.model.orEmpty(),
            wireFormat = profile?.wireFormat ?: AiWireFormat.OPENAI_CHAT,
        )
    }

    private fun loadProfiles(): List<AiProviderProfile> {
        val stored = AiProfileCodec.decode(preferences.getString(KEY_PROFILES))
        if (stored.isNotEmpty()) return stored

        val legacyBaseUrl = preferences.getString(KEY_LEGACY_BASE_URL).orEmpty().trim()
        val legacyModel = preferences.getString(KEY_LEGACY_MODEL).orEmpty().trim()
        if (legacyBaseUrl.isBlank() && legacyModel.isBlank()) return emptyList()

        val preset = AiProviders.match(legacyBaseUrl)
        val migrated = AiProviderProfile(
            id = AI_LEGACY_PROFILE_ID,
            name = preset?.displayName ?: "默认配置",
            baseUrl = legacyBaseUrl,
            model = legacyModel,
            wireFormat = preset?.wireFormat ?: AiWireFormat.OPENAI_CHAT,
            presetId = preset?.id,
        )
        preferences.putString(KEY_PROFILES, AiProfileCodec.encode(listOf(migrated)))
        preferences.putString(KEY_ACTIVE_PROFILE, migrated.id)
        return listOf(migrated)
    }

    private fun loadActiveProfileId(): String {
        val stored = preferences.getString(KEY_ACTIVE_PROFILE).orEmpty()
        if (profile(stored) != null) return stored
        return _profiles.value.firstOrNull()?.id.orEmpty()
    }

    private companion object {
        const val KEY_ENABLED = "ai_enabled"
        const val KEY_PROFILES = "ai_profiles"
        const val KEY_ACTIVE_PROFILE = "ai_active_profile"
        const val KEY_LEGACY_BASE_URL = "ai_base_url"
        const val KEY_LEGACY_MODEL = "ai_model"
    }
}
