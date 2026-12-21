package com.lifehub.app.host

import android.app.Application
import android.content.Intent
import android.net.Uri
import com.lifehub.pluginapi.HostShareFileRequest
import com.lifehub.pluginapi.PluginHostProtocol
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** 代分享：来源校验、文件名/MIME 兜底与分享 Intent 构造。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HostShareLauncherTest {

    private val app: Application = RuntimeEnvironment.getApplication()

    private fun payload(request: HostShareFileRequest): String =
        PluginHostProtocol.json.encodeToString(request)

    @Test
    fun rejectsUriThatDoesNotBelongToCallerPlugin() {
        val uri = "content://com.other.plugin.fileprovider/exports/ledger.csv"
        val error = runCatching {
            HostShareLauncher.share(
                app,
                "com.lifehub.plugin.ledger",
                payload(HostShareFileRequest(uri = uri, mimeType = "text/csv")),
            )
        }.exceptionOrNull()
        assertTrue(error is HostApiException)
        assertTrue(error?.message.orEmpty().contains("只能分享插件自身的文件"))

        val malformed = runCatching { HostShareLauncher.share(app, "com.test.plugin", "{}") }
            .exceptionOrNull()
        assertTrue(malformed is HostApiException)
    }

    @Test
    fun sanitizesDisplayNameAndMimeType() {
        assertEquals("旅迹-足迹海报.png", HostShareLauncher.safeFileName("旅迹-足迹海报.png"))
        assertEquals("_evil_name_.csv", HostShareLauncher.safeFileName("../evil/name?.csv"))
        assertEquals("share.bin", HostShareLauncher.safeFileName("..."))
        assertEquals("text/csv", HostShareLauncher.safeMimeType("text/csv"))
        assertEquals("application/octet-stream", HostShareLauncher.safeMimeType("text/csv; evil"))
    }

    @Test
    fun buildsChooserWithSendIntentAndReadGrant() {
        val uri = Uri.parse("content://com.lifehub.app.debug.hostfiles/share/账单.csv")
        val chooser = HostShareLauncher.buildChooserIntent(
            sharedUri = uri,
            mimeType = "text/csv",
            title = "分享账单 CSV",
            text = "共 1 笔",
            fileName = "账单.csv",
        )

        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        assertEquals("分享账单 CSV", chooser.getCharSequenceExtra(Intent.EXTRA_TITLE)?.toString())
        assertTrue((chooser.flags and Intent.FLAG_ACTIVITY_NEW_TASK) != 0)
        val send = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
        assertNotNull(send)
        assertEquals(Intent.ACTION_SEND, send!!.action)
        assertEquals("text/csv", send.type)
        assertEquals("共 1 笔", send.getStringExtra(Intent.EXTRA_TEXT))
        assertEquals(uri, send.getParcelableExtra(Intent.EXTRA_STREAM))
        assertTrue((send.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)
        assertNotNull(send.clipData)
    }
}
