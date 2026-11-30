package com.lifehub.app.plugin.apk

import com.lifehub.pluginapi.PluginApkProtocol
import com.lifehub.pluginapi.PluginApkTransfer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginApkTransferTest {

    @Test
    fun `分片数量按固定块大小计算`() {
        assertEquals(0, PluginApkTransfer.chunkCount(0))
        assertEquals(1, PluginApkTransfer.chunkCount(1))
        assertEquals(1, PluginApkTransfer.chunkCount(PluginApkProtocol.CHUNK_BYTES))
        assertEquals(2, PluginApkTransfer.chunkCount(PluginApkProtocol.CHUNK_BYTES + 1))
    }

    @Test
    fun `分片拼接后与原始字节一致`() {
        val original = ByteArray(700_000) { index -> (index % 251).toByte() }
        val chunks = split(original)

        val assembled = PluginApkTransfer.assemble(
            totalBytes = original.size,
            expectedSha256 = PluginApkTransfer.sha256Hex(original),
            chunks = chunks,
        )

        assertArrayEquals(original, assembled)
    }

    @Test
    fun `分片长度不匹配时拒绝`() {
        val original = ByteArray(300_000) { 1 }
        val chunks = split(original).toMutableList()
        chunks[0] = chunks[0].copyOf(chunks[0].size - 1)

        val error = runCatching {
            PluginApkTransfer.assemble(
                totalBytes = original.size,
                expectedSha256 = PluginApkTransfer.sha256Hex(original),
                chunks = chunks,
            )
        }.exceptionOrNull()

        assertTrue(error is IllegalArgumentException)
    }

    @Test
    fun `哈希不匹配时拒绝`() {
        val original = ByteArray(300_000) { 1 }
        val error = runCatching {
            PluginApkTransfer.assemble(
                totalBytes = original.size,
                expectedSha256 = PluginApkTransfer.sha256Hex(ByteArray(original.size)),
                chunks = split(original),
            )
        }.exceptionOrNull()

        assertTrue(error is IllegalArgumentException)
    }

    @Test
    fun `超过传输上限时拒绝`() {
        val error = runCatching {
            PluginApkTransfer.assemble(
                totalBytes = PluginApkProtocol.MAX_TRANSFER_BYTES + 1,
                expectedSha256 = "0",
                chunks = emptyList(),
            )
        }.exceptionOrNull()

        assertTrue(error is IllegalArgumentException)
    }

    @Test
    fun `协议兼容 v1 与 v2`() {
        assertTrue(PluginApkProtocol.isCompatible(1))
        assertTrue(PluginApkProtocol.isCompatible(2))
        assertFalse(PluginApkProtocol.isCompatible(0))
        assertFalse(PluginApkProtocol.isCompatible(3))
    }

    private fun split(bytes: ByteArray): List<ByteArray> =
        (0 until PluginApkTransfer.chunkCount(bytes.size)).map { index ->
            val offset = PluginApkTransfer.chunkOffset(index)
            val length = PluginApkTransfer.chunkLength(index, bytes.size)
            bytes.copyOfRange(offset, offset + length)
        }
}
