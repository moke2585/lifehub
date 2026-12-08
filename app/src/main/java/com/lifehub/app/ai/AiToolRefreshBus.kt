package com.lifehub.app.ai

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

data class AiToolRefresh(
    val pluginId: String,
    val sourceIds: List<String>,
)

/**
 * 写工具成功后的页面/Widget 刷新信号。
 *
 * 当前只提供宿主内部总线；聊天 UI、主页小组件与已打开页面在后续阶段订阅。
 */
class AiToolRefreshBus {
    private val _events = MutableSharedFlow<AiToolRefresh>(extraBufferCapacity = 16)
    val events: SharedFlow<AiToolRefresh> = _events.asSharedFlow()

    fun publish(pluginId: String, sourceIds: List<String>) {
        if (sourceIds.isNotEmpty()) {
            _events.tryEmit(AiToolRefresh(pluginId, sourceIds))
        }
    }
}
