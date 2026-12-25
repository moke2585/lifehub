package com.lifehub.pluginapi

/**
 * 首版支持的插件能力。manifest 中声明未知能力会被判定为不兼容。
 */
object PluginCapabilities {
    /** 触发宿主页面中的 action。 */
    const val UI_ACTION: String = "ui.action"

    /** 读写该插件自己的隔离数据。 */
    const val PRIVATE_STORAGE: String = "storage.private"

    /** 通过宿主调起系统相机拍摄照片；不直接授予相机权限。 */
    const val DEVICE_CAMERA: String = "device.camera"

    /** 通过宿主内置扫码页扫描二维码；不直接授予相机权限。 */
    const val DEVICE_SCAN: String = "device.scan"

    /** 通过宿主向通知栏发送通知。 */
    const val NOTIFICATION_SEND: String = "notification.send"

    /** 由宿主按插件声明的时间定时回调插件并发送通知；插件不常驻。 */
    const val NOTIFICATION_SCHEDULE: String = "notification.schedule"

    /** 通过宿主向系统日历写入事件。 */
    const val CALENDAR_WRITE: String = "calendar.write"

    /** 允许插件通过宿主创建或加入手机热点 / 局域网双人会话；插件不直接持有网络权限。 */
    const val NETWORK_LAN: String = "network.lan"

    val supported: Set<String> = setOf(
        UI_ACTION,
        PRIVATE_STORAGE,
        DEVICE_CAMERA,
        DEVICE_SCAN,
        NOTIFICATION_SEND,
        NOTIFICATION_SCHEDULE,
        CALENDAR_WRITE,
        NETWORK_LAN,
    )
}
