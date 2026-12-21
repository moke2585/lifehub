package com.lifehub.app.host

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import com.lifehub.pluginapi.HostNotificationRequest
import com.lifehub.pluginapi.PluginHostProtocol
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** 通知可用性判断与发送前校验：Android 13 权限、渠道创建与发送成功。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class HostNotificationSenderTest {

    private val app: Application = RuntimeEnvironment.getApplication()

    private fun payload(
        title: String = "提醒",
        body: String = "内容",
        notificationId: Int? = 7,
    ): String = PluginHostProtocol.json.encodeToString(
        HostNotificationRequest(title = title, body = body, notificationId = notificationId),
    )

    @Test
    fun reportsMissingPermissionBeforeGrant() {
        assertEquals(
            NotificationAvailability.PERMISSION_MISSING,
            HostNotificationSender.availability(app),
        )
        val error = runCatching {
            HostNotificationSender.send(app, "com.test.plugin", payload())
        }.exceptionOrNull()
        assertTrue(error is HostApiException)
        assertTrue(error?.message.orEmpty().contains("通知权限"))
    }

    @Test
    fun sendsNotificationWhenPermissionGranted() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

        assertEquals(NotificationAvailability.AVAILABLE, HostNotificationSender.availability(app))
        val result = HostNotificationSender.send(app, "com.test.plugin", payload())
        assertEquals(7, result.notificationId)

        val manager = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        assertNotNull(manager.getNotificationChannel(HostNotificationSender.CHANNEL_ID))
        assertEquals(1, shadowOf(manager).size())

        // 点通知打开宿主时带着发起提醒的插件 id，宿主据此直达对应插件。
        val notification = shadowOf(manager).getNotification("com.test.plugin", 7)
        assertNotNull(notification)
        val savedIntent = shadowOf(notification!!.contentIntent).savedIntent
        assertEquals(
            "com.test.plugin",
            savedIntent.getStringExtra(HostNotificationSender.EXTRA_OPEN_PLUGIN_ID),
        )
    }
}
