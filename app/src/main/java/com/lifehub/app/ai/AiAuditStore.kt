package com.lifehub.app.ai

import com.lifehub.aiharness.AiAuditEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 进程内 AI 审计缓冲，只保留元数据（插件、工具、风险、耗时、错误码）。
 *
 * 不落盘、不包含参数或结果正文；用于设置页展示近期调用与「清空审计」。
 */
class AiAuditStore(private val capacity: Int = DEFAULT_CAPACITY) {

    private val _events = MutableStateFlow<List<AiAuditEvent>>(emptyList())
    val events: StateFlow<List<AiAuditEvent>> = _events.asStateFlow()

    @Synchronized
    fun record(event: AiAuditEvent) {
        _events.value = (listOf(event) + _events.value).take(capacity)
    }

    @Synchronized
    fun clear() {
        _events.value = emptyList()
    }

    private companion object {
        const val DEFAULT_CAPACITY = 200
    }
}
