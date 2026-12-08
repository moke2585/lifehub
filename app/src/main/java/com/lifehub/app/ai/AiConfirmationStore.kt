package com.lifehub.app.ai

import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** 持久化的写操作确认卡片；不包含任何工具结果或对话正文。 */
@Serializable
data class StoredAiConfirmation(
    val confirmationId: String,
    val toolCallId: String,
    val pluginId: String,
    val toolName: String,
    val modelName: String,
    /** [com.lifehub.aiharness.PluginToolRisk] 的枚举名。 */
    val riskLevel: String,
    val argumentsJson: String,
    val requestId: String,
    val createdAt: Long,
)

interface AiConfirmationStore {
    fun read(): StoredAiConfirmation?
    fun write(value: StoredAiConfirmation)
    fun clear()
}

/**
 * 用 SharedPreferences 保存待确认写操作，进程被杀后仍能恢复确认卡片。
 *
 * 只保存确认所需字段；requestId 不变，重复确认由插件侧幂等收据兜底。
 */
class SharedPreferencesAiConfirmationStore(
    private val preferences: SharedPreferences,
    private val now: () -> Long = System::currentTimeMillis,
) : AiConfirmationStore {

    private val json = Json { ignoreUnknownKeys = true }

    override fun read(): StoredAiConfirmation? {
        val raw = preferences.getString(KEY_PENDING, null) ?: return null
        val stored = runCatching {
            json.decodeFromString<StoredAiConfirmation>(raw)
        }.getOrNull()
        if (stored == null || now() - stored.createdAt > TTL_MILLIS) {
            clear()
            return null
        }
        return stored
    }

    override fun write(value: StoredAiConfirmation) {
        preferences.edit { putString(KEY_PENDING, json.encodeToString(value)) }
    }

    override fun clear() {
        preferences.edit { remove(KEY_PENDING) }
    }

    private companion object {
        const val KEY_PENDING = "pending_confirmation"
        const val TTL_MILLIS = 24L * 60 * 60 * 1000
    }
}
