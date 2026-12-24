package com.lifehub.app.host.lan

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.lifehub.app.LifeHubApplication
import com.lifehub.app.MainActivity
import com.lifehub.app.R
import com.lifehub.app.core.AppLog

/** Android 前台服务控制器；启动失败（后台限制、权限或 ROM 限制）以 Result 返回给会话状态。 */
internal class AndroidLanForegroundController(
    private val context: Context,
) : LanForegroundController {

    override fun start(): Result<Unit> = try {
        val intent = Intent(context, LanForegroundService::class.java)
            .setAction(LanForegroundService.ACTION_START)
        ContextCompat.startForegroundService(context, intent)
        Result.success(Unit)
    } catch (error: Exception) {
        Result.failure(
            IllegalStateException(error.message ?: error.javaClass.simpleName, error),
        )
    }

    override fun stop() {
        val intent = Intent(context, LanForegroundService::class.java)
        runCatching { context.stopService(intent) }
    }
}

/**
 * 局域网联机会话前台保活服务。
 *
 * 仅在存在活跃联机会话时由 [LanSessionManager] 启动；通知附带「断开连接」操作，
 * 点击后立即结束所有联机会话并停止服务。
 */
class LanForegroundService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_DISCONNECT) {
            (application as? LifeHubApplication)?.lanSessionManager?.stopAll(notifyPlugins = true)
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action != ACTION_START) {
            stopSelf()
            return START_NOT_STICKY
        }
        return try {
            ensureChannel()
            val notification = buildNotification()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            START_NOT_STICKY
        } catch (error: Exception) {
            AppLog.event(
                AppLog.Category.PLUGIN,
                "lan_foreground_start_failed error=${error.javaClass.simpleName}",
            )
            stopSelf()
            START_NOT_STICKY
        }
    }

    private fun ensureChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                getString(R.string.lan_notification_channel),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.lan_notification_channel_description)
                setShowBadge(false)
            },
        )
    }

    private fun buildNotification(): Notification {
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val disconnect = PendingIntent.getService(
            this,
            1,
            Intent(this, LanForegroundService::class.java).setAction(ACTION_DISCONNECT),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.lan_notification_title))
            .setContentText(getString(R.string.lan_notification_text))
            .setContentIntent(openApp)
            .addAction(
                0,
                getString(R.string.lan_notification_disconnect),
                disconnect,
            )
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    companion object {
        const val ACTION_START = "com.lifehub.app.action.LAN_START"
        const val ACTION_DISCONNECT = "com.lifehub.app.action.LAN_DISCONNECT"
        const val CHANNEL_ID = "lan_sessions"
        const val NOTIFICATION_ID = 0x1A2B
    }
}
