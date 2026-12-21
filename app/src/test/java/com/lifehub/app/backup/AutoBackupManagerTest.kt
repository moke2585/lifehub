package com.lifehub.app.backup

import android.app.Application
import com.lifehub.app.FakePluginStorage
import com.lifehub.app.testDescriptor
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** 自动本地备份：内部密钥加密落盘、定期策略、保留份数、恢复与损坏检测。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class AutoBackupManagerTest {

    private val app: Application = RuntimeEnvironment.getApplication()
    private val descriptor = testDescriptor(pluginId = "com.lifehub.plugin.hello")
    private val storage = FakePluginStorage().apply {
        insert("notes", """{"text":"hi"}""", "n1")
    }

    @Before
    fun cleanDirectory() {
        File(app.filesDir, "auto_backups").deleteRecursively()
    }

    private fun backupManager() = PluginBackupManager(
        pluginProvider = { listOf(descriptor) },
        storageProvider = { storage },
        appVersion = "1.0.0",
        hostVersionCode = 1,
    )

    private fun autoManager(now: () -> Long, manager: PluginBackupManager = backupManager()) =
        AutoBackupManager(
            context = app,
            backupManager = manager,
            now = now,
            intervalMs = 24L * 60 * 60 * 1000,
            maxBackups = 3,
        )

    @Test
    fun createsEncryptedBackupAndRestoresThroughPreview() {
        val manager = backupManager()
        val auto = autoManager(now = { 1_000_000L }, manager = manager)

        val info = auto.createBackup()

        assertNotNull(info)
        val raw = File(app.filesDir, "auto_backups/${info!!.id}.bak").readBytes()
        // 落盘内容不是明文 ZIP（应用内部密钥加密）。
        assertTrue(!BackupCrypto.isEncrypted(raw))
        assertTrue(raw.isNotEmpty())

        storage.clear()
        val preview = auto.preview(info.id)
        assertEquals(1, preview.archive.plugins.size)
        manager.apply(preview)
        assertEquals("""{"text":"hi"}""", storage.get("notes", "n1")?.payload)
    }

    @Test
    fun backupIfDueHonorsIntervalAndKeepsLatestThree() {
        var clock = 1_000_000L
        val auto = autoManager(now = { clock })

        assertNotNull(auto.backupIfDue())
        clock += 60_000L
        assertNull(auto.backupIfDue())

        clock += 24L * 60 * 60 * 1000
        assertNotNull(auto.backupIfDue())
        clock += 24L * 60 * 60 * 1000
        assertNotNull(auto.backupIfDue())
        clock += 24L * 60 * 60 * 1000
        assertNotNull(auto.backupIfDue())

        val backups = auto.listAutoBackups()
        assertEquals(3, backups.size)
        assertTrue(backups[0].createdAt > backups[1].createdAt)
        assertTrue(backups[1].createdAt > backups[2].createdAt)
    }

    @Test
    fun corruptedBackupFileIsRejected() {
        val auto = autoManager(now = { 1_000_000L })
        val info = auto.createBackup()!!
        File(app.filesDir, "auto_backups/${info.id}.bak").writeBytes(byteArrayOf(1, 2, 3, 4))

        val error = runCatching { auto.preview(info.id) }.exceptionOrNull()

        assertTrue(error is BackupException)
    }
}
