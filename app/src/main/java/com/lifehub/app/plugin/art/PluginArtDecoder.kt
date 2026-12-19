package com.lifehub.app.plugin.art

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.lifehub.pluginapi.PluginArtLimits

/** 美术资源解码抽象，便于单测替换真实 BitmapFactory。 */
interface PluginArtDecoding {
    fun decode(bytes: ByteArray, kind: PluginArtLimits.Kind, path: String): ImageBitmap?
}

/**
 * 两段式安全解码：
 *
 * 1. 纯 Kotlin 校验文件头（魔数、格式、声明的宽高），不分配像素内存；
 * 2. 通过后再按 ARGB_8888 解码，并复核实际解码尺寸；
 * 3. 任何异常（包括超大图导致的 OOM）都静默返回 null，由调用方回退。
 */
class PluginArtDecoder(
    private val decodeBitmap: (ByteArray, BitmapFactory.Options) -> Bitmap? = { bytes, options ->
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    },
) : PluginArtDecoding {

    override fun decode(bytes: ByteArray, kind: PluginArtLimits.Kind, path: String): ImageBitmap? {
        if (bytes.isEmpty() || bytes.size > PluginArtLimits.MAX_ASSET_BYTES) return null
        val header = PluginArtHeaderInspector.inspect(bytes, path) ?: return null
        if (!PluginArtLimits.withinBounds(kind, header.width, header.height)) return null

        val options = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inScaled = false
            inSampleSize = 1
        }
        val bitmap = runCatching { decodeBitmap(bytes, options) }.getOrNull() ?: return null
        if (!PluginArtLimits.withinBounds(kind, bitmap.width, bitmap.height)) {
            runCatching { bitmap.recycle() }
            return null
        }
        return runCatching { bitmap.asImageBitmap() }.getOrElse {
            runCatching { bitmap.recycle() }
            null
        }
    }
}

/**
 * 纯 Kotlin 文件头解析：只根据魔数与尺寸字段判断，绝不触发像素解码。
 *
 * 扩展名必须与实际格式一致（拒绝把 PNG 改成 .webp 等伪装）；
 * 截断、未知格式、非正尺寸一律返回 null。
 */
object PluginArtHeaderInspector {

    enum class Format {
        PNG,
        WEBP,
    }

    data class Header(
        val width: Int,
        val height: Int,
        val format: Format,
    )

    private val PNG_MAGIC = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
    )

    fun inspect(bytes: ByteArray, path: String): Header? = when {
        path.endsWith(".png") -> inspectPng(bytes)
        path.endsWith(".webp") -> inspectWebp(bytes)
        else -> null
    }

    private fun inspectPng(bytes: ByteArray): Header? {
        // 8 字节签名 + 4 字节块长度 + 4 字节 "IHDR" + 4 字节宽 + 4 字节高
        if (bytes.size < 24) return null
        for (index in PNG_MAGIC.indices) {
            if (bytes[index] != PNG_MAGIC[index]) return null
        }
        if (readIntBE(bytes, 8) != 13) return null
        if (!matches(bytes, 12, "IHDR")) return null
        val width = readIntBE(bytes, 16)
        val height = readIntBE(bytes, 20)
        if (width <= 0 || height <= 0) return null
        return Header(width, height, Format.PNG)
    }

    private fun inspectWebp(bytes: ByteArray): Header? {
        if (bytes.size < 20) return null
        if (!matches(bytes, 0, "RIFF") || !matches(bytes, 8, "WEBP")) return null
        val riffSize = readIntLE(bytes, 4).toLong() and 0xFFFFFFFFL
        if (riffSize < 12L || riffSize + 8L > bytes.size.toLong()) return null
        val header = when {
            matches(bytes, 12, "VP8 ") -> inspectVp8(bytes)
            matches(bytes, 12, "VP8L") -> inspectVp8l(bytes)
            matches(bytes, 12, "VP8X") -> inspectVp8x(bytes)
            else -> null
        } ?: return null
        if (header.width <= 0 || header.height <= 0) return null
        return header
    }

    /** 有损 WebP：VP8 关键帧头中的 14 位宽高。 */
    private fun inspectVp8(bytes: ByteArray): Header? {
        if (bytes.size < 30) return null
        val chunkSize = readIntLE(bytes, 16).toLong() and 0xFFFFFFFFL
        if (chunkSize < 10L || 20L + chunkSize > bytes.size.toLong()) return null
        // 关键帧标记：frame tag 最低位为 0，随后是 0x9D 0x01 0x2A 起始码。
        if (bytes[20].toInt() and 0x01 != 0) return null
        if (bytes[23] != 0x9D.toByte() ||
            bytes[24] != 0x01.toByte() ||
            bytes[25] != 0x2A.toByte()
        ) {
            return null
        }
        val width = readU16LE(bytes, 26) and 0x3FFF
        val height = readU16LE(bytes, 28) and 0x3FFF
        return Header(width, height, Format.WEBP)
    }

    /** 无损 WebP：0x2F 签名 + 14 位 (宽-1) 与 14 位 (高-1)。 */
    private fun inspectVp8l(bytes: ByteArray): Header? {
        if (bytes.size < 25) return null
        val chunkSize = readIntLE(bytes, 16).toLong() and 0xFFFFFFFFL
        if (chunkSize < 5L || 20L + chunkSize > bytes.size.toLong()) return null
        if (bytes[20] != 0x2F.toByte()) return null
        val bits = readIntLE(bytes, 21)
        val width = (bits and 0x3FFF) + 1
        val height = ((bits ushr 14) and 0x3FFF) + 1
        return Header(width, height, Format.WEBP)
    }

    /** 扩展 WebP：24 位画布宽高（各自 1 起始）。 */
    private fun inspectVp8x(bytes: ByteArray): Header? {
        if (bytes.size < 30) return null
        val chunkSize = readIntLE(bytes, 16).toLong() and 0xFFFFFFFFL
        if (chunkSize < 10L || 20L + chunkSize > bytes.size.toLong()) return null
        val width = 1 + readU24LE(bytes, 24)
        val height = 1 + readU24LE(bytes, 27)
        return Header(width, height, Format.WEBP)
    }

    private fun matches(bytes: ByteArray, offset: Int, ascii: String): Boolean {
        if (offset < 0 || offset + ascii.length > bytes.size) return false
        for (index in ascii.indices) {
            if (bytes[offset + index] != ascii[index].code.toByte()) return false
        }
        return true
    }

    private fun readIntBE(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xFF) shl 24) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
            (bytes[offset + 3].toInt() and 0xFF)

    private fun readIntLE(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 3].toInt() and 0xFF) shl 24)

    private fun readU16LE(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8)

    private fun readU24LE(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16)
}
