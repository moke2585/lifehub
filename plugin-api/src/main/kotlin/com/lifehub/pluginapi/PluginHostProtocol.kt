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
     * 查询宿主是否支持内置扫码页。
     *
     * 旧宿主没有该方法，会返回未知方法错误；插件据此在「扫码加入」等入口回退到手输或提示升级，
     * 不需要调用方先获得 `device.scan` 授权（真正扫码时宿主 UI 才会校验能力）。
     */
    const val METHOD_QR_SCAN_SUPPORTED: String = "qrScanSupported"

    /**
     * 宿主代插件发起系统分享。
     *
     * 插件进程没有可见 Activity，直接 `startActivity` 会被 Android 10+ 的后台启动限制拦截；
     * 插件把自己的文件通过 FileProvider 暴露为只读 URI，宿主复制到宿主 cache 后再调起分享面板。
     */
    const val METHOD_SHARE_FILE: String = "shareFile"

    /**
     * 插件设置变更后通知宿主重新排程。
     *
     * 宿主只异步重新查询插件的 [PluginSchedule]，不会在本次 Binder 调用里回调插件，
     * 避免跨进程互等；插件未实现或未声明 `notification.schedule` 时宿主直接拒绝。
     */
    const val METHOD_SCHEDULE_SYNC: String = "scheduleSync"

    /** 局域网双人联机：房主启动/停止服务、客户端加入/离开、统一收发与状态查询。 */
    const val METHOD_LAN_HOST_START: String = "lanHostStart"
    const val METHOD_LAN_HOST_STOP: String = "lanHostStop"
    const val METHOD_LAN_CLIENT_JOIN: String = "lanClientJoin"
    const val METHOD_LAN_CLIENT_LEAVE: String = "lanClientLeave"
    const val METHOD_LAN_SEND: String = "lanSend"
    const val METHOD_LAN_STATUS: String = "lanStatus"

    /** 单条联机消息（UTF-8）上限。 */
    const val MAX_LAN_MESSAGE_BYTES: Int = 64 * 1024

    /** 单个房主会话允许的最大并发客户端数。 */
    const val MAX_LAN_PEERS: Int = 4

    /** 房间名称最大字符数。 */
    const val MAX_LAN_ROOM_NAME_LENGTH: Int = 40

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

    /** 宿主代分享时单个文件的上限；超过时拒绝，避免占满 Binder 与缓存。 */
    const val MAX_SHARE_FILE_BYTES: Int = 8 * 1024 * 1024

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

/**
 * 代分享请求：插件提供自身 FileProvider 的只读 URI 与展示信息。
 *
 * [uri] 的 authority 必须是 `<调用方包名>.fileprovider`；宿主读取后转存到宿主 cache，
 * 再用宿主自己的 FileProvider 启动系统分享面板（后台进程直接 `startActivity` 会被系统拦截）。
 */
@Serializable
data class HostShareFileRequest(
    val uri: String,
    val mimeType: String = "application/octet-stream",
    /** 分享面板中显示的文件名；省略时由宿主按 URI 生成。 */
    val fileName: String? = null,
    val title: String = "分享文件",
    /** 可选附带文本，放入 `Intent.EXTRA_TEXT`。 */
    val text: String = "",
)

/** 代分享结果；`shared=true` 表示宿主已打开系统分享面板。 */
@Serializable
data class HostShareFileResult(
    val shared: Boolean,
)
