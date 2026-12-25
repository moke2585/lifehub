package com.lifehub.app.plugin

import com.lifehub.pluginapi.PluginDataLimits
import com.lifehub.pluginapi.PluginMotionBoardData
import com.lifehub.pluginapi.PluginMotionItem
import com.lifehub.pluginapi.PluginMotionLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionBoardDataValidatorTest {

    @Test
    fun nullBoardStaysNull() {
        assertNull(validateMotionBoardData(null))
    }

    @Test
    fun gridBoardDropsInvalidItemsAndKeepsValidOnes() {
        val board = PluginMotionBoardData(
            layout = PluginMotionLayout.GRID,
            rows = 4,
            cols = 4,
            items = listOf(
                item("a", row = 0, col = 0),
                item("a", row = 1, col = 1), // 重复 id
                item(" ", row = 1, col = 0), // 空白 id
                item("oob", row = 3, col = 3, rowSpan = 2), // 超出行边界
                item("oob-col", row = 0, col = 3, colSpan = 2), // 超出列边界
                item("neg", row = -1, col = 0),
                item("zero-span", row = 0, col = 1, colSpan = 0),
                item("b", row = 2, col = 1, rowSpan = 2, colSpan = 2),
                item("c", row = 3, col = 3),
            ),
        )

        val sanitized = validateMotionBoardData(board)!!

        assertEquals(listOf("a", "b", "c"), sanitized.items.map { it.id })
    }

    @Test
    fun gridRowsAndColsAreClamped() {
        val board = PluginMotionBoardData(
            layout = PluginMotionLayout.GRID,
            rows = 0,
            cols = 99,
            items = listOf(item("a", row = 0, col = 0)),
        )

        val sanitized = validateMotionBoardData(board)!!

        assertEquals(1, sanitized.rows)
        assertEquals(PluginDataLimits.MAX_MOTION_BOARD_SIDE, sanitized.cols)
        assertEquals(listOf("a"), sanitized.items.map { it.id })
    }

    @Test
    fun normalizedBoardDropsBadCoordsAndFixesFractions() {
        val board = PluginMotionBoardData(
            layout = PluginMotionLayout.NORMALIZED,
            items = listOf(
                PluginMotionItem(
                    id = "ok",
                    x = 0.25f,
                    y = 0.75f,
                    widthFraction = 0.2f,
                    heightFraction = 1f,
                ),
                PluginMotionItem(
                    id = "bad-width",
                    x = 0.5f,
                    y = 0.5f,
                    widthFraction = 0f,
                    heightFraction = 1.5f,
                ),
                PluginMotionItem(id = "bad-nan", x = Float.NaN, y = 0.5f),
                PluginMotionItem(id = "bad-x", x = 1.2f, y = 0.5f),
                PluginMotionItem(id = "bad-y", x = 0.5f, y = -0.1f),
            ),
        )

        val sanitized = validateMotionBoardData(board)!!

        assertEquals(listOf("ok", "bad-width"), sanitized.items.map { it.id })
        val ok = sanitized.items[0]
        assertEquals(0.2f, ok.widthFraction)
        assertEquals(1f, ok.heightFraction)
        val fixed = sanitized.items[1]
        assertNull(fixed.widthFraction)
        assertNull(fixed.heightFraction)
    }

    @Test
    fun filtersArtAssetsToSafePngOrWebpPaths() {
        assertTrue(isSafeMotionAssetPath("art/tile.png"))
        assertTrue(isSafeMotionAssetPath("art/sub/tile_01.webp"))
        assertFalse(isSafeMotionAssetPath("art/tile.svg"))
        assertFalse(isSafeMotionAssetPath("art/tile.PNG"))
        assertFalse(isSafeMotionAssetPath("../evil.png"))
        assertFalse(isSafeMotionAssetPath("/abs/tile.png"))
        assertFalse(isSafeMotionAssetPath("art\\tile.png"))
        assertFalse(isSafeMotionAssetPath(""))
        assertFalse(isSafeMotionAssetPath(null))

        val board = PluginMotionBoardData(
            items = listOf(
                PluginMotionItem(id = "a", artAsset = "art/tile.png"),
                PluginMotionItem(id = "b", artAsset = "../evil.png"),
                PluginMotionItem(id = "c", artAsset = "art/tile.svg"),
            ),
        )

        val sanitized = validateMotionBoardData(board)!!
        assertEquals("art/tile.png", sanitized.items[0].artAsset)
        assertNull(sanitized.items[1].artAsset)
        assertNull(sanitized.items[2].artAsset)

        val bgOk = validateMotionBoardData(PluginMotionBoardData(backgroundAsset = "art/board_gomoku.png"))!!
        assertEquals("art/board_gomoku.png", bgOk.backgroundAsset)
        val bgBad = validateMotionBoardData(PluginMotionBoardData(backgroundAsset = "../evil.png"))!!
        assertNull(bgBad.backgroundAsset)
    }

    @Test
    fun truncatesTextClampsLevelDurationRevisionAndSubtitle() {
        val board = PluginMotionBoardData(
            rows = 4,
            cols = 4,
            subtitle = "字".repeat(PluginDataLimits.MAX_TEXT_LENGTH + 20),
            defaultDurationMs = 5000,
            revision = -3,
            items = listOf(
                PluginMotionItem(
                    id = "a",
                    label = "A".repeat(40),
                    subLabel = "S".repeat(30),
                    leadingText = "L".repeat(60),
                    level = 99,
                ),
                PluginMotionItem(id = "b", level = -5),
            ),
        )

        val sanitized = validateMotionBoardData(board)!!

        val first = sanitized.items[0]
        assertEquals(PluginDataLimits.MAX_MOTION_LABEL_LENGTH, first.label.length)
        assertEquals(PluginDataLimits.MAX_MOTION_SUB_LABEL_LENGTH, first.subLabel.length)
        assertEquals(PluginDataLimits.MAX_MOTION_LABEL_LENGTH, first.leadingText.length)
        assertEquals(PluginDataLimits.MAX_MOTION_LEVEL, first.level)
        assertEquals(0, sanitized.items[1].level)
        assertEquals(PluginDataLimits.MAX_MOTION_DURATION_MS, sanitized.defaultDurationMs)
        assertEquals(0, sanitized.revision)
        assertEquals(PluginDataLimits.MAX_TEXT_LENGTH, sanitized.subtitle.length)

        val slow = validateMotionBoardData(board.copy(defaultDurationMs = 10))!!
        assertEquals(PluginDataLimits.MIN_MOTION_DURATION_MS, slow.defaultDurationMs)
    }

    @Test
    fun capsItemsAtMaximum() {
        val items = (0 until 200).map { index ->
            item(
                id = "tile-$index",
                row = (index / 12) % 12,
                col = index % 12,
            )
        }
        val sanitized = validateMotionBoardData(
            PluginMotionBoardData(rows = 12, cols = 12, items = items),
        )!!

        assertEquals(PluginDataLimits.MAX_MOTION_ITEMS, sanitized.items.size)
        assertEquals("tile-0", sanitized.items.first().id)
        assertEquals("tile-143", sanitized.items.last().id)

        val normalized = validateMotionBoardData(
            PluginMotionBoardData(
                layout = PluginMotionLayout.NORMALIZED,
                items = (0 until 200).map { index ->
                    PluginMotionItem(id = "dot-$index", x = 0.5f, y = 0.5f)
                },
            ),
        )!!
        assertEquals(PluginDataLimits.MAX_MOTION_ITEMS, normalized.items.size)
        assertEquals("dot-143", normalized.items.last().id)
    }

    @Test
    fun sanitizesItemParamsByKeyCountAndValueLength() {
        val params = LinkedHashMap<String, String>()
        params["valid_key"] = "v".repeat(PluginDataLimits.MAX_TEXT_LENGTH + 5)
        params["1bad"] = "x"
        params["bad key"] = "x"
        (0 until 30).forEach { params["p$it"] = "v$it" }

        val sanitized = validateMotionBoardData(
            PluginMotionBoardData(items = listOf(item("a", params = params))),
        )!!

        val result = sanitized.items.single().params
        assertEquals(PluginDataLimits.MAX_TEXT_LENGTH, result.getValue("valid_key").length)
        assertFalse("1bad" in result)
        assertFalse("bad key" in result)
        assertEquals(20, result.size)
    }

    private fun item(
        id: String,
        row: Int = 0,
        col: Int = 0,
        rowSpan: Int = 1,
        colSpan: Int = 1,
        params: Map<String, String> = emptyMap(),
    ): PluginMotionItem = PluginMotionItem(
        id = id,
        row = row,
        col = col,
        rowSpan = rowSpan,
        colSpan = colSpan,
        params = params,
    )
}
