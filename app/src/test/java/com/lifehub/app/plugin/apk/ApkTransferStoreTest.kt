package com.lifehub.app.plugin.apk

import com.lifehub.app.plugin.runtime.apk.ApkTransferStore
import com.lifehub.pluginapi.PluginApkTransfer
import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ApkTransferStoreTest {

    private val directory: File = Files.createTempDirectory("apk-transfer-test").toFile()

    @After
    fun tearDown() {
        directory.deleteRecursively()
    }

    @Test
    fun `小响应直接内联`() {
        val store = ApkTransferStore(directory)
        val response = store.respond("{\"ok\":true}")
        assertEquals("{\"ok\":true}", response.inlineJson)
        assertNull(response.transferId)
    }

    @Test
    fun `大响应写入分片并按块读回`() {
        val store = ApkTransferStore(directory)
        val json = "x".repeat(700_000)

        val response = store.respond(json)

        assertNotNull(response.transferId)
        assertEquals(3, response.chunks)
        assertEquals(json.length, response.totalBytes)
        val chunks = (0 until response.chunks).map { index ->
            requireNotNull(store.readChunk(requireNotNull(response.transferId), index))
        }
        val assembled = PluginApkTransfer.assemble(
            totalBytes = response.totalBytes,
            expectedSha256 = response.sha256,
            chunks = chunks,
        )
        assertEquals(json, String(assembled, Charsets.UTF_8))
    }

    @Test
    fun `完成传输后分片不可再读`() {
        val store = ApkTransferStore(directory)
        val response = store.respond("y".repeat(600_000))
        val id = requireNotNull(response.transferId)

        assertNotNull(store.readChunk(id, 0))
        store.done(id)

        assertNull(store.readChunk(id, 0))
    }

    @Test
    fun `清理过期传输文件`() {
        val store = ApkTransferStore(directory)
        val response = store.respond("z".repeat(600_000))
        val id = requireNotNull(response.transferId)
        val file = File(directory, "$id.json")
        assertTrue(file.isFile)

        store.cleanup(now = System.currentTimeMillis() + 2 * 60 * 60 * 1000L)

        assertTrue(!file.exists())
    }
}
