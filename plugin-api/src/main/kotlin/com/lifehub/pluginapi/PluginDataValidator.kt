package com.lifehub.pluginapi

/**
 * 宿主与插件测试共用的 [PluginDataResult] 同源校验器。
 *
 * 将运行期数据限额校验与安全降级规则收口到 `plugin-api`，确保插件在 JVM 单元测试中
 * 执行的契约检查与宿主真机运行时完全一致，杜绝“单测全绿、装机超限崩溃”的漂移。
 */
object PluginDataValidator {
    private val motionParamKeyPattern = Regex("^[a-zA-Z][a-zA-Z0-9_]{0,63}$")

    /**
     * 校验并返回经安全降级后的 [PluginDataResult]；若违反硬性协议限额则抛出 [IllegalArgumentException]。
     */
    fun validate(result: PluginDataResult): PluginDataResult {
        if (result.items.size > PluginDataLimits.MAX_ITEMS) {
            throw IllegalArgumentException("数据源条目数量超过上限 ${PluginDataLimits.MAX_ITEMS}")
        }
        if (result.metrics.size > PluginDataLimits.MAX_METRICS) {
            throw IllegalArgumentException("数据源指标数量超过上限 ${PluginDataLimits.MAX_METRICS}")
        }
        if (result.bars.size > PluginDataLimits.MAX_BARS) {
            throw IllegalArgumentException("数据源柱状图数量超过上限 ${PluginDataLimits.MAX_BARS}")
        }
        if (result.segments.size > PluginDataLimits.MAX_SEGMENTS) {
            throw IllegalArgumentException("数据源环图分类数量超过上限 ${PluginDataLimits.MAX_SEGMENTS}")
        }
        if (result.chartTotal.length > PluginDataLimits.MAX_TEXT_LENGTH) {
            throw IllegalArgumentException("数据源图表总额过长")
        }
        result.segments.forEach { segment ->
            require(segment.label.isNotBlank()) { "环图分类缺少标签" }
            require(segment.label.length <= PluginDataLimits.MAX_TEXT_LENGTH) { "环图分类标签过长" }
            require(segment.value.length <= PluginDataLimits.MAX_TEXT_LENGTH) { "环图分类数值过长" }
            require(segment.ratio in 0f..1f) { "环图分类比例必须在 0..1" }
        }
        if (result.periodLabel.length > PluginDataLimits.MAX_TEXT_LENGTH) {
            throw IllegalArgumentException("数据源周期标签过长")
        }
        result.qrCode?.let { qr ->
            if (qr.payload.length > PluginDataLimits.MAX_QR_PAYLOAD_LENGTH) {
                throw IllegalArgumentException("二维码内容超过上限 ${PluginDataLimits.MAX_QR_PAYLOAD_LENGTH}")
            }
            if (qr.label.length > PluginDataLimits.MAX_QR_LABEL_LENGTH) {
                throw IllegalArgumentException("二维码标题超过上限 ${PluginDataLimits.MAX_QR_LABEL_LENGTH}")
            }
            if (qr.hint.length > PluginDataLimits.MAX_QR_HINT_LENGTH) {
                throw IllegalArgumentException("二维码说明超过上限 ${PluginDataLimits.MAX_QR_HINT_LENGTH}")
            }
        }
        result.bars.forEach { bar ->
            require(bar.label.isNotBlank()) { "柱状图条目缺少标签" }
            require(bar.label.length <= PluginDataLimits.MAX_TEXT_LENGTH) { "柱状图标签过长" }
            require(bar.value.length <= PluginDataLimits.MAX_TEXT_LENGTH) { "柱状图数值过长" }
            require(bar.ratio in 0f..1f) { "柱状图比例必须在 0..1" }
        }
        result.metrics.forEach { metric ->
            require(metric.label.isNotBlank()) { "数据源指标缺少标签" }
            require(metric.label.length <= PluginDataLimits.MAX_TEXT_LENGTH) { "数据源指标标签过长" }
            require(metric.value.length <= PluginDataLimits.MAX_TEXT_LENGTH) { "数据源指标值过长" }
            val ratio = metric.ratio
            require(ratio == null || ratio in 0f..1f) { "数据源指标比例必须在 0..1" }
            val consumedRatio = metric.consumedRatio
            require(consumedRatio == null || consumedRatio in 0f..1f) {
                "数据源指标已用比例必须在 0..1"
            }
        }
        result.items.forEach { item ->
            require(item.id.isNotBlank()) { "数据源条目缺少 id" }
            require(item.title.length <= PluginDataLimits.MAX_TEXT_LENGTH) { "数据源条目标题过长" }
            require(item.subtitle.length <= PluginDataLimits.MAX_TEXT_LENGTH) { "数据源条目副标题过长" }
            require(item.trailing.length <= PluginDataLimits.MAX_TEXT_LENGTH) { "数据源条目尾部文本过长" }
            require(item.leadingText.length <= PluginDataLimits.MAX_TEXT_LENGTH) { "数据源条目图标文本过长" }
            require(item.groupTitle.length <= PluginDataLimits.MAX_TEXT_LENGTH) { "数据源条目分组标题过长" }
            require(item.groupTotal.length <= PluginDataLimits.MAX_TEXT_LENGTH) { "数据源条目分组总额过长" }
            validateItemPresentation(item)
            require(item.actions.size <= PluginDataLimits.MAX_ACTIONS_PER_ITEM) {
                "数据源条目动作数量超过上限 ${PluginDataLimits.MAX_ACTIONS_PER_ITEM}"
            }
            item.actions.forEach { action ->
                require(action.label.isNotBlank()) { "数据源动作缺少文案" }
                require(action.label.length <= 80) { "数据源动作文案过长" }
            }
        }
        result.geo?.let { geo ->
            require(geo.aspectRatio in 0.2f..5f) { "地图宽高比必须在 0.2..5" }
            require(geo.regions.size <= PluginDataLimits.MAX_GEO_REGIONS) {
                "地图区域数量超过上限 ${PluginDataLimits.MAX_GEO_REGIONS}"
            }
            var pointCount = 0
            geo.regions.forEach { region ->
                require(region.id.isNotBlank()) { "地图区域缺少 id" }
                require(region.name.length <= PluginDataLimits.MAX_TEXT_LENGTH) { "地图区域名称过长" }
                require(region.label.length <= PluginDataLimits.MAX_TEXT_LENGTH) { "地图标签过长" }
                require(region.params.size <= 20) { "地图区域参数过多" }
                region.params.forEach { (key, value) ->
                    require(key.isNotBlank() && key.length <= 64) { "地图区域参数名过长" }
                    require(value.length <= PluginDataLimits.MAX_TEXT_LENGTH) {
                        "地图区域参数 $key 过长"
                    }
                }
                require(region.rings.size <= 4_000) { "地图区域多边形数量过多" }
                region.rings.forEach { ring ->
                    ring.forEach { point ->
                        require(point.x in 0f..1f && point.y in 0f..1f) {
                            "地图坐标必须位于 0..1"
                        }
                    }
                    pointCount += ring.size
                }
            }
            require(pointCount <= PluginDataLimits.MAX_GEO_POINTS) {
                "地图坐标点数量 $pointCount 超过上限 ${PluginDataLimits.MAX_GEO_POINTS}"
            }
        }
        result.calendar?.let { calendar ->
            require(calendar.month.isNotBlank()) { "月历缺少月份" }
            require(calendar.weekdays.size == 7) { "月历星期表头必须是 7 项" }
            require(calendar.days.size <= PluginDataLimits.MAX_CALENDAR_DAYS) {
                "月历日期数量超过上限 ${PluginDataLimits.MAX_CALENDAR_DAYS}"
            }
            require(calendar.legend.size <= PluginDataLimits.MAX_CALENDAR_LEGEND) {
                "月历图例数量超过上限 ${PluginDataLimits.MAX_CALENDAR_LEGEND}"
            }
            calendar.days.forEach { day ->
                require(day.date.isNotBlank()) { "月历日期缺少 date" }
                require(day.day in 1..31) { "月历日期必须在 1..31" }
                require(day.label.length <= PluginDataLimits.MAX_TEXT_LENGTH) { "月历日期描述过长" }
                require(day.marks.size <= PluginDataLimits.MAX_CALENDAR_MARKS_PER_DAY) {
                    "月历单日标记数量超过上限 ${PluginDataLimits.MAX_CALENDAR_MARKS_PER_DAY}"
                }
                day.marks.forEach { mark ->
                    require(mark.label.length <= PluginDataLimits.MAX_TEXT_LENGTH) {
                        "月历标记描述过长"
                    }
                }
            }
            calendar.legend.forEach { entry ->
                require(entry.label.isNotBlank()) { "月历图例缺少文案" }
                require(entry.label.length <= PluginDataLimits.MAX_TEXT_LENGTH) { "月历图例文案过长" }
            }
        }
        result.primaryAction?.let { action ->
            require(action.label.isNotBlank()) { "主行动缺少文案" }
            require(action.label.length <= 80) { "主行动文案过长" }
        }
        validateFieldValues(result.fieldValues)
        validateWebPayload(result.webPayload)
        val sanitizedItems = result.items.map { item ->
            val safeCover = item.coverAsset?.takeIf(::isSafeMotionAssetPath)
            val safeLeading = item.leadingArtAsset?.takeIf(::isSafeMotionAssetPath)
            if (safeCover == item.coverAsset && safeLeading == item.leadingArtAsset) {
                item
            } else {
                item.copy(coverAsset = safeCover, leadingArtAsset = safeLeading)
            }
        }
        return result.copy(
            items = sanitizedItems,
            motionBoard = validateMotionBoardData(result.motionBoard),
            book = validateBookData(result.book),
        )
    }

    /** v2 卡片展示字段校验。 */
    fun validateItemPresentation(item: PluginDataItem) {
        require(item.badge.length <= 24) { "数据源条目徽标过长" }
        val progress = item.progress
        require(progress == null || (progress.isFinite() && progress in 0f..1f)) {
            "数据源条目进度必须在 0..1"
        }
        require(item.progressLabel.length <= 80) { "数据源条目进度文案过长" }
    }

    /** 数据源回填输入值的限额校验。 */
    fun validateFieldValues(fieldValues: Map<String, String>) {
        require(fieldValues.size <= PluginDataLimits.MAX_FIELD_VALUES) {
            "数据源回填输入数量超过上限 ${PluginDataLimits.MAX_FIELD_VALUES}"
        }
        fieldValues.forEach { (key, value) ->
            require(key.isNotBlank() && key.length <= 64) { "数据源回填输入名过长" }
            require(value.length <= PluginDataLimits.MAX_TEXT_LENGTH) {
                "数据源回填输入值过长（key=$key, length=${value.length}, max=${PluginDataLimits.MAX_TEXT_LENGTH}）"
            }
        }
    }

    /** webStage 专用大容量载荷限额校验。 */
    fun validateWebPayload(webPayload: String?) {
        if (webPayload == null) return
        require(webPayload.length <= PluginDataLimits.MAX_WEB_PAYLOAD_LENGTH) {
            "webStage 载荷长度超过上限 ${PluginDataLimits.MAX_WEB_PAYLOAD_LENGTH}"
        }
    }

    /** artAsset 必须同时通过相对路径安全校验与小写 PNG/WebP 后缀校验。 */
    fun isSafeMotionAssetPath(path: String?): Boolean {
        if (path.isNullOrBlank()) return false
        return PluginPathRules.isSafeAssetPath(path) && PluginArtLimits.hasAllowedExtension(path)
    }

    /** motionBoard 运行时数据校验与安全降级。 */
    fun validateMotionBoardData(data: PluginMotionBoardData?): PluginMotionBoardData? {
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

    /** bookReader 运行时数据校验与安全降级。 */
    fun validateBookData(data: PluginBookData?): PluginBookData? {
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

    private fun sanitizeMotionParams(params: Map<String, String>): Map<String, String> {
        if (params.isEmpty()) return emptyMap()
        val sanitized = LinkedHashMap<String, String>()
        for ((key, value) in params) {
            if (sanitized.size >= PluginSchemaLimits.MAX_ACTION_PARAMS) break
            if (!motionParamKeyPattern.matches(key)) continue
            sanitized[key] = value.take(PluginDataLimits.MAX_TEXT_LENGTH)
        }
        return sanitized
    }
}
