package com.lifehub.app.host.focus

import android.app.Activity
import android.app.ActivityManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.view.WindowManager
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * 宿主通用专注防打扰守卫。
 *
 * 封装 Android 原生勿扰模式（DND）与原生屏幕固定（startLockTask）：
 * - 开启强制专注：自动切至勿扰（保留闹钟/计时响铃）并尝试锁定当前任务窗口；
 * - 退出专注或销毁页面：自动释放屏幕固定并恢复进入前的勿扰状态。
 */
object HostFocusGuard {

    @Serializable
    data class FocusStatus(
        val dndGranted: Boolean,
        val dndActive: Boolean,
        val lockTaskActive: Boolean,
        val strictModeEnabled: Boolean,
    )

    private const val PREFS_NAME = "lifehub_focus_guard"
    private const val KEY_PREV_FILTER = "prev_interruption_filter"
    private const val FILTER_NONE = -1

    private val json = Json { encodeDefaults = true }

    @Volatile
    private var previousInterruptionFilter: Int? = null

    @Volatile
    private var strictModeEnabled: Boolean = false

    @Volatile
    private var keepScreenOnApplied: Boolean = false

    /** 应用冷启动时兜底恢复上次因进程被杀而未还原的勿扰状态。 */
    fun recoverDndIfNeeded(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val saved = prefs.getInt(KEY_PREV_FILTER, FILTER_NONE)
        if (saved == FILTER_NONE) return
        val nm = context.getSystemService(NotificationManager::class.java)
        if (nm != null && nm.isNotificationPolicyAccessGranted) {
            runCatching { nm.setInterruptionFilter(saved) }
        }
        prefs.edit().remove(KEY_PREV_FILTER).apply()
        previousInterruptionFilter = null
    }

    fun getStatus(context: Context): FocusStatus {
        val nm = context.getSystemService(NotificationManager::class.java)
        val am = context.getSystemService(ActivityManager::class.java)
        val granted = nm?.isNotificationPolicyAccessGranted == true
        val dndActive = granted && nm?.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL
        val lockTaskActive = runCatching {
            am?.lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE
        }.getOrDefault(false)
        return FocusStatus(
            dndGranted = granted,
            dndActive = dndActive,
            lockTaskActive = lockTaskActive,
            strictModeEnabled = strictModeEnabled,
        )
    }

    fun getStatusJson(context: Context): String =
        runCatching { json.encodeToString(getStatus(context)) }.getOrDefault("{}")

    fun requestDndPermission(activity: Activity) {
        runCatching {
            val intent = Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            activity.startActivity(intent)
        }
    }

    fun setStrictMode(activity: Activity, enabled: Boolean): FocusStatus {
        val nm = activity.getSystemService(NotificationManager::class.java)
        val prefs = activity.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (enabled) {
            strictModeEnabled = true
            if (nm != null && nm.isNotificationPolicyAccessGranted) {
                if (previousInterruptionFilter == null) {
                    val prev = nm.currentInterruptionFilter
                    previousInterruptionFilter = prev
                    prefs.edit().putInt(KEY_PREV_FILTER, prev).apply()
                }
                runCatching {
                    nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALARMS)
                }
            }
            runCatching { activity.startLockTask() }
        } else {
            strictModeEnabled = false
            runCatching { activity.stopLockTask() }
            val prev = previousInterruptionFilter
                ?: prefs.getInt(KEY_PREV_FILTER, FILTER_NONE).takeIf { it != FILTER_NONE }
            if (prev != null && nm != null && nm.isNotificationPolicyAccessGranted) {
                runCatching { nm.setInterruptionFilter(prev) }
            }
            previousInterruptionFilter = null
            prefs.edit().remove(KEY_PREV_FILTER).apply()
        }
        return getStatus(activity)
    }

    fun setKeepScreenOn(activity: Activity, enabled: Boolean) {
        if (enabled) {
            keepScreenOnApplied = true
            activity.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            keepScreenOnApplied = false
            activity.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    fun releaseOnExit(activity: Activity?) {
        if (activity == null) return
        if (keepScreenOnApplied) {
            setKeepScreenOn(activity, false)
        }
        if (strictModeEnabled) {
            setStrictMode(activity, false)
        }
    }
}
