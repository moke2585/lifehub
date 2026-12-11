package com.lifehub.pluginapi

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * 宿主设备服务协议：插件 APK 通过宿主导出的 ContentProvider 调用摄像头、通知与日历。
 *
 * 调用方向与 [PluginApkProtocol] 相反：插件用 `ContentResolver.call` 调用宿主，
 * 宿主根据调用方包名找到已发现的插件，再校验 [PluginCapabilities] 声明与用户授权。
 */
object PluginHostProtocol {
    /** 当前协议版本。 */
    const val VERSION: Int = 1

    /**
     * 宿主 provider 的发现 action。
     *
     * 插件应在 `<queries>` 中声明该 action，再用
     * `PackageManager.queryIntentContentProviders` 取得实际 authority；
     * debug 宿主的 authority 带 `.debug` 后缀，因此不要写死。
     */
    const val ACTION_PROVIDER: String = "com.lifehub.host.apk.PROVIDER"

    const val METHOD_VERSION: String = "hostVersion"
    const val METHOD_NOTIFY: String = "notify"
    const val METHOD_INSERT_CALENDAR_EVENT: String = "insertCalendarEvent"
    const val METHOD_CAPTURE_PHOTO: String = "capturePhoto"

    /**
     * 插件设置变更后通知宿主重新排程。
     *
     * 宿主只异步重新查询插件的 [PluginSchedule]，不会在本次 Binder 调用里回调插件，
     * 避免跨进程互等；插件未实现或未声明 `notification.schedule` 时宿主直接拒绝。
     */
    const val METHOD_SCHEDULE_SYNC: String = "scheduleSync"

    /** Bundle 中的 JSON 字段名，与 [PluginApkProtocol] 保持一致。 */
    const val KEY_JSON: String = "json"
    const val KEY_OK: String = "ok"
    const val KEY_ERROR: String = "error"
    const val KEY_VERSION: String = "version"

    /** 摄像头拍摄回调：插件传入的 mutable [android.app.PendingIntent]。 */
    const val KEY_PENDING_INTENT: String = "pendingIntent"

    /** 拍摄结果回调 Bundle：结果码、图片 URI 与错误说明。 */
    const val EXTRA_RESULT_CODE: String = "resultCode"
    const val EXTRA_IMAGE_URI: String = "imageUri"
    const val EXTRA_ERROR: String = "error"

    const val MAX_TITLE_LENGTH: Int = 200
    const val MAX_BODY_LENGTH: Int = 2000
    const val MAX_CALENDAR_DESCRIPTION_LENGTH: Int = 4000
    const val MAX_LOCATION_LENGTH: Int = 500
    const val MAX_FILE_NAME_LENGTH: Int = 128

    val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun isCompatible(version: Int): Boolean = version == VERSION
}

@Serializable
data class HostNotificationRequest(
    val title: String,
    val body: String = "",
    /** 同一插件内的通知 ID；不传时由宿主按插件生成。 */
    val notificationId: Int? = null,
)

@Serializable
data class HostNotificationResult(
    val notificationId: Int,
)

@Serializable
data class HostCalendarEventRequest(
    val title: String,
    val description: String = "",
    val location: String = "",
    /** 事件开始时间（毫秒时间戳）。 */
    val startMillis: Long,
    /** 事件结束时间（毫秒时间戳），必须晚于开始时间。 */
    val endMillis: Long,
    /** 全天事件；宿主会按本地日期换算成 UTC 日期。 */
    val allDay: Boolean = false,
    /** 指定的日历账户 ID；不传时使用主日历。 */
    val calendarId: Long? = null,
)

@Serializable
data class HostCalendarEventResult(
    val eventId: Long,
    val uri: String,
)

/** 拍摄请求；结果通过 [PluginHostProtocol.KEY_PENDING_INTENT] 异步回传。 */
@Serializable
data class HostCameraCaptureRequest(
    val fileName: String? = null,
)

/** 拍摄请求已被宿主接受，结果稍后通过 PendingIntent 回传。 */
@Serializable
data class HostCameraCaptureResult(
    val accepted: Boolean,
)
