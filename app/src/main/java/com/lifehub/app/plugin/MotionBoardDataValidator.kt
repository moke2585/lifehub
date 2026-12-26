package com.lifehub.app.plugin

import com.lifehub.pluginapi.PluginArtLimits
import com.lifehub.pluginapi.PluginBookData
import com.lifehub.pluginapi.PluginBookPage
import com.lifehub.pluginapi.PluginBookSticker
import com.lifehub.pluginapi.PluginDataLimits
import com.lifehub.pluginapi.PluginMotionBoardData
import com.lifehub.pluginapi.PluginMotionEdge
import com.lifehub.pluginapi.PluginMotionItem
import com.lifehub.pluginapi.PluginMotionLayout
import com.lifehub.pluginapi.PluginPathRules
import com.lifehub.pluginapi.PluginSchemaLimits

private val MOTION_PARAM_KEY_PATTERN = Regex("^[a-zA-Z][a-zA-Z0-9_]{0,63}$")

/**
 * motionBoard 运行时数据校验与安全降级（纯函数，便于单测）。
 *
 * 与其它数据源的“超限抛错”不同，舞台上的单个异常元素不应拖垮整个页面：
 * 非法元素被丢弃，可修正字段（时长、level、文本、尺寸比例、资源路径）就地降级。
 */
internal fun validateMotionBoardData(data: PluginMotionBoardData?): PluginMotionBoardData? {
    if (data == null) return null
    val maxSide = PluginDataLimits.MAX_MOTION_BOARD_SIDE
    val rows = data.rows.coerceIn(1, maxSide)
    val cols = data.cols.coerceIn(1, maxSide)
    val duration = data.defaultDurationMs.coerceIn(
        PluginDataLimits.MIN_MOTION_DURATION_MS,
        PluginDataLimits.MAX_MOTION_DURATION_MS,
    )
    val seenIds = HashSet<String>()
    val items = ArrayList<PluginMotionItem>()
    for (raw in data.items) {
        if (items.size >= PluginDataLimits.MAX_MOTION_ITEMS) break
        val id = raw.id.trim()
        if (id.isEmpty() || !seenIds.add(id)) continue

        if (data.layout == PluginMotionLayout.GRID) {
            val rowSpan = raw.rowSpan
            val colSpan = raw.colSpan
            if (raw.row < 0 || raw.col < 0 || rowSpan < 1 || colSpan < 1) continue
            if (raw.row + rowSpan > rows || raw.col + colSpan > cols) continue
        } else {
            if (!raw.x.isFinite() || !raw.y.isFinite()) continue
            if (raw.x !in 0f..1f || raw.y !in 0f..1f) continue
        }

        val widthFraction = raw.widthFraction?.takeIf { it.isFinite() && it > 0f && it <= 1f }
        val heightFraction = raw.heightFraction?.takeIf { it.isFinite() && it > 0f && it <= 1f }
        items += raw.copy(
            id = id,
            widthFraction = widthFraction,
            heightFraction = heightFraction,
            label = raw.label.take(PluginDataLimits.MAX_MOTION_LABEL_LENGTH),
            subLabel = raw.subLabel.take(PluginDataLimits.MAX_MOTION_SUB_LABEL_LENGTH),
            // artAsset 缺失、非法或损坏时由渲染器静默回退 leadingText / label。
            leadingText = raw.leadingText.take(PluginDataLimits.MAX_MOTION_LABEL_LENGTH),
            artAsset = raw.artAsset?.takeIf(::isSafeMotionAssetPath),
            level = raw.level.coerceIn(0, PluginDataLimits.MAX_MOTION_LEVEL),
            rotation = raw.rotation.takeIf { it.isFinite() }?.coerceIn(-180f, 180f) ?: 0f,
            params = sanitizeMotionParams(raw.params),
        )
    }
    val seenEdgeIds = HashSet<String>()
    val edges = ArrayList<PluginMotionEdge>()
    for (rawEdge in data.edges) {
        if (edges.size >= PluginDataLimits.MAX_MOTION_EDGES) break
        val edgeId = rawEdge.id.trim()
        val fromId = rawEdge.fromId.trim()
        val toId = rawEdge.toId.trim()
        if (edgeId.isEmpty() || !seenEdgeIds.add(edgeId)) continue
        if (fromId.isEmpty() || toId.isEmpty() || fromId == toId) continue
        if (fromId !in seenIds || toId !in seenIds) continue
        edges += rawEdge.copy(
            id = edgeId,
            fromId = fromId,
            toId = toId,
            label = rawEdge.label.trim().take(PluginDataLimits.MAX_MOTION_EDGE_LABEL_LENGTH),
            strokeWidthDp = rawEdge.strokeWidthDp.takeIf { it.isFinite() }?.coerceIn(1f, 6f) ?: 2.5f,
        )
    }
    return data.copy(
        rows = rows,
        cols = cols,
        items = items,
        edges = edges,
        subtitle = data.subtitle.take(PluginDataLimits.MAX_TEXT_LENGTH),
        revision = data.revision.coerceAtLeast(0),
        defaultDurationMs = duration,
        backgroundAsset = data.backgroundAsset?.takeIf(::isSafeMotionAssetPath),
    )
}

/** artAsset 必须同时通过相对路径安全校验与小写 PNG/WebP 后缀校验。 */
internal fun isSafeMotionAssetPath(path: String?): Boolean {
    if (path.isNullOrBlank()) return false
    return PluginPathRules.isSafeAssetPath(path) && PluginArtLimits.hasAllowedExtension(path)
}

private fun sanitizeMotionParams(params: Map<String, String>): Map<String, String> {
    if (params.isEmpty()) return emptyMap()
    val sanitized = LinkedHashMap<String, String>()
    for ((key, value) in params) {
        if (sanitized.size >= PluginSchemaLimits.MAX_ACTION_PARAMS) break
        if (!MOTION_PARAM_KEY_PATTERN.matches(key)) continue
        sanitized[key] = value.take(PluginDataLimits.MAX_TEXT_LENGTH)
    }
    return sanitized
}

/**
 * bookReader 运行时数据校验与安全降级：不合法的图片路径静默回退，超限页数或贴纸截断。
 */
internal fun validateBookData(data: PluginBookData?): PluginBookData? {
    if (data == null) return null
    val pages = data.pages
        .take(PluginDataLimits.MAX_BOOK_PAGES)
        .mapNotNull { page ->
            val id = page.id.trim()
            if (id.isEmpty()) return@mapNotNull null
            val seenStickers = HashSet<String>()
            val stickers = page.stickers
                .take(PluginDataLimits.MAX_BOOK_STICKERS_PER_PAGE)
                .mapNotNull { sticker ->
                    val sid = sticker.id.trim()
                    if (sid.isEmpty() || !seenStickers.add(sid)) return@mapNotNull null
                    if (!isSafeMotionAssetPath(sticker.artAsset)) return@mapNotNull null
                    val x = sticker.x.takeIf { it.isFinite() }?.coerceIn(0.02f, 0.98f) ?: 0.5f
                    val y = sticker.y.takeIf { it.isFinite() }?.coerceIn(0.02f, 0.98f) ?: 0.5f
                    val w = sticker.widthFraction.takeIf { it.isFinite() }?.coerceIn(0.06f, 0.6f) ?: 0.18f
                    val rot = sticker.rotation.takeIf { it.isFinite() }?.coerceIn(-180f, 180f) ?: 0f
                    PluginBookSticker(
                        id = sid,
                        artAsset = sticker.artAsset,
                        x = x,
                        y = y,
                        widthFraction = w,
                        rotation = rot,
                    )
                }
            PluginBookPage(
                id = id,
                paperAsset = page.paperAsset?.takeIf(::isSafeMotionAssetPath),
                headerArtAsset = page.headerArtAsset?.takeIf(::isSafeMotionAssetPath),
                dateStamp = page.dateStamp.take(80),
                badge = page.badge.take(40),
                title = page.title.take(120),
                subtitle = page.subtitle.take(200),
                body = page.body.take(PluginDataLimits.MAX_BOOK_BODY_LENGTH),
                footer = page.footer.take(120),
                tags = page.tags.take(10).map { it.take(32) },
                stickers = stickers,
                actions = page.actions.take(PluginDataLimits.MAX_ACTIONS_PER_ITEM),
            )
        }
    val maxPageIndex = pages.size
    return data.copy(
        title = data.title.take(80),
        subtitle = data.subtitle.take(160),
        deskAsset = data.deskAsset?.takeIf(::isSafeMotionAssetPath),
        coverAsset = data.coverAsset?.takeIf(::isSafeMotionAssetPath),
        coverBadge = data.coverBadge.take(40),
        initialPageIndex = data.initialPageIndex.coerceIn(0, maxPageIndex),
        pages = pages,
    )
}
