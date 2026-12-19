package com.lifehub.app.plugin.art

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.lifehub.pluginapi.PluginArtLimits
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [27])
class PluginArtDecoderTest {

    @Test
    fun decodesValidIconWithArgb8888Options() {
        var capturedConfig: Bitmap.Config? = null
        var capturedScaled: Boolean? = null
        val decoder = PluginArtDecoder { _, options ->
            capturedConfig = options.inPreferredConfig
            capturedScaled = options.inScaled
            Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
        }

        val bitmap = decoder.decode(
            PluginArtHeaderInspectorTest.pngHeader(256, 256),
            PluginArtLimits.Kind.ICON,
            "art/icon.png",
        )

        assertNotNull(bitmap)
        assertEquals(256, bitmap!!.width)
        assertEquals(256, bitmap.height)
        assertEquals(Bitmap.Config.ARGB_8888, capturedConfig)
        assertFalse(capturedScaled!!)
    }

    @Test
    fun acceptsHeaderAtExactDimensionLimits() {
        val decoder = PluginArtDecoder { _, _ ->
            Bitmap.createBitmap(1280, 640, Bitmap.Config.ARGB_8888)
        }

        val bitmap = decoder.decode(
            PluginArtHeaderInspectorTest.pngHeader(1280, 640),
            PluginArtLimits.Kind.HEADER,
            "art/header_bg_light.png",
        )

        assertNotNull(bitmap)
    }

    @Test
    fun rejectsBytesOverAssetByteLimitWithoutDecoding() {
        var decodeCalls = 0
        val decoder = PluginArtDecoder { _, _ ->
            decodeCalls++
            Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        }
        val oversized = PluginArtHeaderInspectorTest.pngHeader(16, 16)
            .copyOf(PluginArtLimits.MAX_ASSET_BYTES + 1)

        assertNull(decoder.decode(oversized, PluginArtLimits.Kind.ICON, "art/icon.png"))
        assertEquals(0, decodeCalls)
    }

    @Test
    fun rejectsOversizedDimensionsBeforeDecoding() {
        var decodeCalls = 0
        val decoder = PluginArtDecoder { _, _ ->
            decodeCalls++
            Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        }

        // 图标超过 512×512
        assertNull(
            decoder.decode(
                PluginArtHeaderInspectorTest.pngHeader(513, 100),
                PluginArtLimits.Kind.ICON,
                "art/icon.png",
            ),
        )
        // 背景超过 1280 宽或 640 高
        assertNull(
            decoder.decode(
                PluginArtHeaderInspectorTest.pngHeader(1281, 640),
                PluginArtLimits.Kind.HEADER,
                "art/header.png",
            ),
        )
        assertNull(
            decoder.decode(
                PluginArtHeaderInspectorTest.pngHeader(1280, 641),
                PluginArtLimits.Kind.HEADER,
                "art/header.png",
            ),
        )
        // 背景宽高均未超但像素超限（如 1280×641 之外的组合在限额内，改用 1024×801 验证像素规则）
        assertNull(
            decoder.decode(
                PluginArtHeaderInspectorTest.webpVp8x(1024, 801),
                PluginArtLimits.Kind.HEADER,
                "art/header.webp",
            ),
        )
        assertEquals(0, decodeCalls)
    }

    @Test
    fun rejectsWhenActualDecodedBitmapExceedsLimits() {
        val decoded = Bitmap.createBitmap(1024, 1024, Bitmap.Config.ARGB_8888)
        val decoder = PluginArtDecoder { _, _ -> decoded }

        val result = decoder.decode(
            PluginArtHeaderInspectorTest.pngHeader(256, 256),
            PluginArtLimits.Kind.ICON,
            "art/icon.png",
        )

        assertNull(result)
        assertTrue(decoded.isRecycled)
    }

    @Test
    fun returnsNullWhenDecoderFailsOrThrowsOutOfMemory() {
        val returnsNull = PluginArtDecoder { _, _ -> null }
        assertNull(
            returnsNull.decode(
                PluginArtHeaderInspectorTest.pngHeader(64, 64),
                PluginArtLimits.Kind.ICON,
                "art/icon.png",
            ),
        )

        val throwsOom = PluginArtDecoder { _, _ -> throw OutOfMemoryError("boom") }
        assertNull(
            throwsOom.decode(
                PluginArtHeaderInspectorTest.pngHeader(64, 64),
                PluginArtLimits.Kind.ICON,
                "art/icon.png",
            ),
        )

        val throwsRuntime = PluginArtDecoder { _, _ -> error("decode failed") }
        assertNull(
            throwsRuntime.decode(
                PluginArtHeaderInspectorTest.pngHeader(64, 64),
                PluginArtLimits.Kind.ICON,
                "art/icon.png",
            ),
        )
    }

    @Test
    fun rejectsUnsupportedOrMismatchedFormats() {
        var decodeCalls = 0
        val decoder = PluginArtDecoder { _, _ ->
            decodeCalls++
            Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        }

        assertNull(
            decoder.decode(
                PluginArtHeaderInspectorTest.pngHeader(64, 64),
                PluginArtLimits.Kind.ICON,
                "art/icon.jpg",
            ),
        )
        assertNull(
            decoder.decode(
                PluginArtHeaderInspectorTest.pngHeader(64, 64),
                PluginArtLimits.Kind.ICON,
                "art/icon.webp",
            ),
        )
        assertNull(
            decoder.decode(
                ByteArray(0),
                PluginArtLimits.Kind.ICON,
                "art/icon.png",
            ),
        )
        assertEquals(0, decodeCalls)
    }

    @Test
    fun realDecoderRejectsInvalidBytes() {
        val decoder = PluginArtDecoder()

        assertNull(decoder.decode(ByteArray(64), PluginArtLimits.Kind.ICON, "art/icon.png"))
        // 只有 24 字节头部的伪 PNG：BitmapFactory 无法解码，返回 null 而不崩溃
        assertNull(
            decoder.decode(
                PluginArtHeaderInspectorTest.pngHeader(64, 64),
                PluginArtLimits.Kind.ICON,
                "art/icon.png",
            ),
        )
    }
}
