package com.lifehub.app.qr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class QrCodecTest {

    @Test
    fun encodesPayloadAndDecodesItBackFromLuminance() {
        val payload = "lifehub://playfun/join?host=10.142.8.240&port=46471&game=2048&size=5x5"
        val matrix = encodeQrMatrix(payload)
        assertNotNull(matrix)
        matrix!!
        val scale = 6
        val width = matrix.width * scale
        val height = matrix.height * scale
        val luma = ByteArray(width * height)
        for (y in 0 until height) {
            val my = y / scale
            for (x in 0 until width) {
                val dark = matrix.get(x / scale, my)
                luma[y * width + x] = if (dark) 0 else 255.toByte()
            }
        }

        assertEquals(payload, decodeQrLuma(luma, width, height))
    }

    @Test
    fun emptyPayloadProducesNoMatrixAndGarbageDecodesToNull() {
        assertNull(encodeQrMatrix("   "))
        assertNull(decodeQrLuma(ByteArray(64) { 255.toByte() }, 8, 8))
        assertNull(decodeQrLuma(ByteArray(3), 8, 8))
    }
}
