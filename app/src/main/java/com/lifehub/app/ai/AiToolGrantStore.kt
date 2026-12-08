package com.lifehub.app.ai

import android.content.SharedPreferences
import androidx.core.content.edit

/**
 * AI 工具授权，独立于插件 capability。
 *
 * 插件级开关只决定该插件是否进入 AI 工具列表；只读工具随插件级开关放行，
 * 写工具还需要按工具名单独授权。默认全部关闭。
 */
interface AiToolGrantStore {
    fun isPluginEnabled(pluginId: String): Boolean

    fun grantedToolNames(pluginId: String): Set<String>

    fun setPluginEnabled(pluginId: String, enabled: Boolean)

    fun setToolGranted(pluginId: String, toolName: String, granted: Boolean)

    fun revokeAll(pluginId: String)
}

class SharedPreferencesAiToolGrantStore(
    private val preferences: SharedPreferences,
) : AiToolGrantStore {

    override fun isPluginEnabled(pluginId: String): Boolean =
        preferences.getBoolean(pluginKey(pluginId), false)

    override fun grantedToolNames(pluginId: String): Set<String> =
        preferences.getStringSet(toolsKey(pluginId), emptySet())?.toSet().orEmpty()

    override fun setPluginEnabled(pluginId: String, enabled: Boolean) {
        preferences.edit { putBoolean(pluginKey(pluginId), enabled) }
    }

    override fun setToolGranted(pluginId: String, toolName: String, granted: Boolean) {
        val current = grantedToolNames(pluginId).toMutableSet()
        if (granted) {
            current += toolName
        } else {
            current -= toolName
        }
        preferences.edit { putStringSet(toolsKey(pluginId), current) }
    }

    override fun revokeAll(pluginId: String) {
        preferences.edit {
            remove(pluginKey(pluginId))
            remove(toolsKey(pluginId))
        }
    }

    private fun pluginKey(pluginId: String): String = "ai_plugin_enabled_$pluginId"

    private fun toolsKey(pluginId: String): String = "ai_tool_grants_$pluginId"
}
