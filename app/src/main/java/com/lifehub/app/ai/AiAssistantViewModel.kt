package com.lifehub.app.ai

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.lifehub.aiharness.AiChatMessage
import com.lifehub.aiharness.PluginToolRisk
import com.lifehub.app.LifeHubApplication
import com.lifehub.app.plugin.PluginRegistryState
import com.lifehub.pluginapi.PluginStatus
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.delay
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
    /** 已请求停止生成，等待本轮收尾。 */
    val stopping: Boolean = false,
    /** 引擎正在流式生成，末条助手消息是尚未收尾的草稿。 */
    val streaming: Boolean = false,
    val messages: List<AiChatMessage> = emptyList(),
    val chips: List<AiToolChip> = emptyList(),
    val pendingConfirmationId: String? = null,
    /** 待确认操作对应插件仍启用、未隔离且工具仍声明。 */
    val confirmationEnabled: Boolean = false,
    val pluginNames: Map<String, String> = emptyMap(),
    val openablePluginIds: Set<String> = emptySet(),
    /** 当前生效的「服务商 · 模型」，用于顶栏副标题。 */
    val profileLabel: String = "",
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

    /** 「停止生成」信号：传输层在两次读取之间轮询，引擎据此丢弃未完成的工具调用。 */
    private val stopFlag = AtomicBoolean(false)

    @Volatile private var lastRefreshAt: Long = 0
    @Volatile private var refreshPending: Boolean = false

    init {
        viewModelScope.launch {
            settings.state.collect { value ->
                _state.value = _state.value.copy(
                    enabled = value.enabled,
                    configured = value.isConfigured,
                    profileLabel = if (value.profileName.isNotBlank() && value.model.isNotBlank()) {
                        "${value.profileName} · ${value.model}"
                    } else {
                        ""
                    },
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
        runOp { onUpdate, stopped -> engine.send(trimmed, onUpdate, stopped) }
    }

    fun confirm(confirmationId: String) {
        if (!settings.current().enabled) return
        runOp { onUpdate, stopped -> engine.confirm(confirmationId, onUpdate, stopped) }
    }

    fun cancel(confirmationId: String) {
        runOp { onUpdate, stopped -> engine.cancel(confirmationId, onUpdate, stopped) }
    }

    /** 停止生成：保留已输出文本，未完成的工具调用由引擎丢弃。 */
    fun stop() {
        if (!_state.value.busy || _state.value.stopping) return
        stopFlag.set(true)
        _state.value = _state.value.copy(stopping = true)
    }

    private fun runOp(
        block: suspend (onUpdate: () -> Unit, stopped: () -> Boolean) -> Unit,
    ) {
        if (_state.value.busy) return
        viewModelScope.launch {
            mutex.withLock {
                if (_state.value.busy) return@withLock
                stopFlag.set(false)
                _state.value = _state.value.copy(busy = true, stopping = false)
                try {
                    refreshChips()
                    block({ throttledRefresh() }, { stopFlag.get() })
                } finally {
                    stopFlag.set(false)
                    refreshPending = false
                    refreshFromEngine()
                    refreshConfirmationAvailability()
                    syncConfirmationStore()
                    _state.value = _state.value.copy(busy = false, stopping = false)
                }
            }
        }
    }

    /** 流式增量刷新：最多每 [REFRESH_INTERVAL_MS] 同步一次，尾部再补一次避免丢最后一帧。 */
    private fun throttledRefresh() {
        val now = System.currentTimeMillis()
        if (now - lastRefreshAt >= REFRESH_INTERVAL_MS) {
            lastRefreshAt = now
            refreshPending = false
            refreshFromEngine()
            return
        }
        if (refreshPending) return
        refreshPending = true
        viewModelScope.launch {
            delay(REFRESH_INTERVAL_MS)
            if (refreshPending) {
                refreshPending = false
                lastRefreshAt = System.currentTimeMillis()
                refreshFromEngine()
            }
        }
    }

    private fun refreshFromEngine() {
        _state.value = _state.value.copy(
            messages = engine.messages,
            pendingConfirmationId = engine.pendingConfirmation?.confirmationId,
            streaming = engine.streaming,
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

    private companion object {
        const val REFRESH_INTERVAL_MS = 50L
    }
}
