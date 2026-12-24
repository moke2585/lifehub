package com.lifehub.app.render

import com.lifehub.pluginapi.PluginAction
import com.lifehub.pluginapi.PluginMotionItem
import com.lifehub.pluginapi.PluginMotionLayout
import com.lifehub.pluginapi.PluginNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class MotionBoardStageTest {

    private val gridNode = PluginNode.MotionBoard(
        sourceId = "board",
        layout = PluginMotionLayout.GRID,
        rows = 4,
        cols = 4,
    )

    @Test
    fun aspectRatioPrefersNodeValueThenLayoutDefaults() {
        assertEquals(1.5f, motionBoardAspect(gridNode.copy(aspectRatio = 1.5f)), 0.0001f)
        // 非法或越界声明被钳制
        assertEquals(0.4f, motionBoardAspect(gridNode.copy(aspectRatio = 0.1f)), 0.0001f)
        assertEquals(2.5f, motionBoardAspect(gridNode.copy(aspectRatio = 9f)), 0.0001f)
        assertEquals(1f, motionBoardAspect(gridNode), 0.0001f)
        assertEquals(1.5f, motionBoardAspect(gridNode.copy(rows = 4, cols = 6)), 0.0001f)
        assertEquals(
            1f,
            motionBoardAspect(
                gridNode.copy(layout = PluginMotionLayout.NORMALIZED, rows = 4, cols = 6),
            ),
            0.0001f,
        )
    }

    @Test
    fun gridRectComputesCellSpansAndGap() {
        val single = motionBoardItemRect(
            layout = PluginMotionLayout.GRID,
            rows = 4,
            cols = 4,
            item = PluginMotionItem(id = "a", row = 1, col = 2),
            boardWidthPx = 400f,
            boardHeightPx = 400f,
            gapPx = 8f,
        )!!

        // 单元格 = (400 - 8*3)/4 = 94；步长 = 102
        assertEquals(204f, single.x, 0.01f)
        assertEquals(102f, single.y, 0.01f)
        assertEquals(94f, single.width, 0.01f)
        assertEquals(94f, single.height, 0.01f)

        val spanned = motionBoardItemRect(
            layout = PluginMotionLayout.GRID,
            rows = 4,
            cols = 4,
            item = PluginMotionItem(id = "b", row = 0, col = 0, rowSpan = 2, colSpan = 3),
            boardWidthPx = 400f,
            boardHeightPx = 400f,
            gapPx = 8f,
        )!!
        assertEquals(0f, spanned.x, 0.01f)
        assertEquals(0f, spanned.y, 0.01f)
        assertEquals(94f * 3 + 8f * 2, spanned.width, 0.01f)
        assertEquals(94f * 2 + 8f, spanned.height, 0.01f)
    }

    @Test
    fun gridRectReturnsNullForDegenerateBoard() {
        assertNull(
            motionBoardItemRect(
                layout = PluginMotionLayout.GRID,
                rows = 4,
                cols = 4,
                item = PluginMotionItem(id = "a"),
                boardWidthPx = 10f,
                boardHeightPx = 400f,
                gapPx = 8f,
            ),
        )
        assertNull(
            motionBoardItemRect(
                layout = PluginMotionLayout.GRID,
                rows = 4,
                cols = 4,
                item = PluginMotionItem(id = "a"),
                boardWidthPx = 0f,
                boardHeightPx = 400f,
                gapPx = 8f,
            ),
        )
    }

    @Test
    fun normalizedRectCentersItemAndUsesFractionDefaults() {
        val explicit = motionBoardItemRect(
            layout = PluginMotionLayout.NORMALIZED,
            rows = 4,
            cols = 4,
            item = PluginMotionItem(
                id = "pin",
                x = 0.5f,
                y = 0.25f,
                widthFraction = 0.2f,
                heightFraction = 0.1f,
            ),
            boardWidthPx = 400f,
            boardHeightPx = 200f,
            gapPx = 8f,
        )!!
        assertEquals(160f, explicit.x, 0.01f)
        assertEquals(40f, explicit.y, 0.01f)
        assertEquals(80f, explicit.width, 0.01f)
        assertEquals(20f, explicit.height, 0.01f)

        val defaults = motionBoardItemRect(
            layout = PluginMotionLayout.NORMALIZED,
            rows = 4,
            cols = 4,
            item = PluginMotionItem(id = "pin", x = 0.5f, y = 0.25f),
            boardWidthPx = 400f,
            boardHeightPx = 200f,
            gapPx = 8f,
        )!!
        assertEquals(64f, defaults.width, 0.01f)
        assertEquals(32f, defaults.height, 0.01f)
        assertEquals(200f - 32f, defaults.x, 0.01f)
        assertEquals(50f - 16f, defaults.y, 0.01f)
    }

    @Test
    fun invalidFractionsFallBackToDefaults() {
        val rect = motionBoardItemRect(
            layout = PluginMotionLayout.NORMALIZED,
            rows = 4,
            cols = 4,
            item = PluginMotionItem(
                id = "pin",
                x = 0.5f,
                y = 0.5f,
                widthFraction = 0f,
                heightFraction = 2f,
            ),
            boardWidthPx = 400f,
            boardHeightPx = 400f,
            gapPx = 0f,
        )!!
        assertEquals(400f * MOTION_BOARD_DEFAULT_FRACTION, rect.width, 0.01f)
        assertEquals(400f * MOTION_BOARD_DEFAULT_FRACTION, rect.height, 0.01f)
    }

    @Test
    fun circleRectsAreShrunkToCenteredSquare() {
        val square = motionBoardCenteredSquare(
            MotionBoardRect(x = 0f, y = 0f, width = 100f, height = 40f),
        )
        assertEquals(30f, square.x, 0.01f)
        assertEquals(0f, square.y, 0.01f)
        assertEquals(40f, square.width, 0.01f)
        assertEquals(40f, square.height, 0.01f)
    }

    @Test
    fun swipeLocksToDominantAxisOnceThresholdReached() {
        assertNull(resolveMotionSwipe(dx = 10f, dy = 10f, threshold = 24f))
        assertEquals(
            MotionSwipeDirection.RIGHT,
            resolveMotionSwipe(dx = 24f, dy = 10f, threshold = 24f),
        )
        assertEquals(
            MotionSwipeDirection.LEFT,
            resolveMotionSwipe(dx = -200f, dy = 24f, threshold = 24f),
        )
        assertEquals(
            MotionSwipeDirection.UP,
            resolveMotionSwipe(dx = -5f, dy = -30f, threshold = 24f),
        )
        assertEquals(
            MotionSwipeDirection.DOWN,
            resolveMotionSwipe(dx = 5f, dy = 30f, threshold = 24f),
        )
        assertNull(resolveMotionSwipe(dx = 100f, dy = 100f, threshold = 0f))
    }

    @Test
    fun singleSlotQueueKeepsLatestPendingAndIgnoresStaleTimeouts() {
        val queue = MotionBoardActionQueue()
        val first = PluginAction.Host("com.example.first")
        val second = PluginAction.Host("com.example.second")
        val third = PluginAction.Host("com.example.third")

        val dispatched = queue.submit(first)
        assertNotNull(dispatched)
        assertEquals(first, dispatched!!.action)

        // 在途期间只保留最后一个方向动作
        assertNull(queue.submit(second))
        assertNull(queue.submit(third))

        // 数据刷新到达：释放并返回缓存动作，重新占用槽位
        val next = queue.complete(dispatched.token)
        assertNotNull(next)
        assertEquals(third, next!!.action)

        // 旧请求的迟到超时被 token 忽略
        assertNull(queue.complete(dispatched.token))
        // third 完成且没有更多缓存动作时释放槽位
        assertNull(queue.complete())
        assertNull(queue.complete())
        val again = queue.submit(second)
        assertNotNull(again)
        assertEquals(second, again!!.action)

        queue.reset()
        assertNull(queue.complete())
        val afterReset = queue.submit(first)
        assertNotNull(afterReset)
        assertEquals(first, afterReset!!.action)
    }
}
