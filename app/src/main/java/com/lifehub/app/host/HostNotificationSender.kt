package com.lifehub.app.host

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.lifehub.app.MainActivity
import com.lifehub.app.R
import com.lifehub.pluginapi.HostNotificationRequest
import com.lifehub.pluginapi.HostNotificationResult
import com.lifehub.pluginapi.PluginHostProtocol
import kotlinx.serialization.decodeFromString

/** 把插件请求转换成宿主通知；通知权限与渠道由宿主统一管理。 */
internal object HostNotificationSender {

    private const val CHANNEL_ID = "plugin_notifications"

    fun send(
        context: Context,
        pluginId: String,
        payload: String?,
    ): HostNotificationResult {
        val request = runCatching {
            PluginHostProtocol.json.decodeFromString<HostNotificationRequest>(payload ?: "")
        }.getOrNull() ?: throw HostApiException("通知请求格式不正确")

        val title = request.title.trim()
        val body = request.body.trim()
        if (title.isEmpty()) throw HostApiException("通知标题不能为空")
        if (title.length > PluginHostProtocol.MAX_TITLE_LENGTH) {
            throw HostApiException("通知标题超过 ${PluginHostProtocol.MAX_TITLE_LENGTH} 字")
        }
        if (body.length > PluginHostProtocol.MAX_BODY_LENGTH) {
            throw HostApiException("通知正文超过 ${PluginHostProtocol.MAX_BODY_LENGTH} 字")
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            throw HostApiException("未获得通知权限，请在系统设置中允许 LifeHub 发送通知")
        }
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) {
            throw HostApiException("通知已被系统关闭，请先在系统设置中开启 LifeHub 通知")
        }

        ensureChannel(context)
        val notificationId = request.notificationId
            ?: (pluginId.hashCode() and Int.MAX_VALUE)
        val openApp = PendingIntent.getActivity(
            context,
            pluginId.hashCode(),
            Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setContentIntent(openApp)
            .build()
        NotificationManagerCompat.from(context).notify(pluginId, notificationId, notification)
        return HostNotificationResult(notificationId)
    }

    private fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.notification_channel_plugins),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = context.getString(R.string.notification_channel_plugins_description)
            },
        )
    }
}
