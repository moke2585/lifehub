package com.lifehub.app.ai

import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.lifehub.aiharness.AiChatMessage
import com.lifehub.aiharness.LlmImage
import com.lifehub.aiharness.PluginToolRisk
import com.lifehub.app.LifeHubApplication
import com.lifehub.app.R
import com.lifehub.app.plugin.PluginRegistryState
import com.lifehub.pluginapi.PluginStatus
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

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
    /** 最后一条用户轮次可重新生成/编辑重发（无待确认、未执行过写操作）。 */
    val canRegenerate: Boolean = false,
    /** 可编辑的最后一条用户消息原文。 */
    val lastUserText: String? = null,
    /** 输入框中已选好、待发送的图片。 */
    val attachments: List<LlmImage> = emptyList(),
    /** 正在读取并压缩选中的图片。 */
    val attaching: Boolean = false,
    /** 附件读取失败或数量超限提示；界面展示后调用 clearAttachmentError 清除。 */
    val attachmentError: String? = null,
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
    private val conversationStore = SharedPreferencesAiConversationStore(
        application.getSharedPreferences("lifehub_ai_conversation", Context.MODE_PRIVATE),
    )

    private val _state = MutableStateFlow(AiAssistantUiState())
    val state: StateFlow<AiAssistantUiState> = _state.asStateFlow()

    /** 引擎与 provider 调用都不可并发，这里保证同一时间只有一次操作。 */
    private val mutex = Mutex()

    /** 「停止生成」信号：传输层在两次读取之间轮询，引擎据此丢弃未完成的工具调用。 */
    private val stopFlag = AtomicBoolean(false)

    // 节流刷新统一在主线程执行：engine.messages 只在主线程读取，避免与引擎写消息并发。
    private val mainHandler = Handler(Looper.getMainLooper())
    private var lastRefreshAt: Long = 0L
    private var refreshScheduled: Boolean = false
    private val pendingRefresh = Runnable {
        refreshScheduled = false
        lastRefreshAt = SystemClock.uptimeMillis()
        refreshFromEngine()
    }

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
        restoreStoredConversation()
        restoreStoredConfirmation()
        refreshFromEngine()
    }

    /** 重新进入聊天页时同步宿主会话与工具列表。 */
    fun refreshAll() {
        viewModelScope.launch {
            restoreStoredConversation()
            restoreStoredConfirmation()
            refreshRegistry()
            refreshChips()
            refreshFromEngine()
        }
    }

    fun send(text: String, images: List<LlmImage> = emptyList()) {
        val trimmed = text.trim()
        val current = _state.value
        if (current.busy || current.attaching) return
        if (trimmed.isEmpty() && images.isEmpty()) return
        if (images.size > LlmImage.MAX_IMAGES_PER_MESSAGE) return
        val pending = images.toList()
        _state.value = current.copy(attachments = emptyList(), attachmentError = null)
        runOp { onUpdate, stopped -> engine.send(trimmed, onUpdate, stopped, pending) }
    }

    /** 读取相册/文件选择器返回的图片：后台压缩为 JPEG Base64，受每条消息上限约束。 */
    fun attachImages(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val current = _state.value
        if (current.busy || current.attaching) return
        val remaining = (LlmImage.MAX_IMAGES_PER_MESSAGE - current.attachments.size).coerceAtLeast(0)
        if (remaining <= 0) {
            _state.value = current.copy(
                attachmentError = app.getString(
                    R.string.ai_image_too_many,
                    LlmImage.MAX_IMAGES_PER_MESSAGE,
                ),
            )
            return
        }
        _state.value = current.copy(attaching = true, attachmentError = null)
        viewModelScope.launch {
            val results = withContext(Dispatchers.IO) {
                uris.map { uri -> AiImageLoader.load(app, uri) }
            }
            val loaded = results.mapNotNull { it.getOrNull() }
            val failed = results.count { it.isFailure }
            val accepted = loaded.take(remaining)
            val error = when {
                failed > 0 -> app.getString(R.string.ai_image_load_failed)
                loaded.size > remaining -> app.getString(
                    R.string.ai_image_too_many,
                    LlmImage.MAX_IMAGES_PER_MESSAGE,
                )

                else -> null
            }
            val latest = _state.value
            _state.value = latest.copy(
                attaching = false,
                attachments = (latest.attachments + accepted)
                    .take(LlmImage.MAX_IMAGES_PER_MESSAGE),
                attachmentError = error,
            )
        }
    }

    fun removeAttachment(index: Int) {
        val current = _state.value.attachments
        if (index !in current.indices) return
        _state.value = _state.value.copy(attachments = current.filterIndexed { i, _ -> i != index })
    }

    fun clearAttachmentError() {
        if (_state.value.attachmentError != null) {
            _state.value = _state.value.copy(attachmentError = null)
        }
    }

    fun confirm(confirmationId: String) {
        if (!settings.current().enabled) return
        runOp { onUpdate, stopped -> engine.confirm(confirmationId, onUpdate, stopped) }
    }

    fun cancel(confirmationId: String) {
        runOp { onUpdate, stopped -> engine.cancel(confirmationId, onUpdate, stopped) }
    }

    /** 重新生成最后一条用户消息的回复。 */
    fun regenerate() {
        runOp { onUpdate, stopped -> engine.regenerate(null, onUpdate, stopped) }
    }

    /** 编辑最后一条用户消息并重新发送。 */
    fun editLastUserAndRegenerate(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        runOp { onUpdate, stopped -> engine.regenerate(trimmed, onUpdate, stopped) }
    }

    /** 清空当前会话及本地持久化记录。 */
    fun clearConversation() {
        if (_state.value.busy || _state.value.attaching) return
        mainHandler.removeCallbacks(pendingRefresh)
        refreshScheduled = false
        engine.clear()
        conversationStore.clear()
        syncConfirmationStore()
        refreshFromEngine()
        refreshConfirmationAvailability()
        _state.value = _state.value.copy(attachments = emptyList(), attachmentError = null)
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
                lastRefreshAt = 0L
                _state.value = _state.value.copy(busy = true, stopping = false)
                try {
                    refreshChips()
                    block({ throttledRefresh() }, { stopFlag.get() })
                } finally {
                    stopFlag.set(false)
                    mainHandler.removeCallbacks(pendingRefresh)
                    refreshScheduled = false
                    refreshFromEngine()
                    refreshConfirmationAvailability()
                    syncConfirmationStore()
                    syncConversationStore()
                    _state.value = _state.value.copy(busy = false, stopping = false)
                }
            }
        }
    }

    /**
     * 流式增量刷新：增量回调来自 IO 线程，统一切回主线程按 [REFRESH_INTERVAL_MS] 节流同步，
     * 尾部再由 runOp 的 finally 补一次，避免丢最后一帧或与引擎并发读写消息列表。
     */
    private fun throttledRefresh() {
        mainHandler.post {
            val now = SystemClock.uptimeMillis()
            val elapsed = now - lastRefreshAt
            if (elapsed >= REFRESH_INTERVAL_MS) {
                mainHandler.removeCallbacks(pendingRefresh)
                refreshScheduled = false
                lastRefreshAt = now
                refreshFromEngine()
            } else if (!refreshScheduled) {
                refreshScheduled = true
                mainHandler.postDelayed(pendingRefresh, REFRESH_INTERVAL_MS - elapsed)
            }
        }
    }

    private fun refreshFromEngine() {
        val messages = engine.messages
        val pending = engine.pendingConfirmation
        val lastUserIndex = messages.indexOfLast { it is AiChatMessage.User }
        val lastUserText = (messages.getOrNull(lastUserIndex) as? AiChatMessage.User)?.text
        val hasReply = lastUserIndex >= 0 && lastUserIndex < messages.lastIndex &&
            messages.last() is AiChatMessage.Assistant
        val wroteData = lastUserIndex >= 0 &&
            messages.subList(lastUserIndex + 1, messages.size).any { item ->
                item is AiChatMessage.ToolStatus && item.errorCode == null &&
                    (item.riskLevel == PluginToolRisk.MUTATE ||
                        item.riskLevel == PluginToolRisk.DESTRUCTIVE)
            }
        val regenerable = pending == null && hasReply && !wroteData
        _state.value = _state.value.copy(
            messages = messages,
            pendingConfirmationId = pending?.confirmationId,
            streaming = engine.streaming,
            canRegenerate = regenerable,
            lastUserText = lastUserText?.takeIf { regenerable },
        )
    }

    /** 进程重建后从本地恢复历史会话；引擎已有会话时不覆盖。 */
    private fun restoreStoredConversation() {
        if (engine.messages.isNotEmpty()) return
        val snapshot = conversationStore.read() ?: return
        engine.restoreSnapshot(snapshot)
    }

    private fun syncConversationStore() {
        val snapshot = engine.exportSnapshot()
        if (snapshot.messages.isEmpty() && snapshot.llmMessages.isEmpty()) {
            conversationStore.clear()
        } else {
            conversationStore.write(snapshot)
        }
    }

    /** 进程重建后，把持久化的确认卡片恢复到新的会话引擎。 */
    private fun restoreStoredConfirmation() {
        if (engine.pendingConfirmation != null) {
            syncConfirmationStore()
            return
        }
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

    override fun onCleared() {
        mainHandler.removeCallbacksAndMessages(null)
        super.onCleared()
    }

    private companion object {
        const val REFRESH_INTERVAL_MS = 50L
    }
}
