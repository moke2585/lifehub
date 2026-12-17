package com.lifehub.app.host.schedule

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.lifehub.app.capability.CapabilityDecision
import com.lifehub.app.capability.PluginCapabilityBroker
import com.lifehub.app.host.HostNotificationSender
import com.lifehub.app.plugin.PluginRegistry
import com.lifehub.app.plugin.apk.ApkPluginPackageSource
import com.lifehub.pluginapi.HostNotificationRequest
import com.lifehub.pluginapi.PluginApkProtocol
import com.lifehub.pluginapi.PluginCapabilities
import com.lifehub.pluginapi.PluginSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString

/**
 * 定时通知调度。
 *
 * 宿主只做三件事：按插件声明的 [PluginSchedule.nextRunAt] 排闹钟、到点回调插件
 * provider 的 `scheduledTask`、把插件返回的内容交给 [HostNotificationSender] 发送。
 * 插件进程不常驻，到点才被 `ContentResolver.call` 拉起。
 */
class PluginScheduleManager(
    private val context: Context,
    private val apkPluginSource: ApkPluginPackageSource,
    private val registry: PluginRegistry,
    private val capabilityBroker: PluginCapabilityBroker,
    private val scope: CoroutineScope,
    private val log: (String) -> Unit,
) {

    private val alarmManager: AlarmManager? = context.getSystemService(AlarmManager::class.java)

    /** 重新为所有已安装的 APK 插件排程；用于应用启动、开机与宿主更新后。 */
    fun syncAllAsync(onDone: () -> Unit = {}) {
        scope.launch {
            runCatching {
                registry.awaitReady()
                syncAll()
            }
                .onFailure { error -> log("plugin_schedule_sync_all_failed error=${error.message}") }
            onDone()
        }
    }

    /** 重新为单个插件排程；插件保存设置后通过 `scheduleSync` 触发。 */
    fun syncAsync(pluginId: String, onDone: () -> Unit = {}) {
        scope.launch {
            runCatching {
                registry.awaitReady()
                sync(pluginId)
            }
                .onFailure { error ->
                    log("plugin_schedule_sync_failed plugin=$pluginId error=${error.message}")
                }
            onDone()
        }
    }

    /** 闹钟到点：回调插件并发送通知，然后重新排下一次。 */
    fun fireAsync(pluginId: String, onDone: () -> Unit = {}) {
        scope.launch {
            runCatching {
                if (registry.awaitReady()) {
                    fire(pluginId)
                } else {
                    log("plugin_schedule_not_ready plugin=$pluginId")
                }
            }
                .onFailure { error ->
                    log("plugin_schedule_fire_failed plugin=$pluginId error=${error.message}")
                }
            onDone()
        }
    }

    private fun syncAll() {
        apkPluginSource.pluginIds().forEach { pluginId -> sync(pluginId) }
    }

    private fun sync(pluginId: String) {
        // 注册表尚未就绪时保留现有闹钟，到点时会重新校验并按需取消。
        val descriptor = registry.plugin(pluginId) ?: return
        if (descriptor.source != PluginSource.EXTERNAL_APK) {
            cancel(pluginId)
            return
        }
        if (!isAuthorized(pluginId)) {
            cancel(pluginId)
            return
        }
        val schedule = apkPluginSource.querySchedule(pluginId)
        if (schedule == null || !schedule.enabled || schedule.nextRunAt <= 0L) {
            cancel(pluginId)
            return
        }
        schedule(pluginId, schedule.nextRunAt)
    }

    private fun fire(pluginId: String) {
        // 注册表尚未就绪时仅记录日志，保留闹钟等待后续启动 / 同步恢复。
        if (registry.plugin(pluginId) == null) {
            log("plugin_schedule_not_ready plugin=$pluginId")
            return
        }
        // 到点时重新校验：插件可能已被停用或撤销能力。
        if (!isAuthorized(pluginId)) {
            cancel(pluginId)
            return
        }
        val firedAt = System.currentTimeMillis()
        val result = runCatching { apkPluginSource.runScheduledTask(pluginId, firedAt) }
            .onFailure { error ->
                log("plugin_schedule_task_failed plugin=$pluginId error=${error.message}")
            }
            .getOrNull()
        val notification = result?.notification
        if (notification == null) {
            log("plugin_schedule_task_skipped plugin=$pluginId")
        } else {
            val payload = PluginApkProtocol.json.encodeToString(
                HostNotificationRequest(
                    title = notification.title,
                    body = notification.body,
                    notificationId = notification.notificationId,
                ),
            )
            runCatching { HostNotificationSender.send(context, pluginId, payload) }
                .onSuccess { log("plugin_schedule_notified plugin=$pluginId") }
                .onFailure { error ->
                    log("plugin_schedule_notify_failed plugin=$pluginId error=${error.message}")
                }
        }
        sync(pluginId)
    }

    private fun isAuthorized(pluginId: String): Boolean {
        val descriptor = registry.plugin(pluginId) ?: return false
        if (descriptor.source != PluginSource.EXTERNAL_APK) return false
        return capabilityBroker.authorize(
            pluginId,
            PluginCapabilities.NOTIFICATION_SCHEDULE,
        ) is CapabilityDecision.Granted
    }

    private fun schedule(pluginId: String, triggerAt: Long) {
        val manager = alarmManager ?: return
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            pluginId.hashCode(),
            alarmIntent(pluginId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        // 插件给出的时间已经过去时不要立刻连发，交给下一个最小延迟。
        val trigger = maxOf(triggerAt, System.currentTimeMillis() + MIN_TRIGGER_DELAY_MS)
        val exact = canScheduleExact(manager)
        runCatching {
            if (exact) {
                manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, pendingIntent)
            } else {
                // 没有精确闹钟权限时退化为窗口闹钟，提醒可能延后但不会丢。
                manager.setWindow(AlarmManager.RTC_WAKEUP, trigger, INEXACT_WINDOW_MS, pendingIntent)
            }
        }.onFailure { error ->
            log("plugin_schedule_alarm_failed plugin=$pluginId error=${error.message}")
        }
        log("plugin_schedule_alarm_set plugin=$pluginId triggerAt=$trigger exact=$exact")
    }

    private fun cancel(pluginId: String) {
        val manager = alarmManager ?: return
        val existing = PendingIntent.getBroadcast(
            context,
            pluginId.hashCode(),
            alarmIntent(pluginId),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
        ) ?: return
        runCatching { manager.cancel(existing) }
        existing.cancel()
        log("plugin_schedule_alarm_cancelled plugin=$pluginId")
    }

    private fun alarmIntent(pluginId: String): Intent =
        Intent(context, PluginScheduleReceiver::class.java)
            .setAction(ACTION_SCHEDULE)
            .putExtra(PluginScheduleReceiver.EXTRA_PLUGIN_ID, pluginId)

    private fun canScheduleExact(manager: AlarmManager): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S || manager.canScheduleExactAlarms()

    private companion object {
        const val ACTION_SCHEDULE = "com.lifehub.app.action.PLUGIN_SCHEDULE"
        const val MIN_TRIGGER_DELAY_MS = 5_000L
        const val INEXACT_WINDOW_MS = 15 * 60 * 1000L
    }
}
