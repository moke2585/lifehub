package com.lifehub.app.plugin.art

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PluginArtHeaderInspectorTest {

    @Test
    fun parsesPngHeaderDimensions() {
        val header = PluginArtHeaderInspector.inspect(pngHeader(256, 256), "art/icon.png")

        assertEquals(256, header?.width)
        assertEquals(256, header?.height)
        assertEquals(PluginArtHeaderInspector.Format.PNG, header?.format)
    }

    @Test
    fun rejectsTruncatedOrMalformedPng() {
        val valid = pngHeader(256, 256)

        assertNull(PluginArtHeaderInspector.inspect(valid.copyOf(23), "art/icon.png"))
        assertNull(PluginArtHeaderInspector.inspect(ByteArray(0), "art/icon.png"))
        val wrongMagic = valid.copyOf().apply { this[1] = 0x00 }
        assertNull(PluginArtHeaderInspector.inspect(wrongMagic, "art/icon.png"))
        val wrongChunk = valid.copyOf().apply { this[12] = 'X'.code.toByte() }
        assertNull(PluginArtHeaderInspector.inspect(wrongChunk, "art/icon.png"))
        val badLength = valid.copyOf().apply { this[11] = 12 }
        assertNull(PluginArtHeaderInspector.inspect(badLength, "art/icon.png"))
    }

    @Test
    fun rejectsPngWithZeroOrNegativeDimensions() {
        assertNull(PluginArtHeaderInspector.inspect(pngHeader(0, 256), "art/icon.png"))
        assertNull(PluginArtHeaderInspector.inspect(pngHeader(256, 0), "art/icon.png"))
        // 最高位为 1 视为超大尺寸（负数）
        val huge = pngHeader(256, 256).apply { this[16] = 0x80.toByte() }
        assertNull(PluginArtHeaderInspector.inspect(huge, "art/icon.png"))
    }

    @Test
    fun parsesVp8LossyHeader() {
        val header = PluginArtHeaderInspector.inspect(webpVp8(320, 200), "art/header.webp")

        assertEquals(320, header?.width)
        assertEquals(200, header?.height)
        assertEquals(PluginArtHeaderInspector.Format.WEBP, header?.format)
    }

    @Test
    fun parsesVp8LosslessHeader() {
        val header = PluginArtHeaderInspector.inspect(webpVp8l(128, 64), "art/header.webp")

        assertEquals(128, header?.width)
        assertEquals(64, header?.height)
        assertEquals(PluginArtHeaderInspector.Format.WEBP, header?.format)
    }

    @Test
    fun parsesVp8ExtendedHeader() {
        val header = PluginArtHeaderInspector.inspect(webpVp8x(1280, 640), "art/header.webp")

        assertEquals(1280, header?.width)
        assertEquals(640, header?.height)
        assertEquals(PluginArtHeaderInspector.Format.WEBP, header?.format)
    }

    @Test
    fun rejectsTruncatedOrMalformedWebp() {
        val valid = webpVp8(320, 200)

        assertNull(PluginArtHeaderInspector.inspect(valid.copyOf(19), "art/header.webp"))
        assertNull(PluginArtHeaderInspector.inspect(valid.copyOf(29), "art/header.webp"))
        val truncatedRiff = valid.copyOf().apply { this[4] = (valid.size + 100).toByte() }
        assertNull(PluginArtHeaderInspector.inspect(truncatedRiff, "art/header.webp"))
        val badFourCc = valid.copyOf().apply { this[12] = 'X'.code.toByte() }
        assertNull(PluginArtHeaderInspector.inspect(badFourCc, "art/header.webp"))
        val nonKeyFrame = valid.copyOf().apply { this[20] = 0x01 }
        assertNull(PluginArtHeaderInspector.inspect(nonKeyFrame, "art/header.webp"))
        val badStartCode = valid.copyOf().apply { this[23] = 0x00 }
        assertNull(PluginArtHeaderInspector.inspect(badStartCode, "art/header.webp"))
    }

    @Test
    fun rejectsExtensionThatDoesNotMatchContent() {
        // PNG 内容伪装成 .webp，或 WebP 内容伪装成 .png
        assertNull(PluginArtHeaderInspector.inspect(pngHeader(64, 64), "art/icon.webp"))
        assertNull(PluginArtHeaderInspector.inspect(webpVp8(64, 64), "art/icon.png"))
        // 不支持的扩展名直接拒绝
        assertNull(PluginArtHeaderInspector.inspect(pngHeader(64, 64), "art/icon.jpg"))
        assertNull(PluginArtHeaderInspector.inspect(pngHeader(64, 64), "art/icon.svg"))
        assertNull(PluginArtHeaderInspector.inspect(pngHeader(64, 64), "art/icon.PNG"))
    }

    @Test
    fun rejectsNonVp8ChunkTypes() {
        val bytes = ByteArray(24).apply {
            "RIFF".toByteArray().copyInto(this, 0)
            "WEBP".toByteArray().copyInto(this, 8)
            "XXXX".toByteArray().copyInto(this, 12)
            // riffSize = 16
            this[4] = 16
        }
        assertNull(PluginArtHeaderInspector.inspect(bytes, "art/icon.webp"))
    }

    companion object {
        fun pngHeader(width: Int, height: Int): ByteArray {
            val bytes = ByteArray(24)
            byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
                .copyInto(bytes, 0)
            // IHDR 长度固定为 13
            bytes[11] = 13
            "IHDR".toByteArray().copyInto(bytes, 12)
            writeIntBE(bytes, 16, width)
            writeIntBE(bytes, 20, height)
            return bytes
        }

        fun webpVp8(width: Int, height: Int): ByteArray {
            val bytes = ByteArray(30)
            "RIFF".toByteArray().copyInto(bytes, 0)
            writeIntLE(bytes, 4, 22)
            "WEBP".toByteArray().copyInto(bytes, 8)
            "VP8 ".toByteArray().copyInto(bytes, 12)
            writeIntLE(bytes, 16, 10)
            bytes[20] = 0x00 // 关键帧（最低位 0）
            bytes[23] = 0x9D.toByte()
            bytes[24] = 0x01
            bytes[25] = 0x2A
            writeU16LE(bytes, 26, width and 0x3FFF)
            writeU16LE(bytes, 28, height and 0x3FFF)
            return bytes
        }

        fun webpVp8l(width: Int, height: Int): ByteArray {
            val bytes = ByteArray(25)
            "RIFF".toByteArray().copyInto(bytes, 0)
            writeIntLE(bytes, 4, 17)
            "WEBP".toByteArray().copyInto(bytes, 8)
            "VP8L".toByteArray().copyInto(bytes, 12)
            writeIntLE(bytes, 16, 5)
            bytes[20] = 0x2F
            val bits = (width - 1) or ((height - 1) shl 14)
            writeIntLE(bytes, 21, bits)
            return bytes
        }

        fun webpVp8x(width: Int, height: Int): ByteArray {
            val bytes = ByteArray(30)
            "RIFF".toByteArray().copyInto(bytes, 0)
            writeIntLE(bytes, 4, 22)
            "WEBP".toByteArray().copyInto(bytes, 8)
            "VP8X".toByteArray().copyInto(bytes, 12)
            writeIntLE(bytes, 16, 10)
            // flags 与保留字节均为 0；画布宽高为各自 24 位减 1
            writeU24LE(bytes, 24, width - 1)
            writeU24LE(bytes, 27, height - 1)
            return bytes
        }

        private fun writeIntBE(bytes: ByteArray, offset: Int, value: Int) {
            bytes[offset] = (value ushr 24).toByte()
            bytes[offset + 1] = (value ushr 16).toByte()
            bytes[offset + 2] = (value ushr 8).toByte()
            bytes[offset + 3] = value.toByte()
        }

        private fun writeIntLE(bytes: ByteArray, offset: Int, value: Int) {
            bytes[offset] = value.toByte()
            bytes[offset + 1] = (value ushr 8).toByte()
            bytes[offset + 2] = (value ushr 16).toByte()
            bytes[offset + 3] = (value ushr 24).toByte()
        }

        private fun writeU16LE(bytes: ByteArray, offset: Int, value: Int) {
            bytes[offset] = value.toByte()
            bytes[offset + 1] = (value ushr 8).toByte()
        }

        private fun writeU24LE(bytes: ByteArray, offset: Int, value: Int) {
            bytes[offset] = value.toByte()
            bytes[offset + 1] = (value ushr 8).toByte()
            bytes[offset + 2] = (value ushr 16).toByte()
        }
    }
}
