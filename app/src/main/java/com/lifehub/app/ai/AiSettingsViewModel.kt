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

data class AiSettingsUiState(
    val enabled: Boolean = false,
    val baseUrl: String = "",
    val model: String = "",
    val hasApiKey: Boolean = false,
    val allowInsecure: Boolean = false,
    val groups: List<AiPluginAiGroup> = emptyList(),
    val auditCount: Int = 0,
)

/**
 * AI 设置页状态：模型配置、密钥存在与否、插件工具授权与审计清理。
 *
 * 这里从不读取或展示 API Key 明文，只暴露「是否已保存」。
 */
class AiSettingsViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as LifeHubApplication
    private val settings = app.aiSettings
    private val secrets = app.aiSecretStore
    private val grants = app.aiToolGrants

    private val _state = MutableStateFlow(AiSettingsUiState())
    val state: StateFlow<AiSettingsUiState> = _state.asStateFlow()

    init {
        refresh()
        viewModelScope.launch {
            settings.state.collect { value ->
                _state.value = _state.value.copy(
                    enabled = value.enabled,
                    baseUrl = value.baseUrl,
                    model = value.model,
                )
            }
        }
    }

    fun refresh() {
        val value = settings.current()
        _state.value = _state.value.copy(
            enabled = value.enabled,
            baseUrl = value.baseUrl,
            model = value.model,
            hasApiKey = !secrets.apiKey().isNullOrBlank(),
            allowInsecure = settings.allowInsecure,
            groups = buildGroups(),
            auditCount = app.aiAuditStore.events.value.size,
        )
    }

    fun setEnabled(enabled: Boolean) {
        settings.setEnabled(enabled)
    }

    /** 返回错误原因；成功返回 null。 */
    fun saveEndpointAndModel(baseUrl: String, model: String): String? {
        val error = settings.save(baseUrl, model)
        if (error == null) {
            _state.value = _state.value.copy(
                baseUrl = baseUrl.trim(),
                model = model.trim(),
            )
        }
        return error
    }

    fun saveApiKey(value: String?) {
        secrets.saveApiKey(value)
        _state.value = _state.value.copy(hasApiKey = !value.isNullOrBlank())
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
    }

    fun clearAudit() {
        app.aiAuditStore.clear()
        _state.value = _state.value.copy(auditCount = 0)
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
