package com.lifehub.app.render

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntOffsetAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import java.util.Locale
import com.lifehub.app.R
import com.lifehub.app.plugin.art.LocalPluginArtRepository
import com.lifehub.app.ui.theme.LifeHubSpacing
import com.lifehub.app.ui.theme.LocalLifeHubSemanticColors
import com.lifehub.app.ui.theme.LocalReduceMotion
import com.lifehub.pluginapi.PluginAction
import com.lifehub.pluginapi.PluginDataLimits
import com.lifehub.pluginapi.PluginDataResult
import com.lifehub.pluginapi.PluginMotionBoardData
import com.lifehub.pluginapi.PluginMotionEdge
import com.lifehub.pluginapi.PluginMotionItem
import com.lifehub.pluginapi.PluginMotionLayout
import com.lifehub.pluginapi.PluginMotionShape
import com.lifehub.pluginapi.PluginMotionStyle
import com.lifehub.pluginapi.PluginMotionTone
import com.lifehub.pluginapi.PluginNode
import com.lifehub.pluginapi.PluginRefreshRequest
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 一次手势动作发出后，等待对应数据源刷新完成的兜底窗口。 */
private const val MOTION_BOARD_IN_FLIGHT_TIMEOUT_MS = 800L

/** NORMALIZED 模式未指定 widthFraction / heightFraction 时的默认边长比例。 */
internal const val MOTION_BOARD_DEFAULT_FRACTION = 0.16f

/** 舞台元素在父容器内的像素矩形。 */
internal data class MotionBoardRect(
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
)

private data class ActiveMotionDrag(
    val anchorItem: PluginMotionItem,
    val anchorRect: MotionBoardRect,
    val draggedIds: Set<String>,
)

/**
 * 拖放释放后的乐观落点保持：
 * 松手后到插件 IPC 返回新 `board` 数据之间，保持被拖动物体停留在落点位置，
 * 避免先回弹到原位置闪一帧再瞬移到目标位置；若落点被插件拒绝未刷新，超时后平滑回弹。
 */
private data class PendingMotionDrop(
    val draggedIds: Set<String>,
    val delta: Offset,
    val boardRef: PluginMotionBoardData,
)

private const val MOTION_PENDING_DROP_TIMEOUT_MS = 450L

internal enum class MotionSwipeDirection { UP, DOWN, LEFT, RIGHT }

/**
 * 舞台宽高比：优先节点声明；未声明时 GRID 取 cols/rows，NORMALIZED 取 1.0。
 * 统一限制在 0.4..2.5，避免极端行列数把舞台拉成细条。
 */
internal fun motionBoardAspect(node: PluginNode.MotionBoard): Float {
    node.aspectRatio?.takeIf { it.isFinite() && it > 0f }?.let {
        return it.coerceIn(0.4f, 2.5f)
    }
    return if (node.layout == PluginMotionLayout.GRID) {
        val rows = node.rows.coerceIn(1, PluginDataLimits.MAX_MOTION_BOARD_SIDE)
        val cols = node.cols.coerceIn(1, PluginDataLimits.MAX_MOTION_BOARD_SIDE)
        (cols.toFloat() / rows.toFloat()).coerceIn(0.4f, 2.5f)
    } else {
        1f
    }
}

/** 计算单个元素的目标矩形（像素）；参数非法或尺寸退化时返回 null。 */
internal fun motionBoardItemRect(
    layout: PluginMotionLayout,
    rows: Int,
    cols: Int,
    item: PluginMotionItem,
    boardWidthPx: Float,
    boardHeightPx: Float,
    gapPx: Float,
): MotionBoardRect? {
    if (boardWidthPx <= 0f || boardHeightPx <= 0f) return null
    return when (layout) {
        PluginMotionLayout.GRID -> {
            val safeRows = rows.coerceIn(1, PluginDataLimits.MAX_MOTION_BOARD_SIDE)
            val safeCols = cols.coerceIn(1, PluginDataLimits.MAX_MOTION_BOARD_SIDE)
            val rowSpan = item.rowSpan.coerceAtLeast(1)
            val colSpan = item.colSpan.coerceAtLeast(1)
            val cellWidth = (boardWidthPx - gapPx * (safeCols - 1)) / safeCols
            val cellHeight = (boardHeightPx - gapPx * (safeRows - 1)) / safeRows
            if (cellWidth <= 0f || cellHeight <= 0f) return null
            MotionBoardRect(
                x = item.col * (cellWidth + gapPx),
                y = item.row * (cellHeight + gapPx),
                width = cellWidth * colSpan + gapPx * (colSpan - 1),
                height = cellHeight * rowSpan + gapPx * (rowSpan - 1),
            )
        }

        PluginMotionLayout.NORMALIZED -> {
            val widthFraction = item.widthFraction
                ?.takeIf { it.isFinite() && it > 0f && it <= 1f }
                ?: MOTION_BOARD_DEFAULT_FRACTION
            val heightFraction = item.heightFraction
                ?.takeIf { it.isFinite() && it > 0f && it <= 1f }
                ?: MOTION_BOARD_DEFAULT_FRACTION
            val width = boardWidthPx * widthFraction
            val height = boardHeightPx * heightFraction
            MotionBoardRect(
                x = item.x * boardWidthPx - width / 2f,
                y = item.y * boardHeightPx - height / 2f,
                width = width,
                height = height,
            )
        }
    }
}

/** CIRCLE 形状取短边保持正圆：在目标矩形内居中收缩为正方形。 */
internal fun motionBoardCenteredSquare(rect: MotionBoardRect): MotionBoardRect {
    val side = min(rect.width, rect.height)
    return MotionBoardRect(
        x = rect.x + (rect.width - side) / 2f,
        y = rect.y + (rect.height - side) / 2f,
        width = side,
        height = side,
    )
}

/**
 * 网格点击坐标解析：将棋盘范围内的任意点（含单元格间隙 gapPx）吸附到最近的格子，
 * 避免五子棋等密集棋盘在细缝处点击无响应。
 */
internal fun resolveMotionBoardCell(
    x: Float,
    y: Float,
    rows: Int,
    cols: Int,
    boardWidthPx: Float,
    boardHeightPx: Float,
    gapPx: Float,
): Pair<Int, Int>? {
    if (rows <= 0 || cols <= 0 || boardWidthPx <= 0f || boardHeightPx <= 0f) return null
    if (x < 0f || x > boardWidthPx || y < 0f || y > boardHeightPx) return null
    val cellWidth = (boardWidthPx - gapPx * (cols - 1)) / cols
    val cellHeight = (boardHeightPx - gapPx * (rows - 1)) / rows
    if (cellWidth <= 0f || cellHeight <= 0f) return null
    val col = ((x + gapPx / 2f) / (cellWidth + gapPx)).toInt().coerceIn(0, cols - 1)
    val row = ((y + gapPx / 2f) / (cellHeight + gapPx)).toInt().coerceIn(0, rows - 1)
    return row to col
}

/** 按格子短边、文案长度与是否有副标计算主文案字号（sp），兼容平板大格与多位数字。 */
internal fun motionBoardLabelSizeSp(
    minSideDp: Float,
    labelLength: Int,
    hasSubLabel: Boolean,
): Float {
    val side = minSideDp.coerceAtLeast(0f)
    val raw = when {
        labelLength >= 4 -> (side * 0.27f).coerceIn(10f, 28f)
        labelLength == 3 -> (side * 0.34f).coerceIn(10f, 36f)
        else -> (side * 0.42f).coerceIn(10f, 44f)
    }
    return if (hasSubLabel) (raw * 0.85f).coerceAtLeast(10f) else raw
}

/**
 * 按 level 拉开色调层级：level=0 保持原语义角色色；level>0 时增强向强调色过渡并按亮度保证文字可读性。
 */
internal fun motionBoardItemColors(
    container: Color,
    content: Color,
    accent: Color,
    level: Int,
): Pair<Color, Color> {
    val clamped = level.coerceIn(0, PluginDataLimits.MAX_MOTION_LEVEL)
    if (clamped == 0) return container to content
    val ratio = clamped / PluginDataLimits.MAX_MOTION_LEVEL.toFloat()
    val resolvedContainer = lerp(container, accent, 0.10f + 0.54f * ratio)
    val resolvedContent = if (resolvedContainer.luminance() < 0.45f) {
        Color.White
    } else {
        content
    }
    return resolvedContainer to resolvedContent
}

/** 主方向锁定：|dx| >= |dy| 判左右，否则判上下。 */
internal fun resolveMotionSwipe(
    dx: Float,
    dy: Float,
    threshold: Float,
): MotionSwipeDirection? {
    if (threshold <= 0f) return null
    if (abs(dx) < threshold && abs(dy) < threshold) return null
    return if (abs(dx) >= abs(dy)) {
        if (dx > 0f) MotionSwipeDirection.RIGHT else MotionSwipeDirection.LEFT
    } else {
        if (dy > 0f) MotionSwipeDirection.DOWN else MotionSwipeDirection.UP
    }
}

/**
 * 有界快滑缓冲队列：一次 action + 数据刷新在途时按先后顺序缓存最多 [maxPending] 个待执行动作，
 * 超出容量时淘汰队首最旧动作以保证最新意图不丢；刷新到达或超时释放后依次派发。
 */
internal class MotionBoardActionQueue(
    private val maxPending: Int = 3,
) {

    data class Dispatch(val token: Int, val action: PluginAction)

    private var token = 0
    private var inFlight = false
    private val pending = ArrayDeque<PluginAction>()

    fun submit(action: PluginAction): Dispatch? {
        if (inFlight) {
            val limit = maxPending.coerceAtLeast(1)
            while (pending.size >= limit) {
                pending.removeFirst()
            }
            pending.addLast(action)
            return null
        }
        inFlight = true
        token += 1
        return Dispatch(token, action)
    }

    /** 数据刷新到达（completedToken = null）或超时释放（校验 token）；返回下一个应派发的动作。 */
    fun complete(completedToken: Int? = null): Dispatch? {
        if (!inFlight) return null
        if (completedToken != null && completedToken != token) return null
        val next = pending.removeFirstOrNull()
        if (next == null) {
            inFlight = false
            return null
        }
        token += 1
        return Dispatch(token, next)
    }

    fun reset() {
        inFlight = false
        pending.clear()
    }
}

/**
 * schema v2 通用动效舞台。
 *
 * 数据只描述稳定 id 的新状态，补间全部由宿主的 Compose 动画完成；
 * 不执行帧循环，不接受任意色值，元素颜色全部来自 MaterialTheme 语义角色。
 */
@Composable
internal fun PluginMotionBoardView(
    node: PluginNode.MotionBoard,
    data: PluginDataResult?,
    onRegionTrigger: (PluginAction, Map<String, String>) -> Unit,
) {
    val board = data?.motionBoard
    val immersiveSurface = LocalImmersiveSurface.current
    PluginCard {
        Column(
            modifier = Modifier.padding(if (immersiveSurface) 10.dp else LifeHubSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.sm),
        ) {
            if (board == null) {
                if (data?.isError == true) {
                    Text(
                        text = data.emptyTitle.ifBlank { "动效舞台加载失败" },
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    if (data.emptyMessage.isNotBlank()) {
                        Text(
                            text = data.emptyMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    val onRetry = LocalPluginRefresh.current
                    FilledTonalButton(onClick = { onRetry(PluginRefreshRequest.ALL) }) {
                        Text(stringResource(R.string.renderer_retry))
                    }
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LifeHubSpacing.sm),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                        )
                        Text(
                            text = "动效舞台加载中…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                return@Column
            }
            if (board.subtitle.isNotBlank()) {
                Text(
                    text = board.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            MotionBoardStage(
                node = node,
                board = board,
                onRegionTrigger = onRegionTrigger,
            )
        }
    }
}

@Composable
private fun MotionBoardStage(
    node: PluginNode.MotionBoard,
    board: PluginMotionBoardData,
    onRegionTrigger: (PluginAction, Map<String, String>) -> Unit,
) {
    val reduceMotion = LocalReduceMotion.current
    val density = LocalDensity.current
    val identity = LocalPluginRenderIdentity.current
    val scope = rememberCoroutineScope()
    val queue = remember(node.sourceId) { MotionBoardActionQueue() }
    val currentTrigger by rememberUpdatedState(onRegionTrigger)
    val currentBoard by rememberUpdatedState(board)
    val lastBoardRef = remember(node.sourceId) {
        object {
            var value: PluginMotionBoardData? = board
        }
    }

    fun runDispatch(dispatch: MotionBoardActionQueue.Dispatch) {
        currentTrigger(dispatch.action, emptyMap())
        scope.launch {
            delay(MOTION_BOARD_IN_FLIGHT_TIMEOUT_MS)
            queue.complete(dispatch.token)?.let { next -> runDispatch(next) }
        }
    }

    fun requestSwipe(action: PluginAction) {
        if (currentBoard.locked) return
        queue.submit(action)?.let { dispatch -> runDispatch(dispatch) }
    }

    // 数据刷新到达即认为上一轮动作完成，释放单槽并派发缓存的方向动作。
    SideEffect {
        if (lastBoardRef.value !== board) {
            lastBoardRef.value = board
            if (board.locked) {
                queue.reset()
            } else {
                queue.complete()?.let { next -> runDispatch(next) }
            }
        }
    }

    val accessibilityActions = if (board.locked) {
        emptyList()
    } else {
        buildList {
            node.swipeUpAction?.let { action ->
                add(CustomAccessibilityAction("上滑") { requestSwipe(action); true })
            }
            node.swipeDownAction?.let { action ->
                add(CustomAccessibilityAction("下滑") { requestSwipe(action); true })
            }
            node.swipeLeftAction?.let { action ->
                add(CustomAccessibilityAction("左滑") { requestSwipe(action); true })
            }
            node.swipeRightAction?.let { action ->
                add(CustomAccessibilityAction("右滑") { requestSwipe(action); true })
            }
        }
    }
    val boardShape = RoundedCornerShape(24.dp)
    val aspect = motionBoardAspect(node)

    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val boardWidthDp = maxWidth
        val boardHeightDp = boardWidthDp / aspect
        val boardWidthPx = with(density) { boardWidthDp.toPx() }
        val boardHeightPx = with(density) { boardHeightDp.toPx() }
        val gapPx = with(density) { node.gapDp.coerceIn(0, 24).dp.toPx() }
        val rows = board.rows.coerceIn(1, PluginDataLimits.MAX_MOTION_BOARD_SIDE)
        val cols = board.cols.coerceIn(1, PluginDataLimits.MAX_MOTION_BOARD_SIDE)
        val cellSizePx = if (node.layout == PluginMotionLayout.GRID) {
            val cellWidth = (boardWidthPx - gapPx * (cols - 1)) / cols
            val cellHeight = (boardHeightPx - gapPx * (rows - 1)) / rows
            min(cellWidth, cellHeight)
        } else {
            min(boardWidthPx / cols, boardHeightPx / rows)
        }
        val thresholdPx = min(cellSizePx * 0.5f, with(density) { 36.dp.toPx() })
            .coerceAtLeast(1f)

        val swipeModifier = Modifier.pointerInput(
            node.sourceId,
            board.locked,
            thresholdPx,
            node.swipeUpAction,
            node.swipeDownAction,
            node.swipeLeftAction,
            node.swipeRightAction,
        ) {
            if (board.locked) return@pointerInput
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                var dx = 0f
                var dy = 0f
                var resolved = false
                var triggered = false
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) break
                    if (!resolved) {
                        val delta = change.position - change.previousPosition
                        dx += delta.x
                        dy += delta.y
                        val direction = resolveMotionSwipe(dx, dy, thresholdPx)
                        if (direction != null) {
                            resolved = true
                            val action = when (direction) {
                                MotionSwipeDirection.UP -> node.swipeUpAction
                                MotionSwipeDirection.DOWN -> node.swipeDownAction
                                MotionSwipeDirection.LEFT -> node.swipeLeftAction
                                MotionSwipeDirection.RIGHT -> node.swipeRightAction
                            }
                            if (action != null) {
                                triggered = true
                                change.consume()
                                requestSwipe(action)
                            }
                        }
                    } else if (triggered) {
                        // 已识别为绑定的滑动方向：持续消费，避免同手势连带滚动页面。
                        change.consume()
                    } else {
                        // 该方向未绑定动作：不消费，交还父级滚动。
                        break
                    }
                }
            }
        }

        val sorted = remember(board.items) {
            board.items.sortedWith(
                compareBy<PluginMotionItem> { it.zIndex }.thenBy { it.id },
            )
        }
        val itemRects = remember(sorted, node.layout, rows, cols, boardWidthPx, boardHeightPx, gapPx) {
            buildMap<String, MotionBoardRect>(sorted.size) {
                sorted.forEach { item ->
                    val rawRect = motionBoardItemRect(
                        layout = node.layout,
                        rows = rows,
                        cols = cols,
                        item = item,
                        boardWidthPx = boardWidthPx,
                        boardHeightPx = boardHeightPx,
                        gapPx = gapPx,
                    ) ?: return@forEach
                    put(
                        item.id,
                        if (item.shape == PluginMotionShape.CIRCLE) {
                            motionBoardCenteredSquare(rawRect)
                        } else {
                            rawRect
                        },
                    )
                }
            }
        }
        var activeDrag by remember(node.sourceId) { mutableStateOf<ActiveMotionDrag?>(null) }
        var dragDelta by remember(node.sourceId) { mutableStateOf(Offset.Zero) }
        var pendingDrop by remember(node.sourceId) { mutableStateOf<PendingMotionDrop?>(null) }
        val effectivePendingDrop = pendingDrop?.takeIf { it.boardRef === board }
        LaunchedEffect(board) {
            if (pendingDrop != null && pendingDrop?.boardRef !== board) {
                pendingDrop = null
            }
        }
        LaunchedEffect(pendingDrop) {
            val current = pendingDrop ?: return@LaunchedEffect
            delay(MOTION_PENDING_DROP_TIMEOUT_MS)
            if (pendingDrop === current) {
                pendingDrop = null
            }
        }
        val currentSorted by rememberUpdatedState(sorted)
        val currentItemRects by rememberUpdatedState(itemRects)
        val currentDropAction by rememberUpdatedState(node.dropAction)
        val currentItemAction by rememberUpdatedState(node.itemAction)
        val dragEnabled = node.dropAction != null && !board.locked

        val dragModifier = Modifier.pointerInput(
            node.sourceId,
            dragEnabled,
            rows,
            cols,
            boardWidthPx,
            boardHeightPx,
        ) {
            if (!dragEnabled || boardWidthPx <= 0f || boardHeightPx <= 0f) return@pointerInput
            val touchSlop = viewConfiguration.touchSlop
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val itemsNow = currentSorted
                val rectsNow = currentItemRects
                val hitItem = itemsNow.asReversed().firstOrNull { item ->
                    val rect = rectsNow[item.id] ?: return@firstOrNull false
                    down.position.x >= rect.x && down.position.x <= rect.x + rect.width &&
                        down.position.y >= rect.y && down.position.y <= rect.y + rect.height
                } ?: return@awaitEachGesture
                if (!hitItem.interactive || !hitItem.draggable) return@awaitEachGesture
                val hitRect = rectsNow[hitItem.id] ?: return@awaitEachGesture
                val groupId = hitItem.dragGroupId
                val draggedIds = if (!groupId.isNullOrBlank()) {
                    itemsNow
                        .filter { it.dragGroupId == groupId && it.zIndex >= hitItem.zIndex }
                        .map { it.id }
                        .toSet()
                } else {
                    setOf(hitItem.id)
                }

                var dragging = false
                var latestDelta = Offset.Zero
                var cancelled = false
                val pointerId = down.id
                try {
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                        if (!change.pressed) {
                            if (dragging) change.consume()
                            break
                        }
                        if (change.isConsumed) {
                            cancelled = true
                            break
                        }
                        val delta = change.position - down.position
                        if (!dragging && hypot(delta.x.toDouble(), delta.y.toDouble()) > touchSlop) {
                            dragging = true
                            pendingDrop = null
                            activeDrag = ActiveMotionDrag(hitItem, hitRect, draggedIds)
                        }
                        if (dragging) {
                            change.consume()
                            latestDelta = delta
                            dragDelta = delta
                        }
                    }
                } finally {
                    if (dragging) {
                        if (!cancelled && currentDropAction != null) {
                            pendingDrop = PendingMotionDrop(
                                draggedIds = draggedIds,
                                delta = latestDelta,
                                boardRef = currentBoard,
                            )
                        } else {
                            pendingDrop = null
                        }
                        activeDrag = null
                        dragDelta = Offset.Zero
                    }
                }

                if (dragging && !cancelled) {
                    val dropAction = currentDropAction ?: return@awaitEachGesture
                    val dropCenterX = (hitRect.x + hitRect.width / 2f + latestDelta.x)
                        .coerceIn(0f, boardWidthPx)
                    val dropCenterY = (hitRect.y + hitRect.height / 2f + latestDelta.y)
                        .coerceIn(0f, boardHeightPx)
                    val dropX = (dropCenterX / boardWidthPx).coerceIn(0f, 1f)
                    val dropY = (dropCenterY / boardHeightPx).coerceIn(0f, 1f)
                    val targetCol = (dropX * cols).toInt().coerceIn(0, (cols - 1).coerceAtLeast(0))
                    val targetRow = (dropY * rows).toInt().coerceIn(0, (rows - 1).coerceAtLeast(0))
                    currentTrigger(
                        dropAction,
                        hitItem.params + mapOf(
                            "itemId" to hitItem.id,
                            "row" to hitItem.row.toString(),
                            "col" to hitItem.col.toString(),
                            "targetRow" to targetRow.toString(),
                            "targetCol" to targetCol.toString(),
                            "dropX" to String.format(Locale.US, "%.4f", dropX),
                            "dropY" to String.format(Locale.US, "%.4f", dropY),
                        ),
                    )
                } else if (!cancelled) {
                    val itemAction = currentItemAction ?: return@awaitEachGesture
                    currentTrigger(
                        itemAction,
                        hitItem.params + mapOf(
                            "itemId" to hitItem.id,
                            "row" to hitItem.row.toString(),
                            "col" to hitItem.col.toString(),
                        ),
                    )
                }
            }
        }

        val cellModifier = Modifier.pointerInput(
            node.sourceId,
            board.locked,
            node.cellAction,
            node.layout,
            rows,
            cols,
            board.items,
            boardWidthPx,
            boardHeightPx,
            gapPx,
        ) {
            val action = node.cellAction ?: return@pointerInput
            if (board.locked || node.layout != PluginMotionLayout.GRID) return@pointerInput
            detectTapGestures { position ->
                val hitItem = board.items.any { item ->
                    val rect = motionBoardItemRect(
                        layout = node.layout,
                        rows = rows,
                        cols = cols,
                        item = item,
                        boardWidthPx = boardWidthPx,
                        boardHeightPx = boardHeightPx,
                        gapPx = gapPx,
                    )
                    rect != null &&
                        position.x >= rect.x && position.x <= rect.x + rect.width &&
                        position.y >= rect.y && position.y <= rect.y + rect.height
                }
                if (hitItem) return@detectTapGestures
                val cell = resolveMotionBoardCell(
                    x = position.x,
                    y = position.y,
                    rows = rows,
                    cols = cols,
                    boardWidthPx = boardWidthPx,
                    boardHeightPx = boardHeightPx,
                    gapPx = gapPx,
                ) ?: return@detectTapGestures
                val (row, col) = cell
                currentTrigger(
                    action,
                    mapOf("row" to row.toString(), "col" to col.toString()),
                )
            }
        }

        val immersiveSurface = LocalImmersiveSurface.current
        val boardModifier = Modifier
            .fillMaxWidth()
            .height(boardHeightDp)
            .clip(boardShape)
            .background(
                if (immersiveSurface) {
                    Color(0x66120E0B)
                } else {
                    MaterialTheme.colorScheme.surfaceContainerLow
                },
            )
            .border(
                width = 1.dp,
                color = if (immersiveSurface) {
                    Color(0x44D4A64A)
                } else {
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
                },
                shape = boardShape,
            )
            .semantics {
                contentDescription = board.subtitle.ifBlank { "动效舞台" }
                if (accessibilityActions.isNotEmpty()) {
                    customActions = accessibilityActions
                }
            }
            .then(swipeModifier)
            .then(dragModifier)
            .then(cellModifier)

        val artRepository = LocalPluginArtRepository.current
        val pluginId = identity?.pluginId.orEmpty()
        val pluginVersion = identity?.pluginVersion.orEmpty()
        val backgroundAsset = board.backgroundAsset
        val backgroundBitmap by produceState<ImageBitmap?>(
            initialValue = null,
            pluginId,
            pluginVersion,
            backgroundAsset,
        ) {
            value = if (artRepository != null && pluginId.isNotBlank() && !backgroundAsset.isNullOrBlank()) {
                artRepository.loadMotionBackground(pluginId, pluginVersion, backgroundAsset)
            } else {
                null
            }
        }

        Box(modifier = boardModifier) {
            if (backgroundBitmap != null) {
                Image(
                    bitmap = backgroundBitmap!!,
                    contentDescription = null,
                    contentScale = ContentScale.FillBounds,
                    modifier = Modifier.fillMaxSize(),
                )
            } else if (node.layout == PluginMotionLayout.GRID && node.showEmptyCells) {
                MotionBoardEmptyCells(
                    rows = rows,
                    cols = cols,
                    boardWidthPx = boardWidthPx,
                    boardHeightPx = boardHeightPx,
                    gapPx = gapPx,
                )
            }
            sorted.forEach { item ->
                val rect = itemRects[item.id] ?: return@forEach
                val motion = item.motion ?: board.defaultMotion
                val action = node.itemAction
                val isItemDraggable = dragEnabled && item.interactive && item.draggable
                val canClick = action != null && item.interactive && !board.locked && !isItemDraggable
                val isActivelyDragging = activeDrag?.draggedIds?.contains(item.id) == true
                val isHoldingDrop = !isActivelyDragging &&
                    effectivePendingDrop?.draggedIds?.contains(item.id) == true
                val itemDragOffset = when {
                    isActivelyDragging -> dragDelta
                    isHoldingDrop -> effectivePendingDrop!!.delta
                    else -> Offset.Zero
                }
                key(item.id, motion) {
                    MotionBoardItemView(
                        item = item,
                        rect = rect,
                        motion = motion,
                        durationMs = board.defaultDurationMs,
                        revision = board.revision,
                        clickable = canClick,
                        onClick = if (canClick && action != null) {
                            {
                                currentTrigger(
                                    action,
                                    item.params + mapOf(
                                        "itemId" to item.id,
                                        "row" to item.row.toString(),
                                        "col" to item.col.toString(),
                                    ),
                                )
                            }
                        } else {
                            null
                        },
                        isDragging = isActivelyDragging,
                        isHoldingDrop = isHoldingDrop,
                        dragOffset = itemDragOffset,
                        pluginId = identity?.pluginId.orEmpty(),
                        pluginVersion = identity?.pluginVersion.orEmpty(),
                        reduceMotion = reduceMotion,
                    )
                }
            }
            if (board.edges.isNotEmpty()) {
                val edgeDraggedIds = activeDrag?.draggedIds ?: effectivePendingDrop?.draggedIds.orEmpty()
                val edgeDragOffset = if (activeDrag != null) dragDelta else effectivePendingDrop?.delta ?: Offset.Zero
                MotionBoardEdgesOverlay(
                    edges = board.edges,
                    itemRects = itemRects,
                    draggedIds = edgeDraggedIds,
                    dragOffset = edgeDragOffset,
                )
            }
        }
    }
}

@Composable
private fun MotionBoardEdgesOverlay(
    edges: List<PluginMotionEdge>,
    itemRects: Map<String, MotionBoardRect>,
    draggedIds: Set<String>,
    dragOffset: Offset,
) {
    val density = LocalDensity.current
    val semanticColors = LocalLifeHubSemanticColors.current
    val colorScheme = MaterialTheme.colorScheme

    fun resolveEdgeColor(tone: PluginMotionTone): Color = when (tone) {
        PluginMotionTone.NEGATIVE -> Color(0xFFC62828)
        PluginMotionTone.PRIMARY -> colorScheme.primary
        PluginMotionTone.SECONDARY -> colorScheme.secondary
        PluginMotionTone.TERTIARY -> Color(0xFFD99A26)
        PluginMotionTone.POSITIVE -> semanticColors.positive
        PluginMotionTone.NEUTRAL -> colorScheme.onSurfaceVariant
        PluginMotionTone.MUTED -> colorScheme.outline
    }

    fun anchorFor(id: String): Offset? {
        val rect = itemRects[id] ?: return null
        val dx = if (id in draggedIds) dragOffset.x else 0f
        val dy = if (id in draggedIds) dragOffset.y else 0f
        // 锚点落在卡片上方中央偏下一点（模拟图钉位置）。
        return Offset(
            x = rect.x + rect.width * 0.5f + dx,
            y = rect.y + (rect.height * 0.14f).coerceAtMost(24f) + dy,
        )
    }

    val resolvedEdges = edges.mapNotNull { edge ->
        val start = anchorFor(edge.fromId) ?: return@mapNotNull null
        val end = anchorFor(edge.toId) ?: return@mapNotNull null
        Triple(edge, start, end)
    }
    if (resolvedEdges.isEmpty()) return

    Box(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(50f),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val pinRadius = 5.5.dp.toPx()
            val dashOn = 8.dp.toPx()
            val dashOff = 6.dp.toPx()
            resolvedEdges.forEach { (edge, start, end) ->
                val lineColor = resolveEdgeColor(edge.tone)
                val strokeWidth = edge.strokeWidthDp.coerceIn(1f, 6f).dp.toPx()
                val dist = hypot((end.x - start.x).toDouble(), (end.y - start.y).toDouble()).toFloat()
                // 毛线自然重力微垂（距离越远下垂略大，封顶 22dp）。
                val sag = (dist * 0.08f).coerceIn(4.dp.toPx(), 22.dp.toPx())
                val control = Offset(
                    x = (start.x + end.x) * 0.5f,
                    y = (start.y + end.y) * 0.5f + sag,
                )
                val pathEffect = if (edge.dashed) {
                    PathEffect.dashPathEffect(floatArrayOf(dashOn, dashOff), 0f)
                } else {
                    null
                }
                val shadowPath = Path().apply {
                    moveTo(start.x, start.y + 2.dp.toPx())
                    quadraticTo(control.x, control.y + 3.dp.toPx(), end.x, end.y + 2.dp.toPx())
                }
                drawPath(
                    path = shadowPath,
                    color = Color.Black.copy(alpha = 0.28f),
                    style = Stroke(
                        width = strokeWidth + 1.dp.toPx(),
                        cap = StrokeCap.Round,
                        pathEffect = pathEffect,
                    ),
                )
                val mainPath = Path().apply {
                    moveTo(start.x, start.y)
                    quadraticTo(control.x, control.y, end.x, end.y)
                }
                drawPath(
                    path = mainPath,
                    color = lineColor,
                    style = Stroke(
                        width = strokeWidth,
                        cap = StrokeCap.Round,
                        pathEffect = pathEffect,
                    ),
                )
                // 两端绘制立体感图钉圆点。
                listOf(start, end).forEach { pt ->
                    drawCircle(
                        color = Color.Black.copy(alpha = 0.35f),
                        radius = pinRadius,
                        center = Offset(pt.x + 1.dp.toPx(), pt.y + 1.5.dp.toPx()),
                    )
                    drawCircle(
                        color = lineColor,
                        radius = pinRadius,
                        center = pt,
                    )
                    drawCircle(
                        color = Color.White.copy(alpha = 0.55f),
                        radius = pinRadius * 0.36f,
                        center = Offset(pt.x - pinRadius * 0.25f, pt.y - pinRadius * 0.25f),
                    )
                }
            }
        }
        // 在贝塞尔曲线中点（t = 0.5）绘制连线标签胶囊。
        resolvedEdges.forEach { (edge, start, end) ->
            if (edge.label.isBlank()) return@forEach
            val lineColor = resolveEdgeColor(edge.tone)
            val dist = hypot((end.x - start.x).toDouble(), (end.y - start.y).toDouble()).toFloat()
            val sagPx = with(density) { (dist * 0.08f).coerceIn(4.dp.toPx(), 22.dp.toPx()) }
            val midX = (start.x + end.x) * 0.5f
            val midY = (start.y + end.y) * 0.5f + sagPx * 0.5f
            val estWidthPx = with(density) { (edge.label.length * 11 + 20).dp.toPx() }
            val estHeightPx = with(density) { 22.dp.toPx() }
            Surface(
                modifier = Modifier.offset {
                    IntOffset(
                        x = (midX - estWidthPx * 0.5f).roundToInt(),
                        y = (midY - estHeightPx * 0.5f).roundToInt(),
                    )
                },
                shape = RoundedCornerShape(999.dp),
                color = Color(0xEE1F1916),
                border = BorderStroke(1.dp, lineColor.copy(alpha = 0.85f)),
                shadowElevation = 3.dp,
            ) {
                Text(
                    text = edge.label,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFFFDF6E9),
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun MotionBoardEmptyCells(
    rows: Int,
    cols: Int,
    boardWidthPx: Float,
    boardHeightPx: Float,
    gapPx: Float,
) {
    val fill = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.55f)
    val stroke = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    Canvas(modifier = Modifier.fillMaxSize()) {
        val cellWidth = (boardWidthPx - gapPx * (cols - 1)) / cols
        val cellHeight = (boardHeightPx - gapPx * (rows - 1)) / rows
        if (cellWidth <= 0f || cellHeight <= 0f) return@Canvas
        val radius = CornerRadius(10.dp.toPx())
        val strokeWidth = 1.dp.toPx()
        for (row in 0 until rows) {
            for (col in 0 until cols) {
                val left = col * (cellWidth + gapPx)
                val top = row * (cellHeight + gapPx)
                val size = Size(cellWidth, cellHeight)
                drawRoundRect(
                    color = fill,
                    topLeft = Offset(left, top),
                    size = size,
                    cornerRadius = radius,
                )
                drawRoundRect(
                    color = stroke,
                    topLeft = Offset(left, top),
                    size = size,
                    cornerRadius = radius,
                    style = Stroke(width = strokeWidth),
                )
            }
        }
    }
}

@Composable
private fun MotionBoardItemView(
    item: PluginMotionItem,
    rect: MotionBoardRect,
    motion: PluginMotionStyle,
    durationMs: Int,
    revision: Int,
    clickable: Boolean,
    onClick: (() -> Unit)?,
    isDragging: Boolean,
    isHoldingDrop: Boolean,
    dragOffset: Offset,
    pluginId: String,
    pluginVersion: String,
    reduceMotion: Boolean,
) {
    val density = LocalDensity.current
    val duration = durationMs.coerceIn(
        PluginDataLimits.MIN_MOTION_DURATION_MS,
        PluginDataLimits.MAX_MOTION_DURATION_MS,
    )
    val holdAtDragOffset = isDragging || isHoldingDrop
    val targetOffset = IntOffset(rect.x.roundToInt(), rect.y.roundToInt())
    val effectiveTargetOffset = if (holdAtDragOffset) {
        IntOffset(
            (targetOffset.x + dragOffset.x).roundToInt(),
            (targetOffset.y + dragOffset.y).roundToInt(),
        )
    } else {
        targetOffset
    }
    val dragScale by animateFloatAsState(
        targetValue = if (isDragging && !reduceMotion) 1.04f else 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMedium),
        label = "motionDragScale",
    )
    val widthDp = with(density) { rect.width.toDp() }
    val heightDp = with(density) { rect.height.toDp() }
    val minSideDp = with(density) { min(rect.width, rect.height).toDp() }

    // 新出现元素：弹出 0.55 -> 1。
    val spawnScale = remember { Animatable(1f) }
    LaunchedEffect(item.spawned) {
        if (item.spawned && !reduceMotion) {
            spawnScale.snapTo(0.55f)
            spawnScale.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = 0.62f,
                    stiffness = Spring.StiffnessMediumLow,
                ),
            )
        } else {
            spawnScale.snapTo(1f)
        }
    }

    // 合并/触发变化：以 revision 为 key 播放 1 -> 1.14 -> 1 脉冲。
    val pulseScale = remember { Animatable(1f) }
    LaunchedEffect(revision, item.merged) {
        if (item.merged && !reduceMotion) {
            pulseScale.snapTo(1f)
            pulseScale.animateTo(
                targetValue = 1.14f,
                animationSpec = tween(
                    durationMillis = (duration / 2).coerceAtLeast(
                        PluginDataLimits.MIN_MOTION_DURATION_MS,
                    ),
                    easing = FastOutSlowInEasing,
                ),
            )
            pulseScale.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = 0.6f,
                    stiffness = Spring.StiffnessMediumLow,
                ),
            )
        } else {
            pulseScale.snapTo(1f)
        }
    }

    var offset = effectiveTargetOffset
    var extraScale = 1f
    var alpha = 1f

    when (motion) {
        PluginMotionStyle.SLIDE -> {
            val animated by animateIntOffsetAsState(
                targetValue = effectiveTargetOffset,
                animationSpec = if (holdAtDragOffset || reduceMotion) {
                    snap()
                } else {
                    tween(durationMillis = duration, easing = FastOutSlowInEasing)
                },
                label = "motionSlide",
            )
            offset = animated
        }

        PluginMotionStyle.SPRING -> {
            val animated by animateIntOffsetAsState(
                targetValue = effectiveTargetOffset,
                animationSpec = if (holdAtDragOffset || reduceMotion) {
                    snap()
                } else {
                    spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow)
                },
                label = "motionSpring",
            )
            offset = animated
        }

        PluginMotionStyle.FADE_SCALE -> {
            val pop = remember { Animatable(1f) }
            LaunchedEffect(targetOffset, revision) {
                if (reduceMotion) {
                    pop.snapTo(1f)
                } else {
                    pop.snapTo(0.75f)
                    pop.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(
                            durationMillis = duration,
                            easing = FastOutSlowInEasing,
                        ),
                    )
                }
            }
            extraScale = pop.value
            alpha = ((pop.value - 0.75f) / 0.25f).coerceIn(0f, 1f)
        }

        PluginMotionStyle.ARC -> {
            val progress = remember { Animatable(1f) }
            var from by remember { mutableStateOf(targetOffset) }
            var to by remember { mutableStateOf(targetOffset) }
            var arcHeight by remember { mutableFloatStateOf(0f) }
            val maxArc = with(density) { 48.dp.toPx() }
            LaunchedEffect(targetOffset) {
                if (targetOffset == to) return@LaunchedEffect
                // 动画中途被打断时从当前视觉位置重新起跳，避免瞬间回跳。
                val currentT = progress.value
                val currentX = from.x + (to.x - from.x) * currentT
                val currentY = from.y + (to.y - from.y) * currentT -
                    sin(currentT * PI).toFloat() * arcHeight
                from = IntOffset(currentX.roundToInt(), currentY.roundToInt())
                to = targetOffset
                val distance = hypot(
                    (to.x - from.x).toDouble(),
                    (to.y - from.y).toDouble(),
                ).toFloat()
                arcHeight = min(distance * 0.28f, maxArc)
                if (reduceMotion) {
                    progress.snapTo(1f)
                } else {
                    progress.snapTo(0f)
                    progress.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(
                            durationMillis = duration,
                            easing = FastOutSlowInEasing,
                        ),
                    )
                }
            }
            val t = progress.value
            val x = from.x + (to.x - from.x) * t
            val y = from.y + (to.y - from.y) * t - sin(t * PI).toFloat() * arcHeight
            if (holdAtDragOffset) {
                from = effectiveTargetOffset
                to = effectiveTargetOffset
                offset = effectiveTargetOffset
            } else {
                offset = IntOffset(x.roundToInt(), y.roundToInt())
            }
        }
    }

    MotionBoardItemFace(
        item = item,
        widthDp = widthDp,
        heightDp = heightDp,
        offset = offset,
        scale = spawnScale.value * pulseScale.value * extraScale * dragScale,
        alpha = alpha,
        clickable = clickable,
        onClick = onClick,
        isDragging = holdAtDragOffset,
        pluginId = pluginId,
        pluginVersion = pluginVersion,
        minSideDp = minSideDp,
    )
}

@Composable
private fun MotionBoardItemFace(
    item: PluginMotionItem,
    widthDp: Dp,
    heightDp: Dp,
    offset: IntOffset,
    scale: Float,
    alpha: Float,
    clickable: Boolean,
    onClick: (() -> Unit)?,
    isDragging: Boolean,
    pluginId: String,
    pluginVersion: String,
    minSideDp: Dp,
) {
    val artRepository = LocalPluginArtRepository.current
    val artAsset = item.artAsset
    val bitmap by produceState<ImageBitmap?>(
        initialValue = null,
        pluginId,
        pluginVersion,
        artAsset,
    ) {
        value = if (artRepository != null && pluginId.isNotBlank() && !artAsset.isNullOrBlank()) {
            artRepository.loadMotionAsset(pluginId, pluginVersion, artAsset)
        } else {
            null
        }
    }
    val isCard = item.shape == PluginMotionShape.CARD
    val shape = when (item.shape) {
        PluginMotionShape.ROUNDED_RECT -> RoundedCornerShape(12.dp)
        PluginMotionShape.CIRCLE -> CircleShape
        PluginMotionShape.PILL -> RoundedCornerShape(percent = 50)
        PluginMotionShape.CARD -> RoundedCornerShape(if (bitmap != null) 8.dp else 14.dp)
    }
    val roles = motionToneRoles(item.tone)
    val level = item.level.coerceIn(0, PluginDataLimits.MAX_MOTION_LEVEL)
    val levelRatio = level / PluginDataLimits.MAX_MOTION_LEVEL.toFloat()
    val (container, contentColor) = motionBoardItemColors(
        container = roles.container,
        content = roles.content,
        accent = roles.accent,
        level = level,
    )
    val borderColor = lerp(roles.border, roles.accent, 0.25f + 0.65f * levelRatio)
    val border = when {
        level >= 10 -> BorderStroke(2.dp, borderColor)
        bitmap != null -> null
        isCard || level > 0 -> BorderStroke(1.dp, borderColor)
        else -> null
    }
    val description = item.label.ifBlank { item.subLabel }
        .ifBlank { item.leadingText }
        .ifBlank { item.id }

    val resolvedSurfaceColor = when {
        bitmap == null -> container
        level == 0 -> Color.Transparent
        else -> container.copy(alpha = 0.28f)
    }

    Surface(
        modifier = Modifier
            .zIndex(if (isDragging) 1000f + item.zIndex else item.zIndex.toFloat())
            .offset { offset }
            .size(widthDp, heightDp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                rotationZ = item.rotation
                this.alpha = alpha
            },
        shape = shape,
        color = resolvedSurfaceColor,
        contentColor = contentColor,
        border = border,
        shadowElevation = when {
            isDragging -> 10.dp
            isCard && bitmap == null -> 2.dp
            else -> 0.dp
        },
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (clickable && onClick != null) {
                        Modifier.clickable(role = Role.Button, onClick = onClick)
                    } else {
                        Modifier
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (bitmap != null) {
                Image(
                    bitmap = bitmap!!,
                    contentDescription = description,
                    contentScale = if (item.overlayLabels) ContentScale.FillBounds else ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(if (isCard || item.overlayLabels) 0.dp else 2.dp),
                )
                if (item.overlayLabels && (item.label.isNotBlank() || item.subLabel.isNotBlank())) {
                    val overlayTextColor = if (item.tone == PluginMotionTone.MUTED) {
                        Color(0xFFF3EAD8)
                    } else {
                        Color(0xFF231B15)
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 8.dp, vertical = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        if (item.leadingText.isNotBlank()) {
                            Text(
                                text = item.leadingText,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (item.tone == PluginMotionTone.NEGATIVE) {
                                    Color(0xFFB71C1C)
                                } else {
                                    overlayTextColor.copy(alpha = 0.72f)
                                },
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                            )
                        }
                        if (item.label.isNotBlank()) {
                            Text(
                                text = item.label,
                                style = MaterialTheme.typography.labelMedium,
                                color = overlayTextColor,
                                fontWeight = FontWeight.Bold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                            )
                        }
                        if (item.subLabel.isNotBlank()) {
                            Text(
                                text = item.subLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = overlayTextColor.copy(alpha = 0.76f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            } else {
                MotionBoardItemFallback(item = item, minSideDp = minSideDp)
            }
        }
    }
}

@Composable
private fun MotionBoardItemFallback(
    item: PluginMotionItem,
    minSideDp: Dp,
) {
    val side = minSideDp.value.coerceAtLeast(0f)
    val labelSize = motionBoardLabelSizeSp(
        minSideDp = side,
        labelLength = item.label.length,
        hasSubLabel = item.subLabel.isNotBlank(),
    )
    val subLabelSize = (side * 0.18f).coerceIn(8f, 12f)
    val leadingSize = (side * 0.32f).coerceIn(10f, 26f)
    val hasLabel = item.label.isNotBlank()
    val hasLeading = item.leadingText.isNotBlank()

    Column(
        modifier = Modifier.padding(2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (hasLeading) {
            Text(
                text = item.leadingText,
                fontSize = if (hasLabel) {
                    leadingSize.sp
                } else {
                    (side * 0.5f).coerceIn(14f, 40f).sp
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
        if (hasLabel) {
            Text(
                text = item.label,
                fontSize = labelSize.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
        if (item.subLabel.isNotBlank()) {
            Text(
                text = item.subLabel,
                fontSize = subLabelSize.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                color = LocalContentColor.current.copy(alpha = 0.78f),
            )
        }
    }
}

private data class MotionToneRoles(
    val container: Color,
    val content: Color,
    val accent: Color,
    val border: Color,
)

/** 色调仅映射到宿主语义色角色，不接受插件自定义色值。 */
@Composable
private fun motionToneRoles(tone: PluginMotionTone): MotionToneRoles {
    val scheme = MaterialTheme.colorScheme
    return when (tone) {
        PluginMotionTone.NEUTRAL -> MotionToneRoles(
            container = scheme.surfaceContainerHighest,
            content = scheme.onSurface,
            accent = scheme.outline,
            border = scheme.outlineVariant,
        )

        PluginMotionTone.PRIMARY -> MotionToneRoles(
            container = scheme.primaryContainer,
            content = scheme.onPrimaryContainer,
            accent = scheme.primary,
            border = scheme.outlineVariant,
        )

        PluginMotionTone.SECONDARY -> MotionToneRoles(
            container = scheme.secondaryContainer,
            content = scheme.onSecondaryContainer,
            accent = scheme.secondary,
            border = scheme.outlineVariant,
        )

        PluginMotionTone.TERTIARY -> MotionToneRoles(
            container = scheme.tertiaryContainer,
            content = scheme.onTertiaryContainer,
            accent = scheme.tertiary,
            border = scheme.outlineVariant,
        )

        PluginMotionTone.POSITIVE -> {
            val positive = LocalLifeHubSemanticColors.current.positive
            MotionToneRoles(
                container = positive.copy(alpha = 0.16f)
                    .compositeOver(scheme.surfaceContainerHigh),
                content = positive,
                accent = positive,
                border = scheme.outlineVariant,
            )
        }

        PluginMotionTone.NEGATIVE -> MotionToneRoles(
            container = scheme.errorContainer,
            content = scheme.onErrorContainer,
            accent = scheme.error,
            border = scheme.outlineVariant,
        )

        PluginMotionTone.MUTED -> MotionToneRoles(
            container = scheme.surfaceVariant,
            content = scheme.onSurfaceVariant,
            accent = scheme.outline,
            border = scheme.outlineVariant,
        )
    }
}
