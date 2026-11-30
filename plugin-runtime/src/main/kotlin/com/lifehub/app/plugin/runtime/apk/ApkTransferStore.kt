package com.lifehub.app.plugin.runtime.apk

import com.lifehub.pluginapi.PluginApkProtocol
import com.lifehub.pluginapi.PluginApkTransfer
import java.io.File
import java.io.RandomAccessFile
import java.util.UUID

/**
 * APK 插件 provider 侧的大响应分片存储。
 *
 * 响应不超过 [PluginApkProtocol.MAX_PAYLOAD_BYTES] 时直接内联；超过时写入
 * 插件 cache 目录，返回传输 ID 与校验信息，宿主再通过 `chunk` 方法按块拉取。
 * 该层不依赖 Android API，由 provider 负责把 [ApkTransferResponse] 转成 Bundle。
 */
class ApkTransferStore(private val directory: File) {

    init {
        directory.mkdirs()
    }

    fun respond(json: String): ApkTransferResponse {
        val bytes = json.toByteArray(Charsets.UTF_8)
        if (bytes.size <= PluginApkProtocol.MAX_PAYLOAD_BYTES) {
            return ApkTransferResponse(inlineJson = json)
        }
        if (bytes.size > PluginApkProtocol.MAX_TRANSFER_BYTES) {
            return ApkTransferResponse(
                error = "响应 ${bytes.size} 字节超过分片传输上限",
            )
        }
        val id = UUID.randomUUID().toString()
        File(directory, "$id.json").writeBytes(bytes)
        cleanup()
        return ApkTransferResponse(
            transferId = id,
            chunks = PluginApkTransfer.chunkCount(bytes.size),
            totalBytes = bytes.size,
            sha256 = PluginApkTransfer.sha256Hex(bytes),
        )
    }

    fun readChunk(id: String, index: Int): ByteArray? {
        val file = fileFor(id) ?: return null
        val total = file.length().coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val length = PluginApkTransfer.chunkLength(index, total)
        if (length <= 0) return null
        return runCatching {
            RandomAccessFile(file, "r").use { access ->
                access.seek(PluginApkTransfer.chunkOffset(index).toLong())
                val bytes = ByteArray(length)
                access.readFully(bytes)
                bytes
            }
        }.getOrNull()
    }

    fun done(id: String) {
        fileFor(id)?.delete()
    }

    fun cleanup(now: Long = System.currentTimeMillis()) {
        directory.listFiles()?.forEach { file ->
            if (now - file.lastModified() > TRANSFER_TTL_MILLIS) {
                file.delete()
            }
        }
    }

    private fun fileFor(id: String): File? {
        if (!ID_PATTERN.matches(id)) return null
        return File(directory, "$id.json").takeIf { it.isFile }
    }

    private companion object {
        const val TRANSFER_TTL_MILLIS = 60 * 60 * 1000L
        val ID_PATTERN = Regex("^[0-9a-fA-F-]{36}$")
    }
}

/** 分片存储的处理结果：内联 JSON、传输信息或错误。 */
data class ApkTransferResponse(
    val inlineJson: String? = null,
    val transferId: String? = null,
    val chunks: Int = 0,
    val totalBytes: Int = 0,
    val sha256: String = "",
    val error: String? = null,
)
