package com.lifehub.pluginapi

import java.security.MessageDigest

/**
 * APK 插件大响应分片的纯计算规则，provider 与宿主共用。
 *
 * 分片按固定 [PluginApkProtocol.CHUNK_BYTES] 切分；宿主按顺序拼接后
 * 校验总长度与 SHA-256，避免 Binder 截断或数据损坏被静默接受。
 */
object PluginApkTransfer {

    fun chunkCount(totalBytes: Int): Int =
        if (totalBytes <= 0) 0 else (totalBytes + PluginApkProtocol.CHUNK_BYTES - 1) /
            PluginApkProtocol.CHUNK_BYTES

    fun chunkOffset(index: Int): Int = index * PluginApkProtocol.CHUNK_BYTES

    fun chunkLength(index: Int, totalBytes: Int): Int =
        (totalBytes - chunkOffset(index))
            .coerceAtMost(PluginApkProtocol.CHUNK_BYTES)
            .coerceAtLeast(0)

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString(separator = "") { byte -> "%02x".format(byte) }

    /**
     * 按顺序拼接分片并校验长度与哈希。任何不一致都会抛出异常。
     */
    fun assemble(
        totalBytes: Int,
        expectedSha256: String,
        chunks: List<ByteArray>,
    ): ByteArray {
        require(totalBytes in 1..PluginApkProtocol.MAX_TRANSFER_BYTES) {
            "分片总长度不合法：$totalBytes"
        }
        require(chunks.size == chunkCount(totalBytes)) {
            "分片数量不匹配：${chunks.size} != ${chunkCount(totalBytes)}"
        }
        val output = ByteArray(totalBytes)
        var offset = 0
        chunks.forEachIndexed { index, chunk ->
            val expected = chunkLength(index, totalBytes)
            require(chunk.size == expected) {
                "分片 $index 长度不合法：${chunk.size} != $expected"
            }
            chunk.copyInto(output, destinationOffset = offset)
            offset += chunk.size
        }
        require(sha256Hex(output) == expectedSha256.lowercase()) {
            "分片 SHA-256 校验失败"
        }
        return output
    }
}
