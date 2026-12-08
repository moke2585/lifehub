package com.lifehub.app.ai

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.lifehub.aiharness.AiChatMessage
import com.lifehub.aiharness.PluginToolRisk
import com.lifehub.app.LifeHubApplication
import com.lifehub.app.plugin.PluginRegistryState
import com.lifehub.pluginapi.PluginStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** 空状态 Chip：只来自当前已授权的工具。 */
data class AiToolChip(
    val pluginId: String,
    val pluginName: String,
    val toolName: String,
    val description: String,
    val riskLevel: PluginToolRisk,
)

data class AiAssistantUiState(
    val enabled: Boolean = false,
    val configured: Boolean = false,
    val busy: Boolean = false,
    val messages: List<AiChatMessage> = emptyList(),
    val chips: List<AiToolChip> = emptyList(),
    val pendingConfirmationId: String? = null,
    /** 待确认操作对应插件仍启用、未隔离且工具仍声明。 */
    val confirmationEnabled: Boolean = false,
    val pluginNames: Map<String, String> = emptyMap(),
    val openablePluginIds: Set<String> = emptySet(),
)

/**
 * 聊天页状态。会话引擎由宿主单例持有，ViewModel 只负责串行调度与暴露 UI 状态。
 */
class AiAssistantViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as LifeHubApplication
    private val engine = app.aiConversationEngine
    private val executor = app.aiToolExecutor
    private val settings = app.aiSettings
    private val confirmationStore = app.aiConfirmationStore

    private val _state = MutableStateFlow(AiAssistantUiState())
    val state: StateFlow<AiAssistantUiState> = _state.asStateFlow()

    /** 引擎与 provider 调用都不可并发，这里保证同一时间只有一次操作。 */
    private val mutex = Mutex()

    init {
        viewModelScope.launch {
            settings.state.collect { value ->
                _state.value = _state.value.copy(
                    enabled = value.enabled,
                    configured = value.isConfigured,
                )
                refreshConfirmationAvailability()
            }
        }
        viewModelScope.launch {
            app.pluginRegistry.state.collect {
                refreshRegistry()
                refreshConfirmationAvailability()
            }
        }
        restoreStoredConfirmation()
    }

    /** 重新进入聊天页时同步宿主会话与工具列表。 */
    fun refreshAll() {
        viewModelScope.launch {
            restoreStoredConfirmation()
            refreshRegistry()
            refreshChips()
            refreshFromEngine()
        }
    }

    fun send(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        runOp { engine.send(trimmed) }
    }

    fun confirm(confirmationId: String) {
        if (!settings.current().enabled) return
        runOp { engine.confirm(confirmationId) }
    }

    fun cancel(confirmationId: String) {
        runOp { engine.cancel(confirmationId) }
    }

    private fun runOp(block: suspend () -> Unit) {
        if (_state.value.busy) return
        viewModelScope.launch {
            mutex.withLock {
                if (_state.value.busy) return@withLock
                _state.value = _state.value.copy(busy = true)
                try {
                    refreshChips()
                    block()
                } finally {
                    refreshFromEngine()
                    refreshConfirmationAvailability()
                    syncConfirmationStore()
                    _state.value = _state.value.copy(busy = false)
                }
            }
        }
    }

    private fun refreshFromEngine() {
        _state.value = _state.value.copy(
            messages = engine.messages,
            pendingConfirmationId = engine.pendingConfirmation?.confirmationId,
        )
    }

    /** 进程重建后，把持久化的确认卡片恢复到新的会话引擎。 */
    private fun restoreStoredConfirmation() {
        if (engine.pendingConfirmation != null) {
            syncConfirmationStore()
            return
        }
        if (engine.messages.isNotEmpty()) return
        val stored = confirmationStore.read() ?: return
        val risk = runCatching { PluginToolRisk.valueOf(stored.riskLevel) }.getOrNull()
        if (risk == null) {
            confirmationStore.clear()
            return
        }
        val restored = engine.restoreConfirmation(
            confirmationId = stored.confirmationId,
            toolCallId = stored.toolCallId,
            pluginId = stored.pluginId,
            toolName = stored.toolName,
            modelName = stored.modelName,
            riskLevel = risk,
            argumentsJson = stored.argumentsJson,
            requestId = stored.requestId,
        )
        if (restored) {
            refreshFromEngine()
            refreshConfirmationAvailability()
        } else {
            confirmationStore.clear()
        }
    }

    private fun syncConfirmationStore() {
        val pending = engine.pendingConfirmation
        if (pending == null) {
            confirmationStore.clear()
            return
        }
        // 同一张卡片的 TTL 从首次持久化开始计算，重复同步不延长有效期。
        val existing = confirmationStore.read()
        val createdAt = existing
            ?.takeIf { it.confirmationId == pending.confirmationId }
            ?.createdAt
            ?: System.currentTimeMillis()
        confirmationStore.write(
            StoredAiConfirmation(
                confirmationId = pending.confirmationId,
                toolCallId = pending.toolCallId,
                pluginId = pending.pluginId,
                toolName = pending.toolName,
                modelName = pending.modelName,
                riskLevel = pending.riskLevel.name,
                argumentsJson = pending.argumentsJson,
                requestId = pending.requestId,
                createdAt = createdAt,
            ),
        )
    }

    private fun refreshConfirmationAvailability() {
        val pending = engine.pendingConfirmation
        val enabled = pending != null && canRun(pending)
        _state.value = _state.value.copy(confirmationEnabled = enabled)
    }

    private fun canRun(pending: AiChatMessage.ConfirmationRequest): Boolean {
        if (!settings.current().enabled) return false
        val descriptor = app.pluginRegistry.plugin(pending.pluginId) ?: return false
        if (descriptor.status != PluginStatus.ENABLED) return false
        if (app.pluginHealthMonitor.isQuarantined(pending.pluginId)) return false
        return descriptor.manifest?.aiTools?.any { it.name == pending.toolName } == true
    }

    private suspend fun refreshChips() {
        val tools = runCatching { executor.authorizedTools() }.getOrDefault(emptyList())
        val names = pluginNames()
        _state.value = _state.value.copy(
            chips = tools.map { tool ->
                AiToolChip(
                    pluginId = tool.pluginId,
                    pluginName = names[tool.pluginId] ?: tool.pluginId,
                    toolName = tool.toolName,
                    description = tool.description,
                    riskLevel = tool.riskLevel,
                )
            },
        )
    }

    private fun refreshRegistry() {
        val plugins = (app.pluginRegistry.state.value as? PluginRegistryState.Ready)
            ?.plugins
            .orEmpty()
        _state.value = _state.value.copy(
            pluginNames = plugins.associate { it.pluginId to it.displayName },
            openablePluginIds = plugins.filter { it.isOpenable }.map { it.pluginId }.toSet(),
        )
    }

    private fun pluginNames(): Map<String, String> =
        (app.pluginRegistry.state.value as? PluginRegistryState.Ready)
            ?.plugins
            ?.associate { it.pluginId to it.displayName }
            .orEmpty()
}
