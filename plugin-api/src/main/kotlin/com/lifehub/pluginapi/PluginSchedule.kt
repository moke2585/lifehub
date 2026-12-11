package com.lifehub.pluginapi

import kotlinx.serialization.Serializable

/**
 * 插件声明的定时任务。
 *
 * 宿主只负责按 [nextRunAt] 排闹钟并在到点时回调插件；
 * 「要不要发、发什么」由插件在 [PluginScheduledTaskResult] 中决定。
 */
@Serializable
data class PluginSchedule(
    val enabled: Boolean = false,
    /** 下次触发时间（毫秒时间戳）；[enabled] 为 false 时忽略。 */
    val nextRunAt: Long = 0L,
)

/** 宿主到点回调插件的请求。 */
@Serializable
data class PluginScheduledTaskRequest(
    /** 宿主实际触发的时间（毫秒时间戳）。 */
    val firedAt: Long,
)

/** 插件在到点回调中返回的结果。 */
@Serializable
data class PluginScheduledTaskResult(
    /** 需要宿主发送的通知；为 null 表示本次不通知。 */
    val notification: PluginScheduledNotification? = null,
    /** 下次触发时间（毫秒时间戳）；0 表示不再调度。 */
    val nextRunAt: Long = 0L,
)

/** 定时任务要发送的通知内容；宿主统一做长度、权限与渠道校验。 */
@Serializable
data class PluginScheduledNotification(
    val title: String,
    val body: String = "",
    /** 同一插件内的通知 ID；不传时由宿主按插件生成。 */
    val notificationId: Int? = null,
)
