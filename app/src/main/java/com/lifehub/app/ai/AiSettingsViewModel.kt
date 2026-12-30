package com.lifehub.app.ai

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.lifehub.app.LifeHubApplication
import com.lifehub.app.plugin.PluginRegistryState
import com.lifehub.pluginapi.PluginAiToolRiskLevels
import com.lifehub.pluginapi.PluginStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class AiToolGrantRow(
    val name: String,
    val description: String,
    val riskLevel: String,
    val granted: Boolean,
)

data class AiPluginAiGroup(
    val pluginId: String,
    val displayName: String,
    val enabled: Boolean,
    val tools: List<AiToolGrantRow>,
)

/** 设置页的一行供应商档案；[hasApiKey] 只表示是否已保存，不回显明文。 */
data class AiProfileRow(
    val profile: AiProviderProfile,
    val active: Boolean,
    val hasApiKey: Boolean,
)

data class AiSettingsUiState(
    val enabled: Boolean = false,
    val rows: List<AiProfileRow> = emptyList(),
    val allowInsecure: Boolean = false,
    val groups: List<AiPluginAiGroup> = emptyList(),
    val auditCount: Int = 0,
    /** 正在刷新模型列表的档案 ID。 */
    val refreshingProfileId: String? = null,
)

/**
 * AI 设置页状态：供应商档案、密钥存在与否、插件工具授权与审计清理。
 *
 * 这里从不读取或展示 API Key 明文，只暴露「是否已保存」。
 */
class AiSettingsViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as LifeHubApplication
    private val settings = app.aiSettings
    private val secrets = app.aiSecretStore
    private val grants = app.aiToolGrants
    private val modelCatalog = app.aiModelCatalog

    private val _state = MutableStateFlow(AiSettingsUiState())
    val state: StateFlow<AiSettingsUiState> = _state.asStateFlow()

    init {
        refresh()
        viewModelScope.launch { settings.state.collect { refreshSettings() } }
        viewModelScope.launch { settings.profiles.collect { refreshSettings() } }
        viewModelScope.launch { settings.activeProfileId.collect { refreshSettings() } }
    }

    fun refresh() {
        _state.value = _state.value.copy(
            allowInsecure = settings.allowInsecure,
            groups = buildGroups(),
            auditCount = app.aiAuditStore.events.value.size,
        )
        refreshSettings()
    }

    fun setEnabled(enabled: Boolean) {
        settings.setEnabled(enabled)
    }

    /** 新增或更新档案；返回错误原因，成功返回 null。 */
    fun saveProfile(profile: AiProviderProfile): String? = settings.saveProfile(profile)

    fun deleteProfile(id: String): String? {
        val error = settings.deleteProfile(id)
        if (error == null) {
            secrets.saveApiKey(id, null)
            refreshSettings()
        }
        return error
    }

    fun setActiveProfile(id: String): String? = settings.setActiveProfile(id)

    fun saveApiKey(profileId: String, value: String?) {
        secrets.saveApiKey(profileId, value)
        refreshSettings()
    }

    fun hasApiKey(profileId: String): Boolean = !secrets.apiKey(profileId).isNullOrBlank()

    /**
     * 刷新档案的可用模型列表。
     *
     * [draftApiKey] 用于编辑弹窗里尚未保存的 Key；结果会写入已保存档案的缓存，
     * 失败时通过 [onResult] 返回脱敏原因。
     */
    fun refreshModels(
        profile: AiProviderProfile,
        draftApiKey: String?,
        onResult: (models: List<String>, error: String?) -> Unit,
    ) {
        if (_state.value.refreshingProfileId != null) return
        _state.value = _state.value.copy(refreshingProfileId = profile.id)
        viewModelScope.launch {
            val key = draftApiKey?.takeIf { it.isNotBlank() } ?: secrets.apiKey(profile.id)
            val result = modelCatalog.fetch(profile, key)
            val models = result.getOrNull().orEmpty()
            val error = result.exceptionOrNull()?.message
            if (error == null) settings.cacheModels(profile.id, models)
            _state.value = _state.value.copy(refreshingProfileId = null)
            onResult(models, error)
        }
    }

    fun setPluginAiEnabled(pluginId: String, enabled: Boolean) {
        grants.setPluginEnabled(pluginId, enabled)
        _state.value = _state.value.copy(groups = buildGroups())
    }

    fun setToolGranted(pluginId: String, toolName: String, granted: Boolean) {
        grants.setToolGranted(pluginId, toolName, granted)
        _state.value = _state.value.copy(groups = buildGroups())
    }

    fun clearConversation() {
        app.aiConversationEngine.clear()
        app.aiConfirmationStore.clear()
        app.aiConversationStore.clear()
    }

    fun clearAudit() {
        app.aiAuditStore.clear()
        _state.value = _state.value.copy(auditCount = 0)
    }

    private fun refreshSettings() {
        val activeId = settings.activeProfileId.value
        _state.value = _state.value.copy(
            enabled = settings.current().enabled,
            allowInsecure = settings.allowInsecure,
            rows = settings.profiles.value.map { profile ->
                AiProfileRow(
                    profile = profile,
                    active = profile.id == activeId,
                    hasApiKey = !secrets.apiKey(profile.id).isNullOrBlank(),
                )
            },
        )
    }

    private fun buildGroups(): List<AiPluginAiGroup> {
        val plugins = (app.pluginRegistry.state.value as? PluginRegistryState.Ready)
            ?.plugins
            .orEmpty()
            .filter { it.status == PluginStatus.ENABLED && it.manifest != null }
        return plugins.mapNotNull { descriptor ->
            val tools = descriptor.manifest?.aiTools.orEmpty()
            if (tools.isEmpty()) return@mapNotNull null
            val grantedTools = grants.grantedToolNames(descriptor.pluginId)
            AiPluginAiGroup(
                pluginId = descriptor.pluginId,
                displayName = descriptor.displayName,
                enabled = grants.isPluginEnabled(descriptor.pluginId),
                tools = tools.map { tool ->
                    AiToolGrantRow(
                        name = tool.name,
                        description = tool.description,
                        riskLevel = tool.riskLevel,
                        granted = tool.riskLevel == PluginAiToolRiskLevels.READ_ONLY ||
                            tool.name in grantedTools,
                    )
                },
            )
        }.sortedBy { it.displayName }
    }
}
