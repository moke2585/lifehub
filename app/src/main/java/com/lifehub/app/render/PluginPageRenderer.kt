package com.lifehub.app.render

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.AnchoredDraggableState
import androidx.compose.foundation.gestures.DraggableAnchors
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.TargetedFlingBehavior
import androidx.compose.foundation.gestures.anchoredDraggable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.ImageBitmap
import com.lifehub.app.plugin.art.LocalPluginArtRepository
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp as lerpColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp as lerpFloat
import com.lifehub.app.R
import com.lifehub.app.ui.theme.LifeHubElevation
import com.lifehub.app.ui.theme.LifeHubExpressiveShapes
import com.lifehub.app.ui.theme.LifeHubMotion
import com.lifehub.app.ui.theme.LifeHubPrimaryButton
import com.lifehub.app.ui.theme.LifeHubProgressBar
import com.lifehub.app.ui.theme.LifeHubSizes
import com.lifehub.app.ui.theme.LifeHubSpacing
import com.lifehub.app.ui.theme.LifeHubSwitch
import com.lifehub.app.ui.theme.LifeHubTheme
import com.lifehub.app.ui.theme.LifeHubType
import com.lifehub.app.ui.theme.LocalLifeHubChartColors
import com.lifehub.app.ui.theme.LocalLifeHubSemanticColors
import com.lifehub.app.ui.theme.LocalReduceMotion
import com.lifehub.app.ui.theme.rememberAnimatedNumericText
import com.lifehub.app.ui.theme.pressScale
import com.lifehub.app.ui.theme.rememberPressScale
import com.lifehub.pluginapi.PluginAction
import com.lifehub.pluginapi.PluginActionRequest
import com.lifehub.pluginapi.PluginActionResult
import com.lifehub.pluginapi.PluginBannerTone
import com.lifehub.pluginapi.PluginBar
import com.lifehub.pluginapi.PluginButtonEmphasis
import com.lifehub.pluginapi.PluginCalendarData
import com.lifehub.pluginapi.PluginCalendarDay
import com.lifehub.pluginapi.PluginCalendarLegend
import com.lifehub.pluginapi.PluginCalendarMark
import com.lifehub.pluginapi.PluginCalendarMarkStyle
import com.lifehub.pluginapi.PluginCalendarTone
import com.lifehub.pluginapi.PluginConfirmDialog
import com.lifehub.pluginapi.PluginDataItem
import com.lifehub.pluginapi.PluginDataLimits
import com.lifehub.pluginapi.PluginDataResult
import com.lifehub.pluginapi.PluginDataTone
import com.lifehub.pluginapi.PluginGeoLevel
import com.lifehub.pluginapi.PluginGeoMapData
import com.lifehub.pluginapi.PluginGeoPoint
import com.lifehub.pluginapi.PluginGeoRegion
import com.lifehub.pluginapi.PluginInputKind
import com.lifehub.pluginapi.PluginInputValidation
import com.lifehub.pluginapi.PluginKeyValueItem
import com.lifehub.pluginapi.PluginListItem
import com.lifehub.pluginapi.PluginMetric
import com.lifehub.pluginapi.PluginNode
import com.lifehub.pluginapi.PluginPageDocument
import com.lifehub.pluginapi.PluginPageFields
import com.lifehub.pluginapi.PluginPatternSafety
import com.lifehub.pluginapi.PluginRefreshRequest
import com.lifehub.pluginapi.PluginSelectorIcons
import com.lifehub.pluginapi.PluginSwipeDefaults
import com.lifehub.pluginapi.collectFieldIds
import com.lifehub.pluginapi.evaluate
import com.lifehub.pluginapi.filterVisibleParams
import com.lifehub.pluginapi.prunedNodes
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** 页面已有周期导航时，指标卡不再重复显示同一个周期标签。 */
private val LocalMetricPeriodLabel = compositionLocalOf { true }

/** 宽屏单页布局：独立成行的按钮不再拉满整行，表单控件保持可读宽度。 */
private val LocalPluginWideLayout = compositionLocalOf { false }

/** 当前节点是否位于 Row 等宽分栏内：行内按钮应填满各自栏宽以与同行/上下控件对齐。 */
private val LocalPluginInsideRow = compositionLocalOf { false }

/** 数据源重新加载入口，供空态、错误态的「重试」与局部刷新使用。 */
internal val LocalPluginRefresh = compositionLocalOf<(PluginRefreshRequest) -> Unit> { {} }

/** 当前页面是否处于深色沉浸式桌面，供卡片与舞台容器切换毛玻璃暗色样式。 */
internal val LocalImmersiveSurface = compositionLocalOf { false }

/** 当前页面所属插件身份；供需要按插件版本加载美术资源的节点复用。 */
internal data class PluginRenderIdentity(
    val pluginId: String,
    val pluginVersion: String,
)

internal val LocalPluginRenderIdentity = compositionLocalOf<PluginRenderIdentity?> { null }

/**
 * 只有「摘要 + 列表」形态的页面才在宽屏下分两栏。
 *
 * 判定条件：记录列表是页面的最后一个节点，且它之前存在指标、周期导航、图表或筛选器等摘要节点。
 * 表单页、选择页与带尾部动作的页面保持单列，避免右栏被塞进按钮、说明文字等零散内容。
 *
 * 只对 schema v1 生效；v2 页面用 `pane` 节点显式声明分栏。
 */
private fun summarySplitIndex(nodes: List<PluginNode>, schemaVersion: Int): Int {
    if (schemaVersion >= 2) return -1
    val index = nodes.indexOfFirst { it is PluginNode.RecordList }
    if (index <= 0 || index != nodes.lastIndex) return -1
    val hasSummary = nodes.take(index).any { node ->
        node is PluginNode.Metrics ||
            node is PluginNode.PeriodNav ||
            node is PluginNode.BarChart ||
            node is PluginNode.DonutChart ||
            node is PluginNode.Chips ||
            node is PluginNode.Segmented ||
            node is PluginNode.Selector
    }
    return if (hasSummary) index else -1
}

/**
 * 声明式页面渲染器：只认识 schema v1 的节点与动作，不执行任意 HTML、脚本或原生视图。
 */
@Composable
fun PluginPageRenderer(
    pluginId: String,
    document: PluginPageDocument,
    initialParams: Map<String, String>,
    onAction: suspend (PluginActionRequest) -> PluginActionResult,
    onNavigate: (String, Map<String, String>) -> Unit,
    onShowMessage: (String, String?, (() -> Unit)?) -> Unit,
    modifier: Modifier = Modifier,
    pageData: Map<String, PluginDataResult> = emptyMap(),
    onRefresh: (PluginRefreshRequest) -> Unit = {},
    wideLayout: Boolean = false,
    pluginVersion: String = "",
    /** 保存插件导出的图片，返回可展示的路径；返回 null 表示失败。 */
    onExportImage: suspend (fileName: String, pngBytes: ByteArray) -> String? = { _, _ -> null },
) {
    val defaultValues = remember(document) { document.defaultFieldValues() }
    val chipOptions = remember(document) { document.collectChipOptions() }
    val declaredFieldIds = remember(document) { document.collectFieldIds().toSet() }
    /** 页面刚打开时的输入值；用来判断某个输入是否还没被用户改过。 */
    val initialValues = remember(document.pageId, initialParams, chipOptions) {
        buildMap {
            putAll(defaultValues)
            initialParams.forEach { (key, value) ->
                val allowed = chipOptions[key]
                if (allowed == null || value in allowed) {
                    put(key, value)
                }
            }
        }
    }
    val inputValues = remember(document.pageId, initialParams, chipOptions) {
        mutableStateMapOf<String, String>().apply { putAll(initialValues) }
    }
    // 数据源回填：设置页等场景由数据源给出已保存的值，合并规则见 [mergeFieldValues]。
    LaunchedEffect(pageData) {
        inputValues.putAll(
            mergeFieldValues(
                results = pageData.values,
                declaredFieldIds = declaredFieldIds,
                initialParams = initialParams,
                initialValues = initialValues,
                currentValues = inputValues,
                chipOptions = chipOptions,
            ),
        )
    }
    /** 输入校验失败时的内联错误文案，按输入 id 索引。 */
    val inputErrors = remember(document.pageId) { mutableStateMapOf<String, String>() }
    // 条件容器按当前输入裁剪：隐藏的输入不参与必填校验，也不会随动作提交。
    val hasConditions = remember(document) {
        PluginPageFields.anyNode(document.nodes) { it is PluginNode.When }
    }
    val visibleNodes by remember(document) {
        derivedStateOf { document.prunedNodes(inputValues, hasConditions) }
    }
    val inputIds by remember(document) {
        derivedStateOf { PluginPageFields.fieldIds(visibleNodes) }
    }
    val requiredInputs by remember(document) {
        derivedStateOf { PluginPageFields.inputs(visibleNodes).filter { it.required } }
    }
    var pendingAction by remember { mutableStateOf<PendingAction?>(null) }
    val requiredPrefix = stringResource(R.string.renderer_required_missing_prefix)
    val invalidPrefix = stringResource(R.string.renderer_invalid_input_prefix)
    val scope = rememberCoroutineScope()
    suspend fun executeAction(action: PluginAction, params: Map<String, String>): PluginActionResult {
        return when (action) {
            is PluginAction.Host -> {
                val request = PluginActionRequest(
                    pluginId = pluginId,
                    pageId = document.pageId,
                    actionId = action.actionId,
                    params = action.params + params,
                )
                val result = onAction(request)
                when (result) {
                    is PluginActionResult.ShowMessage ->
                        onShowMessage(result.message, null, null)
                    is PluginActionResult.Failure ->
                        onShowMessage(result.message, null, null)
                    is PluginActionResult.Navigate -> onNavigate(result.pageId, result.params)
                    is PluginActionResult.ExportImage -> {
                        val savedPath = onExportImage(result.fileName, result.pngBytes)
                        onShowMessage(
                            savedPath?.let { "已保存到相册：$it" } ?: "导出失败，请稍后重试",
                            null,
                            null,
                        )
                    }
                    is PluginActionResult.Refresh -> {
                        result.clearInputIds.forEach { inputId ->
                            inputValues[inputId] = ""
                        }
                        result.message?.takeIf { it.isNotBlank() }?.let { message ->
                            onShowMessage(
                                message,
                                result.undoLabel,
                                result.undoAction?.let { undo ->
                                    { scope.launch { executeAction(undo, initialParams) } }
                                },
                            )
                        }
                        onRefresh(
                            PluginRefreshRequest(
                                sourceIds = result.sourceIds,
                                append = result.append,
                            ),
                        )
                    }

                    is PluginActionResult.RequestQrScan -> Unit

                    PluginActionResult.Success -> Unit
                }
                result
            }

            is PluginAction.Navigate -> {
                val merged = action.params + params
                onNavigate(action.pageId, merged)
                PluginActionResult.Navigate(action.pageId, merged)
            }
        }
    }

    fun execute(action: PluginAction, params: Map<String, String>) {
        scope.launch { executeAction(action, params) }
    }

    fun trigger(action: PluginAction, extraParams: Map<String, String> = emptyMap()) {
        // 导航类动作不消费表单输入，不能被必填/格式校验拦截（例如预算页的“存钱罐”入口）。
        val missing = if (action is PluginAction.Host) {
            requiredInputs.filter { input ->
                inputValues[input.id].isNullOrBlank()
            }
        } else {
            emptyList()
        }
        val invalid = if (action is PluginAction.Host) {
            PluginPageFields.inputs(visibleNodes).mapNotNull { input ->
                val validation = input.validation ?: return@mapNotNull null
                val value = inputValues[input.id].orEmpty()
                val message = validation.failureMessage(value) ?: return@mapNotNull null
                input to message
            }
        } else {
            emptyList()
        }
        // 先清掉上一次的内联错误，再写入本轮结果，避免旧提示残留。
        inputErrors.clear()
        if (missing.isNotEmpty() || invalid.isNotEmpty()) {
            missing.forEach { inputErrors[it.id] = requiredPrefix.trim() }
            invalid.forEach { (input, message) -> inputErrors[input.id] = message }
            onShowMessage(
                buildString {
                    if (missing.isNotEmpty()) {
                        append(requiredPrefix + missing.joinToString("、") { it.label })
                    }
                    if (invalid.isNotEmpty()) {
                        if (isNotEmpty()) append("；")
                        append(invalidPrefix + invalid.joinToString("、") { it.first.label })
                    }
                },
                null,
                null,
            )
            return
        }

        val params = (
            filterVisibleParams(
                initialParams = initialParams,
                declaredFieldIds = declaredFieldIds,
                visibleFieldIds = inputIds,
            ) +
                inputIds.associateWith { inputValues[it].orEmpty() } +
                extraParams
            ).filterValues { it.isNotBlank() }
        val confirm = when (action) {
            is PluginAction.Host -> action.confirm
            is PluginAction.Navigate -> action.confirm
        }
        if (confirm != null) {
            pendingAction = PendingAction(action, params, confirm)
        } else {
            execute(action, params)
        }
    }

    /** 「加载更多」：只带列表自身的参数与当前偏移量，不叠加页面输入。 */
    fun triggerLoadMore(action: PluginAction, offset: Int) {
        execute(action, mapOf("offset" to offset.toString()))
    }

    /** 列表行/滑动动作的参数已经完整描述目标，不再叠加当前页面的初始参数。 */
    fun triggerExact(action: PluginAction) {
        val params = when (action) {
            is PluginAction.Host -> action.params
            is PluginAction.Navigate -> action.params
        }
        val confirm = when (action) {
            is PluginAction.Host -> action.confirm
            is PluginAction.Navigate -> action.confirm
        }
        if (confirm != null) {
            pendingAction = PendingAction(action, params, confirm)
        } else {
            execute(action, params)
        }
    }

    /** 行动作可覆盖当前输入值，用于编辑页点选分类等需要携带草稿的场景。 */
    fun triggerCarry(action: PluginAction) {
        val fieldParams = (initialParams + inputIds.associateWith { inputValues[it].orEmpty() })
            .filterValues { it.isNotBlank() }
        val actionParams = when (action) {
            is PluginAction.Host -> action.params
            is PluginAction.Navigate -> action.params
        }
        execute(action, fieldParams + actionParams)
    }

    // 页面自带周期导航时只显示一次周期，避免导航卡与指标卡重复。
    val showMetricPeriod = document.nodes.none { it is PluginNode.PeriodNav }
    CompositionLocalProvider(
        LocalMetricPeriodLabel provides showMetricPeriod,
        LocalPluginWideLayout provides wideLayout,
        LocalPluginRefresh provides onRefresh,
        LocalPluginRenderIdentity provides PluginRenderIdentity(pluginId, pluginVersion),
    ) {
    val renderNode: @Composable (PluginNode) -> Unit = { node ->
        RenderNode(
            node = node,
            inputValues = inputValues,
            inputErrors = inputErrors,
            pageData = pageData,
            onTrigger = { action -> trigger(action) },
            onRegionTrigger = ::trigger,
            onWebStageTrigger = ::executeAction,
            onRowTrigger = ::triggerExact,
            onCarryTrigger = ::triggerCarry,
            onLoadMore = ::triggerLoadMore,
        )
    }
    val splitIndex = if (wideLayout) {
        summarySplitIndex(visibleNodes, document.schemaVersion)
    } else {
        -1
    }
    val pageBgBitmap = if (document.immersive) null else rememberPluginAssetBitmap(document.backgroundAsset, isBoard = true)
    val contentBlock: @Composable () -> Unit = {
        if (splitIndex > 0) {
            Row(
                modifier = if (pageBgBitmap == null) modifier.fillMaxWidth() else Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(LifeHubSpacing.xl),
                verticalAlignment = Alignment.Top,
            ) {
                Column(
                    modifier = Modifier.weight(0.38f),
                    verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.md),
                ) {
                    visibleNodes.take(splitIndex).forEach { renderNode(it) }
                }
                Column(
                    modifier = Modifier.weight(0.62f),
                    verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.lg),
                ) {
                    visibleNodes.drop(splitIndex).forEach { renderNode(it) }
                }
            }
        } else if (visibleNodes.size == 1 && (visibleNodes.first() as? PluginNode.WebStage)?.fullScreen == true) {
            Box(modifier = modifier.fillMaxSize()) {
                renderNode(visibleNodes.first())
            }
        } else {
            Column(
                modifier = if (pageBgBitmap == null) modifier.fillMaxWidth() else Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.lg),
            ) {
                visibleNodes.forEach { renderNode(it) }
            }
        }
    }
    if (pageBgBitmap != null) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp)),
        ) {
            Image(
                bitmap = pageBgBitmap,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
            )
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.24f)),
            )
            Box(modifier = Modifier.padding(LifeHubSpacing.md)) {
                contentBlock()
            }
        }
    } else {
        contentBlock()
    }

    pendingAction?.let { pending ->
        AlertDialog(
            onDismissRequest = { pendingAction = null },
            title = { Text(pending.confirm.title) },
            text = { Text(pending.confirm.message) },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingAction = null
                        execute(pending.action, pending.params)
                    },
                ) {
                    Text(pending.confirm.confirmLabel)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingAction = null }) {
                    Text(pending.confirm.cancelLabel)
                }
            },
        )
    }
    }
}

@Composable
private fun RenderNode(
    node: PluginNode,
    inputValues: MutableMap<String, String>,
    inputErrors: MutableMap<String, String>,
    pageData: Map<String, PluginDataResult>,
    onTrigger: (PluginAction) -> Unit,
    onRegionTrigger: (PluginAction, Map<String, String>) -> Unit,
    onWebStageTrigger: suspend (PluginAction, Map<String, String>) -> PluginActionResult,
    onRowTrigger: (PluginAction) -> Unit,
    onCarryTrigger: (PluginAction) -> Unit,
    onLoadMore: (PluginAction, Int) -> Unit,
) {
    val children: @Composable (List<PluginNode>) -> Unit = { list ->
        list.forEach { child ->
            RenderNode(
                child,
                inputValues,
                inputErrors,
                pageData,
                onTrigger,
                onRegionTrigger,
                onWebStageTrigger,
                onRowTrigger,
                onCarryTrigger,
                onLoadMore,
            )
        }
    }
    when (node) {
        is PluginNode.Title -> Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LifeHubSpacing.xs),
        ) {
            Text(
                text = node.text,
                style = when (node.level) {
                    1 -> MaterialTheme.typography.headlineSmall
                    2 -> MaterialTheme.typography.titleLarge
                    else -> MaterialTheme.typography.titleMedium
                },
                modifier = Modifier.semantics { heading() },
            )
            HelpBadge(help = node.help)
        }

        is PluginNode.Text -> {
            // 短文本当作分区标题，长句当作说明文字，避免提示语抢走标题层级。
            val heading = node.text.length <= 12 && node.text.none { it in "。！？；…" }
            Text(
                text = node.text,
                style = if (heading) {
                    MaterialTheme.typography.titleMedium
                } else {
                    MaterialTheme.typography.bodyMedium
                },
                color = if (heading) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = if (heading) {
                    Modifier.semantics { heading() }
                } else {
                    Modifier
                },
            )
        }

        is PluginNode.Button -> {
            val interactionSource = remember { MutableInteractionSource() }
            val pressScale = rememberPressScale(interactionSource, node.enabled)
            val insideRow = LocalPluginInsideRow.current
            // 宽屏下独立按钮按内容宽度左对齐，窄屏或 Row 等宽分栏内拉满以保持对齐。
            val buttonModifier = if (LocalPluginWideLayout.current && !insideRow) {
                Modifier.widthIn(min = 200.dp, max = 360.dp)
            } else {
                Modifier.fillMaxWidth()
            }.graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
            }
            // Row 内并排按钮收紧水平内边距，避免手机端“保存并再记一笔”“我借出/我借入/我垫付”被挤换行或裁切。
            val contentPadding = if (insideRow) {
                PaddingValues(horizontal = 10.dp, vertical = 8.dp)
            } else {
                androidx.compose.material3.ButtonDefaults.ContentPadding
            }
            if (node.emphasis == PluginButtonEmphasis.SECONDARY) {
                FilledTonalButton(
                    onClick = { onTrigger(node.action) },
                    modifier = buttonModifier,
                    enabled = node.enabled,
                    interactionSource = interactionSource,
                    contentPadding = contentPadding,
                ) {
                    Text(
                        text = node.label,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                LifeHubPrimaryButton(
                    onClick = { onTrigger(node.action) },
                    modifier = buttonModifier,
                    enabled = node.enabled,
                    interactionSource = interactionSource,
                    contentPadding = contentPadding,
                ) {
                    Text(
                        text = node.label,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        is PluginNode.Section -> {
            val sectionBg = rememberPluginAssetBitmap(node.backgroundAsset, isBoard = true)
            if (sectionBg != null) {
                val shape = RoundedCornerShape(18.dp)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(shape)
                        .border(
                            width = 1.dp,
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
                            shape = shape,
                        ),
                ) {
                    Image(
                        bitmap = sectionBg,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.matchParentSize(),
                    )
                    val isDarkSurface = MaterialTheme.colorScheme.surface.luminance() < 0.5f
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .background(
                                MaterialTheme.colorScheme.surface.copy(
                                    alpha = if (isDarkSurface) 0.80f else 0.28f,
                                ),
                            ),
                    )
                    Column(
                        modifier = Modifier.padding(LifeHubSpacing.lg),
                        verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.md),
                    ) {
                        node.title?.let {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(LifeHubSpacing.xs),
                            ) {
                                Text(
                                    text = it,
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                HelpBadge(help = node.help)
                            }
                        }
                        children(node.children)
                    }
                }
            } else {
                Column(
                    verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.md),
                ) {
                    node.title?.let {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(LifeHubSpacing.xs),
                        ) {
                            Text(
                                text = it,
                                style = MaterialTheme.typography.titleMedium,
                            )
                            HelpBadge(help = node.help)
                        }
                    }
                    children(node.children)
                }
            }
        }

        is PluginNode.ListBlock -> PluginListView(node.items)

        is PluginNode.RecordList -> PluginRecordListView(
            node = node,
            data = pageData[node.sourceId],
            onTrigger = if (node.carryInputs) onCarryTrigger else onRowTrigger,
            onLoadMore = node.loadMoreAction?.let { action ->
                { offset -> onLoadMore(action, offset) }
            },
        )

        is PluginNode.Metrics -> PluginMetricsView(
            data = pageData[node.sourceId],
        )

        is PluginNode.DateStrip -> PluginDateStrip(
            node = node,
            selected = inputValues[node.id].orEmpty(),
            onSelect = { value ->
                inputValues[node.id] = value
                node.action?.let(onTrigger)
            },
        )

        is PluginNode.DateWheel -> PluginDateWheel(
            node = node,
            value = inputValues[node.id].orEmpty(),
            onValueChange = { inputValues[node.id] = it },
        )

        is PluginNode.EmojiPicker -> PluginEmojiPicker(
            node = node,
            selected = inputValues[node.id].orEmpty(),
            onSelect = { inputValues[node.id] = it },
        )

        is PluginNode.Chips -> PluginChips(
            node = node,
            selected = inputValues[node.id].orEmpty(),
            onSelect = { value ->
                inputValues[node.id] = value
                node.action?.let(onTrigger)
            },
        )

        is PluginNode.Segmented -> PluginSegmented(
            node = node,
            selected = inputValues[node.id].orEmpty(),
            onSelect = { value ->
                inputValues[node.id] = value
                node.action?.let(onTrigger)
            },
        )

        is PluginNode.DatePicker -> PluginDatePickerField(
            node = node,
            value = inputValues[node.id].orEmpty(),
            onValueChange = { inputValues[node.id] = it },
        )

        is PluginNode.TimePicker -> PluginTimePickerField(
            node = node,
            value = inputValues[node.id].orEmpty(),
            onSelect = { value ->
                inputValues[node.id] = value
                node.action?.let(onTrigger)
            },
        )

        is PluginNode.IconGrid -> PluginIconGrid(
            node = node,
            data = pageData[node.sourceId],
            selected = inputValues[node.selectedInputId].orEmpty(),
            onSelect = { name, icon ->
                inputValues[node.selectedInputId] = name
                inputValues[node.iconInputId] = icon
            },
            // 管理/新建等辅助入口不应被页面必填项拦住，同时要带上当前草稿。
            onAction = onCarryTrigger,
        )

        is PluginNode.Selector -> PluginSelector(
            node = node,
            selected = inputValues[node.id].orEmpty(),
            onSelect = { value ->
                inputValues[node.id] = value
                node.action?.let(onTrigger)
            },
        )

        is PluginNode.Row -> CompositionLocalProvider(LocalPluginInsideRow provides true) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(LifeHubSpacing.md),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                node.children.forEach { child ->
                    Box(modifier = Modifier.weight(1f)) {
                        RenderNode(
                            child,
                            inputValues,
                            inputErrors,
                            pageData,
                            onTrigger,
                            onRegionTrigger,
                            onWebStageTrigger,
                            onRowTrigger,
                            onCarryTrigger,
                            onLoadMore,
                        )
                    }
                }
            }
        }

        is PluginNode.Rating -> PluginRating(
            node = node,
            value = inputValues[node.id]?.toIntOrNull() ?: 0,
            onSelect = { value -> inputValues[node.id] = value.toString() },
        )

        is PluginNode.PeriodNav -> PluginPeriodNav(
            node = node,
            data = pageData[node.sourceId],
            onShift = { delta ->
                val anchor = inputValues[node.anchorId].orEmpty()
                    .ifBlank { LocalDate.now().toString() }
                inputValues[node.anchorId] = anchor
                onTrigger(node.shiftAction.withParams(mapOf("delta" to delta.toString())))
            },
            onReset = {
                inputValues[node.anchorId] = LocalDate.now().toString()
                onTrigger(node.shiftAction.withParams(mapOf("delta" to "0")))
            },
        )

        is PluginNode.BarChart -> PluginBarChartView(
            node = node,
            data = pageData[node.sourceId],
            onTrigger = onTrigger,
        )

        is PluginNode.DonutChart -> PluginDonutChartView(
            node = node,
            data = pageData[node.sourceId],
        )

        is PluginNode.GeoMap -> PluginGeoMapCard(
            node = node,
            data = pageData[node.sourceId],
            onRegionTrigger = onRegionTrigger,
        )

        is PluginNode.Calendar -> PluginCalendarView(
            node = node,
            data = pageData[node.sourceId],
            onDayTrigger = { action, date -> onRegionTrigger(action, mapOf("date" to date)) },
        )

        is PluginNode.MotionBoard -> PluginMotionBoardView(
            node = node,
            data = pageData[node.sourceId],
            onRegionTrigger = onRegionTrigger,
        )

        is PluginNode.QrCode -> PluginQrCodeView(
            node = node,
            data = pageData[node.sourceId],
        )

        is PluginNode.BookReader -> PluginBookReaderView(
            node = node,
            data = pageData[node.sourceId],
            onTrigger = onRowTrigger,
            onRegionTrigger = onRegionTrigger,
        )

        is PluginNode.WebStage -> PluginWebStageView(
            node = node,
            data = node.sourceId?.let { pageData[it] },
            onRegionTrigger = onWebStageTrigger,
        )

        is PluginNode.ActionButton -> PluginActionButtonView(
            node = node,
            data = pageData[node.sourceId],
            onTrigger = onTrigger,
        )

        is PluginNode.Input -> PluginInputField(
            node = node,
            value = inputValues[node.id].orEmpty(),
            error = inputErrors[node.id],
            onValueChange = {
                inputValues[node.id] = it
                inputErrors.remove(node.id)
            },
            onSubmit = node.action?.let { action -> { onTrigger(action) } },
        )

        is PluginNode.Empty -> PluginEmptyState(node)

        is PluginNode.Loading -> Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = LifeHubSpacing.sm),
            horizontalArrangement = Arrangement.spacedBy(LifeHubSpacing.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                strokeWidth = 2.dp,
            )
            Text(
                text = node.text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        // 渲染前已按条件裁剪，这里只作为兜底：条件成立时直接渲染子节点。
        is PluginNode.When ->
            if (node.condition.evaluate(inputValues)) children(node.children)

        is PluginNode.Pane -> PluginPane(
            node = node,
            wideLayout = LocalPluginWideLayout.current,
            content = children,
        )

        is PluginNode.CardList -> PluginCardListView(
            node = node,
            data = pageData[node.sourceId],
            onTrigger = if (node.carryInputs) onCarryTrigger else onRowTrigger,
            onLoadMore = node.loadMoreAction?.let { action ->
                { offset -> onLoadMore(action, offset) }
            },
        )

        is PluginNode.Switch -> PluginSwitchField(
            node = node,
            checked = inputValues[node.id].toBoolean(),
            onCheckedChange = { checked ->
                inputValues[node.id] = checked.toString()
                node.action?.let { action ->
                    // 页面跳转型开关只需携带自身参数，不应被当前表单未填项拦住；
                    // 写操作型开关（如即时保存设置）仍走带表单校验的普通触发。
                    if (action is PluginAction.Navigate) {
                        onRowTrigger(action)
                    } else {
                        onTrigger(action)
                    }
                }
            },
        )

        is PluginNode.Slider -> PluginSliderField(
            node = node,
            value = inputValues[node.id]?.toFloatOrNull() ?: node.defaultValue ?: node.min,
            onValueChange = { value ->
                inputValues[node.id] = formatSliderValue(value, node.step)
            },
            onValueChangeFinished = { node.action?.let(onTrigger) },
        )

        is PluginNode.Divider -> HorizontalDivider(
            modifier = if (node.inset) {
                Modifier.padding(horizontal = LifeHubSpacing.lg)
            } else {
                Modifier
            },
            color = MaterialTheme.colorScheme.outlineVariant,
        )

        is PluginNode.Banner -> PluginBannerView(
            node = node,
            onTrigger = onTrigger,
        )

        is PluginNode.KeyValue -> PluginKeyValueView(node.items)

        is PluginNode.Progress -> PluginProgressView(node)

        is PluginNode.Tabs -> PluginTabsField(
            node = node,
            selected = inputValues[node.id].orEmpty(),
            onSelect = { value ->
                inputValues[node.id] = value
                node.action?.let(onTrigger)
            },
        )

        // 未知节点由解析器降级而来，宿主无法渲染；给一行弱化提示而不是静默丢失。
        is PluginNode.Unknown -> Text(
            text = stringResource(R.string.renderer_unknown_node, node.type),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun PluginInputField(
    node: PluginNode.Input,
    value: String,
    error: String? = null,
    onValueChange: (String) -> Unit,
    onSubmit: (() -> Unit)? = null,
) {
    val label = if (node.required) {
        stringResource(R.string.renderer_required_label, node.label)
    } else {
        node.label
    }
    val keyboardType = when (node.kind) {
        PluginInputKind.TEXT -> KeyboardType.Text
        PluginInputKind.MONEY -> KeyboardType.Decimal
        PluginInputKind.DATE -> KeyboardType.Ascii
    }
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(node.autofocus) {
        if (node.autofocus) {
            withFrameNanos { }
            focusRequester.requestFocus()
        }
    }
    val canSubmit = onSubmit != null && !node.multiline

    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier
            .fillMaxWidth()
            .focusRequester(focusRequester),
        label = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LifeHubSpacing.xs),
            ) {
                Text(label)
                HelpBadge(help = node.help)
            }
        },
        placeholder = node.placeholder
            .takeIf { it.isNotBlank() }
            ?.let { hint -> { Text(hint) } },
        singleLine = !node.multiline,
        minLines = if (node.multiline) 4 else 1,
        maxLines = if (node.multiline) 8 else 1,
        isError = error != null,
        supportingText = error?.let { message -> { Text(message) } },
        shape = MaterialTheme.shapes.medium,
        textStyle = MaterialTheme.typography.bodyLarge,
        keyboardOptions = KeyboardOptions(
            keyboardType = keyboardType,
            imeAction = if (canSubmit) ImeAction.Search else ImeAction.Default,
        ),
        keyboardActions = KeyboardActions(
            onSearch = { onSubmit?.invoke() },
        ),
    )
}

@Composable
private fun PluginMetricsView(data: PluginDataResult?) {
    val metrics = data?.metrics.orEmpty()
    if (metrics.isEmpty()) return

    val hero = metrics.first()
    val rest = metrics.drop(1)
    val showPeriodLabel = LocalMetricPeriodLabel.current

    PluginCard {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.md),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = hero.label,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                data?.periodLabel?.takeIf { it.isNotBlank() && showPeriodLabel }?.let { label ->
                    Spacer(modifier = Modifier.width(LifeHubSpacing.sm))
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    ) {
                        Text(
                            text = label,
                            modifier = Modifier
                                .widthIn(max = 220.dp)
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Text(
                text = hero.value,
                style = MaterialTheme.typography.displaySmall.merge(LifeHubType.metricHero),
                fontWeight = FontWeight.SemiBold,
                color = if (hero.tone == PluginDataTone.NEUTRAL) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    hero.tone.metricColor()
                },
            )
            if (rest.isNotEmpty()) {
                BoxWithConstraints {
                    // 窄栏（手机或平板 38% 分栏）保证每枚指标卡至少 124dp 宽，避免 “-¥1528.90” 被裁成省略号；
                    // 宽屏下单枚指标不无限拉伸，保持紧凑的卡片节奏。
                    val gap = LifeHubSpacing.sm
                    val perRow = minOf(rest.size, (maxWidth / 124.dp).toInt().coerceAtLeast(1))
                    val tileWidth = minOf(
                        220.dp,
                        (maxWidth - gap * (perRow - 1).toFloat()) / perRow.toFloat(),
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                        rest.chunked(perRow).forEach { rowMetrics ->
                            Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                                rowMetrics.forEach { metric ->
                                    MetricTile(
                                        metric = metric,
                                        modifier = Modifier.width(tileWidth),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 指标小卡：tonal 底、等宽数字与可选进度条，替代原先的分割线平铺。 */
@Composable
private fun MetricTile(
    metric: PluginMetric,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(
            modifier = Modifier.padding(
                horizontal = LifeHubSpacing.md,
                vertical = LifeHubSpacing.md,
            ),
            verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.xs),
        ) {
            Text(
                text = metric.label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = rememberAnimatedNumericText(metric.value),
                style = MaterialTheme.typography.titleMedium.merge(LifeHubType.tabularNumbers),
                fontWeight = FontWeight.SemiBold,
                color = if (metric.tone == PluginDataTone.NEUTRAL) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    metric.tone.metricColor()
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            metric.consumedRatio?.let { consumed ->
                // 双色进度条：左侧红色为已消耗，右侧绿色为剩余，交界处用短渐变过渡。
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(CircleShape),
                ) {
                    val fraction = consumed.coerceIn(0f, 1f)
                    val percent = (fraction * 100).roundToInt()
                    val status = if (metric.value.startsWith("-")) "已超支" else "未超支"
                    val red = LocalLifeHubSemanticColors.current.negative
                    val green = LocalLifeHubSemanticColors.current.positive
                    // 交界处每侧最多 4dp 的渐变带；进度贴近两端时自动收窄。
                    val halfBand = if (maxWidth > 0.dp) {
                        (4.dp / maxWidth).coerceIn(0f, 0.5f)
                    } else {
                        0f
                    }
                    val start = (fraction - halfBand).coerceIn(0f, 1f)
                    val end = (fraction + halfBand).coerceIn(0f, 1f)
                    val brush = when {
                        fraction <= 0f -> SolidColor(green)
                        fraction >= 1f -> SolidColor(red)
                        start <= 0f -> Brush.horizontalGradient(
                            0f to red,
                            end to green,
                            1f to green,
                        )
                        end >= 1f -> Brush.horizontalGradient(
                            0f to red,
                            start to red,
                            1f to green,
                        )
                        else -> Brush.horizontalGradient(
                            0f to red,
                            start to red,
                            end to green,
                            1f to green,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(brush)
                            .semantics {
                                progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
                                contentDescription = "${metric.label} 已用 $percent%，$status"
                            },
                    )
                }
            } ?: metric.ratio?.let { ratio ->
                LifeHubProgressBar(
                    progress = { ratio.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                    color = metric.tone.metricColor(),
                    height = 6.dp,
                )
            }
        }
    }
}

@Composable
private fun PluginDataTone.metricColor(): Color = when (this) {
    PluginDataTone.POSITIVE -> LocalLifeHubSemanticColors.current.positive
    PluginDataTone.NEGATIVE -> LocalLifeHubSemanticColors.current.negative
    PluginDataTone.NEUTRAL -> MaterialTheme.colorScheme.primary
}

/** 插件页面统一卡片：Expressive 非对称大圆角、抬一级的表面色、细描边与极轻阴影。 */
@Composable
internal fun PluginCard(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val immersiveSurface = LocalImmersiveSurface.current
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = LifeHubExpressiveShapes.tool,
        colors = CardDefaults.cardColors(
            containerColor = if (immersiveSurface) {
                Color(0xB8181411)
            } else {
                MaterialTheme.colorScheme.surfaceContainer
            },
        ),
        border = BorderStroke(
            1.dp,
            if (immersiveSurface) {
                Color(0x42D4A64A)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
            },
        ),
        elevation = CardDefaults.cardElevation(
            defaultElevation = if (immersiveSurface) 0.dp else 1.dp,
        ),
    ) {
        content()
    }
}

/** 空态插画：固定在插画自身的暖色底上，深浅主题都不会出现突兀的色块。 */
@Composable
private fun EmptyStateIllustration(size: Dp = 112.dp) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(LifeHubExpressiveShapes.badge)
            .background(Color(0xFFFBF6E4)),
    ) {
        Image(
            painter = painterResource(R.drawable.illustration_empty),
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop,
        )
    }
}

/** 错误态图形：与空态插画区分开，用错误容器色承载，避免「没数据」和「加载失败」看起来一样。 */
@Composable
private fun ErrorStateBadge(size: Dp = 96.dp) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(LifeHubExpressiveShapes.badge)
            .background(MaterialTheme.colorScheme.errorContainer),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_refresh),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier.size(size / 2.4f),
        )
    }
}

@Composable
private fun PluginDateStrip(
    node: PluginNode.DateStrip,
    selected: String,
    onSelect: (String) -> Unit,
) {
    val dates = remember(node.days, selected) {
        val recent = (0 until node.days).map { index ->
            LocalDate.now().minusDays((node.days - 1 - index).toLong())
        }
        val selectedDate = runCatching { LocalDate.parse(selected) }.getOrNull()
        if (selectedDate != null && selectedDate !in recent) {
            (recent + selectedDate).sorted()
        } else {
            recent
        }
    }
    val formatter = remember { DateTimeFormatter.ofPattern("M/d", Locale.CHINA) }
    val todayLabel = stringResource(R.string.renderer_today)
    val listState = rememberLazyListState()

    LaunchedEffect(selected, dates) {
        val index = if (selected.isBlank()) {
            0
        } else {
            dates.indexOfFirst { it.toString() == selected } + 1
        }
        if (index > 0) {
            listState.scrollToItem(index)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.sm)) {
        Text(
            text = node.label,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        LazyRow(
            state = listState,
            horizontalArrangement = Arrangement.spacedBy(LifeHubSpacing.sm),
        ) {
            item {
                FilterChip(
                    selected = selected.isBlank(),
                    onClick = { onSelect("") },
                    label = { Text(stringResource(R.string.renderer_all_dates)) },
                )
            }
            items(dates, key = { it.toString() }) { date ->
                FilterChip(
                    selected = selected == date.toString(),
                    onClick = { onSelect(date.toString()) },
                    label = {
                        Text(
                            if (date == LocalDate.now()) todayLabel else date.format(formatter),
                        )
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PluginEmojiPicker(
    node: PluginNode.EmojiPicker,
    selected: String,
    onSelect: (String) -> Unit,
) {
    val collapsible = node.collapsedCount > 0 && node.options.size > node.collapsedCount
    // 当前选中项若在折叠区间内，直接展开，避免看不到已选图标。
    var expanded by remember(node.options, node.collapsedCount, selected) {
        mutableStateOf(
            collapsible && node.options.indexOf(selected) >= node.collapsedCount,
        )
    }
    val visible = if (collapsible && !expanded) {
        node.options.take(node.collapsedCount)
    } else {
        node.options
    }
    Column(verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.sm)) {
        Text(
            text = node.label,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(LifeHubSpacing.sm),
            verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.sm),
        ) {
            visible.forEach { emoji ->
                FilterChip(
                    selected = selected == emoji,
                    onClick = { onSelect(emoji) },
                    label = {
                        Text(
                            text = emoji,
                            style = MaterialTheme.typography.titleLarge,
                        )
                    },
                )
            }
            if (collapsible) {
                FilterChip(
                    selected = false,
                    onClick = { expanded = !expanded },
                    label = {
                        Text(
                            text = if (expanded) "收起" else "更多",
                            style = MaterialTheme.typography.labelLarge,
                        )
                    },
                    leadingIcon = {
                        Icon(
                            painter = painterResource(
                                if (expanded) R.drawable.ic_arrow_up else R.drawable.ic_arrow_down,
                            ),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    },
                )
            }
        }
    }
}

@Composable
private fun PluginIconGrid(
    node: PluginNode.IconGrid,
    data: PluginDataResult?,
    selected: String,
    onSelect: (String, String) -> Unit,
    onAction: (PluginAction) -> Unit,
) {
    val columns = node.columns.coerceIn(2, 6)
    val allItems = data?.items.orEmpty()
    val limitedItems = if (node.maxItems > 0) allItems.take(node.maxItems) else allItems
    val optionItems = limitedItems.filter { it.clickAction == null }
    val actionItems = limitedItems.filter { it.clickAction != null }
    val foldLimit = if (node.collapsedRows > 0) node.collapsedRows * columns else 0
    val collapsible = foldLimit > 0 && limitedItems.size > foldLimit
    // 折叠时优先保留“自定义/新建”等操作项，避免入口被收进折叠区。
    val collapsedOptionCount = (foldLimit - actionItems.size).coerceAtLeast(0)
    val selectedIndex = optionItems.indexOfFirst { it.title == selected }
    // 选中项在折叠区外时默认展开，避免看不到当前分类。
    var expanded by remember(node.sourceId, limitedItems.size, foldLimit) {
        mutableStateOf(collapsible && selectedIndex >= collapsedOptionCount)
    }
    val visibleOptions = if (collapsible && !expanded) {
        optionItems.take(collapsedOptionCount)
    } else {
        optionItems
    }
    val items = visibleOptions + actionItems
    val emptyTitle = data?.emptyTitle?.takeIf { it.isNotBlank() } ?: node.emptyTitle
    val emptyMessage = data?.emptyMessage?.takeIf { it.isNotBlank() } ?: node.emptyMessage
    val manageAction = node.manageAction

    Column(verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.sm)) {
        if (items.isEmpty()) {
            Text(
                text = emptyTitle,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (emptyMessage.isNotBlank()) {
                Text(
                    text = emptyMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            items.chunked(columns).forEach { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(LifeHubSpacing.xs),
                ) {
                    rowItems.forEach { item ->
                        val action = item.clickAction
                        IconGridCell(
                            label = item.title,
                            icon = item.leadingText?.takeIf { it.isNotBlank() } ?: "📦",
                            // 带动作的条目用于新建/管理等入口，不参与选中态。
                            selected = action == null && selected == item.title,
                            onClick = {
                                if (action != null) {
                                    onAction(action)
                                } else {
                                    onSelect(item.title, item.leadingText.orEmpty())
                                }
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    repeat(columns - rowItems.size) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
        if (collapsible || manageAction != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (collapsible) {
                    TextButton(onClick = { expanded = !expanded }) {
                        Text(if (expanded) "收起" else "展开")
                        Spacer(Modifier.size(4.dp))
                        Icon(
                            painter = painterResource(
                                if (expanded) {
                                    R.drawable.ic_arrow_up
                                } else {
                                    R.drawable.ic_arrow_down
                                },
                            ),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                } else {
                    Spacer(Modifier.size(0.dp))
                }
                if (manageAction != null) {
                    TextButton(onClick = { onAction(manageAction) }) {
                        Text(node.manageLabel)
                    }
                }
            }
        }
    }
}

@Composable
private fun IconGridCell(
    label: String,
    icon: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val container = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.surfaceVariant
    }
    val content = if (selected) {
        MaterialTheme.colorScheme.onPrimary
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .background(container)
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(
                    if (selected) {
                        MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.16f)
                    } else {
                        MaterialTheme.colorScheme.surface
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            Text(text = icon, fontSize = 20.sp)
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = content,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun PluginDateWheel(
    node: PluginNode.DateWheel,
    value: String,
    onValueChange: (String) -> Unit,
) {
    var showPicker by remember { mutableStateOf(false) }
    val selected = remember(value) {
        runCatching { LocalDate.parse(value) }.getOrNull()
    }
    val formatter = remember { DateTimeFormatter.ofPattern("yyyy年M月d日", Locale.CHINA) }
    val remaining = selected?.let { date ->
        val days = ChronoUnit.DAYS.between(LocalDate.now(), date)
        when {
            days < 0 -> "已逾期 ${-days} 天"
            days == 0L -> "今天截止"
            else -> "还剩 $days 天"
        }
    }

    PluginCard {
        Column(
            modifier = Modifier.padding(LifeHubSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.sm),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LifeHubSpacing.xs),
            ) {
                Text(
                    text = node.label,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                HelpBadge(help = node.help)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.xxs),
                ) {
                    Text(
                        text = selected?.format(formatter) ?: node.emptyLabel,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    remaining?.let {
                        Text(
                            text = it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                TextButton(onClick = { showPicker = true }) {
                    Text(if (selected == null) "选择日期" else "修改")
                }
                if (node.allowEmpty && selected != null) {
                    TextButton(onClick = { onValueChange("") }) {
                        Text("清除")
                    }
                }
            }
        }
    }

    if (showPicker) {
        DateWheelDialog(
            initial = selected ?: LocalDate.now(),
            allowEmpty = node.allowEmpty,
            onDismiss = { showPicker = false },
            onConfirm = { date ->
                showPicker = false
                onValueChange(date?.toString().orEmpty())
            },
        )
    }
}

@Composable
private fun DateWheelDialog(
    initial: LocalDate,
    allowEmpty: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (LocalDate?) -> Unit,
) {
    val today = remember { LocalDate.now() }
    val years = remember(initial, today) {
        val start = minOf(today.year - 1, initial.year)
        val end = maxOf(today.year + 10, initial.year)
        (start..end).toList()
    }
    var yearIndex by remember { mutableIntStateOf(years.indexOf(initial.year).coerceAtLeast(0)) }
    var monthIndex by remember { mutableIntStateOf(initial.monthValue - 1) }
    var dayIndex by remember { mutableIntStateOf(initial.dayOfMonth - 1) }
    val year = years[yearIndex]
    val month = monthIndex + 1
    val maxDay = YearMonth.of(year, month).lengthOfMonth()
    LaunchedEffect(maxDay) {
        if (dayIndex > maxDay - 1) dayIndex = maxDay - 1
    }
    val day = (dayIndex + 1).coerceAtMost(maxDay)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("选择截止日期") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.md)) {
                Text(
                    text = "%d年%d月%d日".format(Locale.CHINA, year, month, day),
                    modifier = Modifier.fillMaxWidth(),
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(LifeHubSpacing.sm),
                ) {
                    WheelColumn(
                        values = years.map { "${it}年" },
                        selectedIndex = yearIndex,
                        onSelected = { yearIndex = it },
                        modifier = Modifier.weight(1.4f),
                    )
                    WheelColumn(
                        values = (1..12).map { "${it}月" },
                        selectedIndex = monthIndex,
                        onSelected = { monthIndex = it },
                        modifier = Modifier.weight(1f),
                    )
                    key(maxDay) {
                        WheelColumn(
                            values = (1..maxDay).map { "${it}日" },
                            selectedIndex = day - 1,
                            onSelected = { dayIndex = it },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(LocalDate.of(year, month, day)) }) {
                Text("确定")
            }
        },
        dismissButton = {
            Row {
                if (allowEmpty) {
                    TextButton(onClick = { onConfirm(null) }) {
                        Text("不设置")
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text("取消")
                }
            }
        },
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun WheelColumn(
    values: List<String>,
    selectedIndex: Int,
    onSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val safeSelected = selectedIndex.coerceIn(0, (values.size - 1).coerceAtLeast(0))
    val state = rememberLazyListState(initialFirstVisibleItemIndex = safeSelected)
    val flingBehavior = rememberSnapFlingBehavior(state)
    val fontScale = LocalDensity.current.fontScale.coerceIn(1f, 2f)
    val itemHeight = 40.dp * fontScale
    val viewportHeight = 194.dp * fontScale
    val verticalPadding = (viewportHeight - itemHeight) / 2
    var ready by remember { mutableStateOf(false) }
    val centerIndex by remember(state) {
        derivedStateOf {
            val layout = state.layoutInfo
            val visible = layout.visibleItemsInfo
            if (visible.isEmpty()) {
                safeSelected
            } else {
                val center = (layout.viewportStartOffset + layout.viewportEndOffset) / 2
                visible.minByOrNull { abs(it.offset + it.size / 2 - center) }?.index
                    ?: safeSelected
            }
        }
    }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        ready = true
    }
    LaunchedEffect(centerIndex, values.size, ready) {
        if (ready && centerIndex in values.indices && centerIndex != selectedIndex) {
            onSelected(centerIndex)
        }
    }

    Box(
        modifier = modifier
            .height(viewportHeight)
            .background(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                shape = RoundedCornerShape(12.dp),
            ),
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxWidth()
                .height(itemHeight)
                .padding(horizontal = 4.dp)
                .background(
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                    shape = RoundedCornerShape(8.dp),
                ),
        )
        LazyColumn(
            state = state,
            flingBehavior = flingBehavior,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(vertical = verticalPadding),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            itemsIndexed(values) { index, label ->
                val distance = abs(index - centerIndex)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(itemHeight),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface.copy(
                            alpha = when (distance) {
                                0 -> 1f
                                1 -> 0.55f
                                else -> 0.25f
                            },
                        ),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun PluginPeriodNav(
    node: PluginNode.PeriodNav,
    data: PluginDataResult?,
    onShift: (Int) -> Unit,
    onReset: () -> Unit,
) {
    PluginCard {
        Row(
            modifier = Modifier.padding(
                horizontal = LifeHubSpacing.md,
                vertical = LifeHubSpacing.sm,
            ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilledTonalIconButton(onClick = { onShift(-1) }) {
                Icon(
                    painter = painterResource(R.drawable.ic_chevron_left),
                    contentDescription = stringResource(R.string.renderer_prev_period),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = data?.periodLabel?.ifBlank { null }
                        ?: stringResource(R.string.renderer_period_fallback),
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                )
                TextButton(
                    onClick = onReset,
                    contentPadding = PaddingValues(horizontal = LifeHubSpacing.sm),
                ) {
                    Text(
                        text = node.resetLabel,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
            FilledTonalIconButton(onClick = { onShift(1) }) {
                Icon(
                    painter = painterResource(R.drawable.ic_chevron_right),
                    contentDescription = stringResource(R.string.renderer_next_period),
                )
            }
        }
    }
}

/** 数据源驱动的主行动按钮：文案与动作取自 primaryAction，随状态变化。 */
@Composable
private fun PluginActionButtonView(
    node: PluginNode.ActionButton,
    data: PluginDataResult?,
    onTrigger: (PluginAction) -> Unit,
) {
    val primary = data?.primaryAction
    val label = primary?.label?.takeIf { it.isNotBlank() }
        ?: node.fallbackLabel.takeIf { it.isNotBlank() }
        ?: return
    val enabled = primary != null
    val interactionSource = remember { MutableInteractionSource() }
    val pressScale = rememberPressScale(interactionSource, enabled)
    val insideRow = LocalPluginInsideRow.current
    val buttonModifier = if (LocalPluginWideLayout.current && !insideRow) {
        Modifier.widthIn(min = 200.dp, max = 360.dp)
    } else {
        Modifier.fillMaxWidth()
    }.graphicsLayer {
        scaleX = pressScale
        scaleY = pressScale
    }
    val contentPadding = if (insideRow) {
        PaddingValues(horizontal = 10.dp, vertical = 8.dp)
    } else {
        androidx.compose.material3.ButtonDefaults.ContentPadding
    }
    val onClick = {
        val action = primary?.action
        if (action != null) onTrigger(action)
    }
    if ((primary?.emphasis ?: node.emphasis) == PluginButtonEmphasis.SECONDARY) {
        FilledTonalButton(
            onClick = onClick,
            modifier = buttonModifier,
            enabled = enabled,
            interactionSource = interactionSource,
            contentPadding = contentPadding,
        ) {
            Text(
                text = label,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    } else {
        LifeHubPrimaryButton(
            onClick = onClick,
            modifier = buttonModifier,
            enabled = enabled,
            interactionSource = interactionSource,
            contentPadding = contentPadding,
        ) {
            Text(
                text = label,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 数据源驱动的月历网格：星期表头、色带标记、今天描边与图例。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PluginCalendarView(
    node: PluginNode.Calendar,
    data: PluginDataResult?,
    onDayTrigger: (PluginAction, String) -> Unit,
) {
    val calendar = data?.calendar
    PluginCard {
        Column(
            modifier = Modifier.padding(LifeHubSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.sm),
        ) {
            if (node.title.isNotBlank()) {
                Text(text = node.title, style = MaterialTheme.typography.titleMedium)
            }
            if (calendar == null || calendar.days.isEmpty()) {
                Text(
                    text = data?.emptyMessage?.takeIf { it.isNotBlank() }
                        ?: stringResource(R.string.renderer_calendar_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                return@Column
            }
            if (node.showWeekdays && calendar.weekdays.size == 7) {
                Row(modifier = Modifier.fillMaxWidth()) {
                    calendar.weekdays.forEach { label ->
                        Text(
                            text = label,
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
            calendar.days.chunked(7).forEach { week ->
                Row(modifier = Modifier.fillMaxWidth()) {
                    week.forEachIndexed { index, day ->
                        CalendarDayCell(
                            day = day,
                            rowStart = index == 0,
                            rowEnd = index == 6,
                            onClick = node.dayAction?.let { action ->
                                { onDayTrigger(action, day.date) }
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    repeat(7 - week.size) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
            if (calendar.legend.isNotEmpty()) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(LifeHubSpacing.md),
                    verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.xs),
                ) {
                    calendar.legend.forEach { entry -> CalendarLegendItem(entry = entry) }
                }
            }
        }
    }
}

@Composable
private fun CalendarDayCell(
    day: PluginCalendarDay,
    rowStart: Boolean,
    rowEnd: Boolean,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val band = day.marks.firstOrNull { it.style != PluginCalendarMarkStyle.DOT }
    val dots = day.marks.filter { it.style == PluginCalendarMarkStyle.DOT }
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .height(46.dp)
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        interactionSource = interactionSource,
                        indication = LocalIndication.current,
                        onClick = onClick,
                    )
                } else {
                    Modifier
                }
            )
            .semantics {
                if (day.label.isNotBlank()) contentDescription = day.label
            },
        contentAlignment = Alignment.Center,
    ) {
        if (band != null) {
            CalendarBand(
                mark = band,
                roundStart = band.rangeStart || rowStart,
                roundEnd = band.rangeEnd || rowEnd,
                modifier = Modifier.matchParentSize(),
            )
        }
        Text(
            text = day.day.toString(),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (day.today) FontWeight.SemiBold else FontWeight.Normal,
            color = if (day.inMonth) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
            },
        )
        if (day.today) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .border(1.5.dp, MaterialTheme.colorScheme.primary, CircleShape),
            )
        }
        if (dots.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                dots.forEach { dot ->
                    Box(
                        modifier = Modifier
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(dot.tone.accentColor()),
                    )
                }
            }
        }
    }
}

/** 单条标记的底纹：实心、实线、虚线三种色带，按起止决定两端圆角。 */
@Composable
private fun CalendarBand(
    mark: PluginCalendarMark,
    roundStart: Boolean,
    roundEnd: Boolean,
    modifier: Modifier = Modifier,
) {
    val radius = 12.dp
    val shape = RoundedCornerShape(
        topStart = if (roundStart) radius else 0.dp,
        bottomStart = if (roundStart) radius else 0.dp,
        topEnd = if (roundEnd) radius else 0.dp,
        bottomEnd = if (roundEnd) radius else 0.dp,
    )
    when (mark.style) {
        PluginCalendarMarkStyle.SOLID -> Box(
            modifier = modifier.background(mark.tone.containerColor(), shape),
        )

        PluginCalendarMarkStyle.OUTLINED -> Box(
            modifier = modifier.border(1.5.dp, mark.tone.accentColor(), shape),
        )

        PluginCalendarMarkStyle.DASHED -> {
            val accent = mark.tone.accentColor()
            Box(
                modifier = modifier.drawBehind {
                    val radiusPx = radius.toPx()
                    val path = Path().apply {
                        addRoundRect(
                            RoundRect(
                                rect = Rect(Offset.Zero, size),
                                topLeft = CornerRadius(if (roundStart) radiusPx else 0f),
                                topRight = CornerRadius(if (roundEnd) radiusPx else 0f),
                                bottomRight = CornerRadius(if (roundEnd) radiusPx else 0f),
                                bottomLeft = CornerRadius(if (roundStart) radiusPx else 0f),
                            ),
                        )
                    }
                    drawPath(
                        path = path,
                        color = accent,
                        style = Stroke(
                            width = 1.5.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(
                                floatArrayOf(6.dp.toPx(), 4.dp.toPx()),
                            ),
                        ),
                    )
                },
            )
        }

        PluginCalendarMarkStyle.DOT -> Unit
    }
}

@Composable
private fun CalendarLegendItem(entry: PluginCalendarLegend) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (entry.style == PluginCalendarMarkStyle.DOT) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(entry.tone.accentColor()),
            )
        } else {
            Box(modifier = Modifier.size(width = 18.dp, height = 14.dp)) {
                CalendarBand(
                    mark = PluginCalendarMark(
                        tone = entry.tone,
                        style = entry.style,
                        rangeStart = true,
                        rangeEnd = true,
                    ),
                    roundStart = true,
                    roundEnd = true,
                    modifier = Modifier.matchParentSize(),
                )
            }
        }
        Text(
            text = entry.label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun PluginCalendarTone.accentColor(): Color = when (this) {
    PluginCalendarTone.PRIMARY -> MaterialTheme.colorScheme.primary
    PluginCalendarTone.SECONDARY -> MaterialTheme.colorScheme.secondary
    PluginCalendarTone.TERTIARY -> MaterialTheme.colorScheme.tertiary
    PluginCalendarTone.ERROR -> MaterialTheme.colorScheme.error
    PluginCalendarTone.NEUTRAL -> MaterialTheme.colorScheme.onSurfaceVariant
}

@Composable
private fun PluginCalendarTone.containerColor(): Color = when (this) {
    PluginCalendarTone.PRIMARY -> MaterialTheme.colorScheme.primaryContainer
    PluginCalendarTone.SECONDARY -> MaterialTheme.colorScheme.secondaryContainer
    PluginCalendarTone.TERTIARY -> MaterialTheme.colorScheme.tertiaryContainer
    PluginCalendarTone.ERROR -> MaterialTheme.colorScheme.errorContainer
    PluginCalendarTone.NEUTRAL -> MaterialTheme.colorScheme.surfaceContainerHighest
}

@Composable
private fun PluginBarChartView(
    node: PluginNode.BarChart,
    data: PluginDataResult?,
    onTrigger: (PluginAction) -> Unit,
) {
    val bars = data?.bars.orEmpty()
    if (bars.isEmpty()) return
    val reduceMotion = LocalReduceMotion.current
    val growth = remember(bars) { Animatable(if (reduceMotion) 1f else 0f) }
    LaunchedEffect(bars) {
        if (!reduceMotion) {
            growth.animateTo(1f, tween(LifeHubMotion.long))
        }
    }
    var selectedIndex by remember(bars) { mutableStateOf<Int?>(null) }
    // 切换样式不随数据刷新重置，默认柱状图。
    var lineMode by remember { mutableStateOf(false) }
    val selectedBar = selectedIndex?.let(bars::getOrNull)
    val hint = stringResource(
        if (lineMode) R.string.renderer_line_tap_hint else R.string.renderer_bar_tap_hint,
    )
    // 月份视图有 28–31 根柱子：收窄列宽，让更多日期在首屏可见。
    val compact = bars.size > 12
    val columnWidth = when {
        bars.size > 20 -> 26.dp
        compact -> 32.dp
        else -> 48.dp
    }
    val barWidth = if (compact) 18.dp else 22.dp

    PluginCard {
        Column(
            modifier = Modifier.padding(LifeHubSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.md),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = node.title,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                )
                if (node.showStyleToggle) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        ChartStyleOption(
                            text = stringResource(R.string.renderer_chart_bar_style),
                            selected = !lineMode,
                            onClick = { lineMode = false },
                        )
                        ChartStyleOption(
                            text = stringResource(R.string.renderer_chart_line_style),
                            selected = lineMode,
                            onClick = { lineMode = true },
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = selectedBar?.let {
                        stringResource(R.string.renderer_bar_detail, it.label, it.value)
                    } ?: hint,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (selectedBar != null) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
                val drilldown = node.action
                if (selectedBar != null && drilldown != null) {
                    TextButton(
                        onClick = {
                            onTrigger(
                                drilldown.withParams(
                                    buildMap {
                                        put("barLabel", selectedBar.label)
                                        put("barValue", selectedBar.value)
                                        selectedIndex?.let { put("barIndex", it.toString()) }
                                    },
                                ),
                            )
                        },
                    ) {
                        Text(stringResource(R.string.renderer_bar_drilldown))
                    }
                }
            }
            if (lineMode) {
                PluginLineChartView(
                    bars = bars,
                    selectedIndex = selectedIndex,
                    onSelect = { index ->
                        selectedIndex = if (selectedIndex == index) null else index
                    },
                    growth = growth.value,
                    columnWidth = columnWidth,
                )
            } else {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(LifeHubSpacing.sm)) {
                    itemsIndexed(bars) { index, bar ->
                        val selected = selectedIndex == index
                        val description = stringResource(
                            R.string.renderer_bar_detail,
                            bar.label,
                            bar.value,
                        )
                        Column(
                            modifier = Modifier
                                .width(columnWidth)
                                .height(132.dp)
                                .background(
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.surfaceContainerHighest
                                    } else {
                                        Color.Transparent
                                    },
                                    shape = RoundedCornerShape(16.dp),
                                )
                                .selectable(
                                    selected = selected,
                                    role = Role.Button,
                                    onClick = {
                                        selectedIndex = if (selected) null else index
                                    },
                                )
                                .semantics { contentDescription = description },
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Bottom,
                        ) {
                            // 默认只显示柱形，点选后再显示金额，避免与「点选查看金额」的交互重复。
                            if (selected) {
                                Text(
                                    text = bar.value,
                                    style = MaterialTheme.typography.labelSmall.merge(
                                        LifeHubType.tabularNumbers,
                                    ),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .width(barWidth)
                                    .height(
                                        (8 + 72 * bar.ratio.coerceIn(0f, 1f) * growth.value).dp,
                                    )
                                    .background(
                                        brush = Brush.verticalGradient(
                                            colors = listOf(
                                                MaterialTheme.colorScheme.primary,
                                                MaterialTheme.colorScheme.primary.copy(alpha = 0.55f),
                                            ),
                                        ),
                                        shape = RoundedCornerShape(
                                            topStart = 11.dp,
                                            topEnd = 11.dp,
                                            bottomEnd = 4.dp,
                                            bottomStart = 4.dp,
                                        ),
                                    ),
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = bar.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontWeight = if (selected) FontWeight.SemiBold else null,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 图表样式切换的小胶囊按钮（柱状图 / 折线图）。 */
@Composable
private fun ChartStyleOption(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val background = if (selected) {
        MaterialTheme.colorScheme.secondaryContainer
    } else {
        Color.Transparent
    }
    val foreground = if (selected) {
        MaterialTheme.colorScheme.onSecondaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(background)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = foreground,
            fontWeight = if (selected) FontWeight.SemiBold else null,
            maxLines = 1,
        )
    }
}

/** 折线趋势图：与柱状图共享选中状态、提示与下钻动作，默认按柱状图展示。 */
@Composable
private fun PluginLineChartView(
    bars: List<PluginBar>,
    selectedIndex: Int?,
    onSelect: (Int) -> Unit,
    growth: Float,
    columnWidth: Dp,
) {
    val scrollState = rememberScrollState()
    val density = LocalDensity.current
    val primary = MaterialTheme.colorScheme.primary
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val surfaceColor = MaterialTheme.colorScheme.surface
    val labelSelectedColor = MaterialTheme.colorScheme.onSurface
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val fraction = growth.coerceIn(0f, 1f)

    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        // 数据点较少时均分卡片宽度，点数多时保持最小列宽并可横向滑动。
        val neededWidth = columnWidth * bars.size.toFloat()
        val slot = if (neededWidth < maxWidth) maxWidth / bars.size.toFloat() else columnWidth
        val totalWidth = slot * bars.size.toFloat()
        val slotPx = with(density) { slot.toPx() }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(scrollState),
        ) {
            Box(
                modifier = Modifier
                    .width(totalWidth)
                    .height(118.dp)
                    .pointerInput(bars, slotPx) {
                        detectTapGestures { offset ->
                            val index = (offset.x / slotPx).toInt().coerceIn(0, bars.lastIndex)
                            onSelect(index)
                        }
                    },
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val top = 10.dp.toPx()
                    val bottom = size.height - 8.dp.toPx()
                    val chartHeight = bottom - top
                    drawLine(
                        color = gridColor.copy(alpha = 0.5f),
                        start = Offset(0f, bottom),
                        end = Offset(size.width, bottom),
                        strokeWidth = 1.dp.toPx(),
                    )
                    drawLine(
                        color = gridColor.copy(alpha = 0.35f),
                        start = Offset(0f, top + chartHeight / 2f),
                        end = Offset(size.width, top + chartHeight / 2f),
                        strokeWidth = 1.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 8f)),
                    )
                    val points = bars.mapIndexed { index, bar ->
                        val ratio = bar.ratio.coerceIn(0f, 1f)
                        Offset(
                            x = slotPx * index + slotPx / 2f,
                            y = bottom - chartHeight * ratio * fraction,
                        )
                    }
                    if (points.size > 1) {
                        val areaPath = Path().apply {
                            moveTo(points.first().x, bottom)
                            points.forEach { lineTo(it.x, it.y) }
                            lineTo(points.last().x, bottom)
                            close()
                        }
                        drawPath(
                            path = areaPath,
                            brush = Brush.verticalGradient(
                                colors = listOf(
                                    primary.copy(alpha = 0.26f),
                                    primary.copy(alpha = 0.02f),
                                ),
                                startY = top,
                                endY = bottom,
                            ),
                        )
                        val linePath = Path().apply {
                            moveTo(points.first().x, points.first().y)
                            points.drop(1).forEach { lineTo(it.x, it.y) }
                        }
                        drawPath(
                            path = linePath,
                            color = primary,
                            style = Stroke(
                                width = 2.5.dp.toPx(),
                                cap = StrokeCap.Round,
                                join = StrokeJoin.Round,
                            ),
                        )
                    }
                    points.forEachIndexed { index, point ->
                        val selected = index == selectedIndex
                        if (selected) {
                            drawCircle(
                                color = primary.copy(alpha = 0.18f),
                                radius = 9.dp.toPx(),
                                center = point,
                            )
                        }
                        drawCircle(
                            color = primary,
                            radius = if (selected) 4.dp.toPx() else 2.5.dp.toPx(),
                            center = point,
                        )
                        if (selected) {
                            drawCircle(
                                color = surfaceColor,
                                radius = 1.6.dp.toPx(),
                                center = point,
                            )
                        }
                    }
                }
            }
            Row(modifier = Modifier.width(totalWidth)) {
                bars.forEachIndexed { index, bar ->
                    val selected = index == selectedIndex
                    Text(
                        text = bar.label,
                        modifier = Modifier.width(slot),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (selected) labelSelectedColor else labelColor,
                        fontWeight = if (selected) FontWeight.SemiBold else null,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun PluginDonutChartView(
    node: PluginNode.DonutChart,
    data: PluginDataResult?,
) {
    val segments = data?.segments.orEmpty()
    if (segments.isEmpty()) return

    // 第 5 名出现并列时把它一起留在右侧图例，避免同值分类被拆到下方独立区域。
    val legendCount = remember(segments) {
        var count = minOf(5, segments.size)
        if (count < segments.size) {
            val boundary = segments[count - 1].value
            while (count < segments.size && segments[count].value == boundary) {
                count++
            }
        }
        count
    }

    val reduceMotion = LocalReduceMotion.current
    val growth = remember(segments) { Animatable(if (reduceMotion) 1f else 0f) }
    LaunchedEffect(segments) {
        if (!reduceMotion) {
            growth.animateTo(1f, tween(LifeHubMotion.long))
        }
    }
    val palette = LocalLifeHubChartColors.current.series
    val trackColor = MaterialTheme.colorScheme.surfaceVariant
    val total = data?.chartTotal.orEmpty()

    PluginCard {
        Column(
            modifier = Modifier.padding(LifeHubSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.lg),
        ) {
            Text(
                text = node.title,
                style = MaterialTheme.typography.titleMedium,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier.size(132.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val strokeWidth = 20.dp.toPx()
                        val inset = strokeWidth / 2
                        val arcSize = Size(size.width - strokeWidth, size.height - strokeWidth)
                        drawArc(
                            color = trackColor,
                            startAngle = 0f,
                            sweepAngle = 360f,
                            useCenter = false,
                            topLeft = Offset(inset, inset),
                            size = arcSize,
                            style = Stroke(width = strokeWidth),
                        )
                        var startAngle = -90f
                        segments.forEachIndexed { index, segment ->
                            val sweep = segment.ratio.coerceIn(0f, 1f) * 360f
                            if (sweep > 0f) {
                                val gap = if (segments.size > 1 && sweep > 6f) 2.4f else 0f
                                drawArc(
                                    color = palette[index % palette.size],
                                    startAngle = startAngle + gap / 2,
                                    sweepAngle = ((sweep - gap).coerceAtLeast(0.6f) * growth.value),
                                    useCenter = false,
                                    topLeft = Offset(inset, inset),
                                    size = arcSize,
                                    style = Stroke(width = strokeWidth, cap = StrokeCap.Butt),
                                )
                            }
                            startAngle += sweep
                        }
                    }
                    Column(
                        modifier = Modifier.padding(horizontal = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = stringResource(R.string.renderer_chart_total),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                        val totalStyle = when {
                            total.length >= 10 -> MaterialTheme.typography.titleSmall
                            total.length >= 7 -> MaterialTheme.typography.titleMedium
                            else -> MaterialTheme.typography.headlineSmall
                        }
                        Text(
                            text = total,
                            style = totalStyle.merge(LifeHubType.tabularNumbers),
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(modifier = Modifier.width(LifeHubSpacing.lg))
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.sm),
                ) {
                    segments.take(legendCount).forEachIndexed { index, segment ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .background(
                                        color = palette[index % palette.size],
                                        shape = CircleShape,
                                    ),
                            )
                            Spacer(modifier = Modifier.width(LifeHubSpacing.sm))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = segment.label,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = segment.value,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Text(
                                text = chartPercentLabel(segment.ratio),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            if (segments.size > legendCount) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                segments.drop(legendCount).forEachIndexed { index, segment ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .background(
                                    color = palette[(index + legendCount) % palette.size],
                                    shape = CircleShape,
                                ),
                        )
                        Spacer(modifier = Modifier.width(LifeHubSpacing.sm))
                        Text(
                            text = segment.label,
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            text = segment.value,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(modifier = Modifier.width(LifeHubSpacing.md))
                        Text(
                            text = chartPercentLabel(segment.ratio),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

/** 非零分片占比不足 1% 时显示 <1%，避免「有金额却显示 0%」的歧义。 */
private fun chartPercentLabel(ratio: Float): String {
    val percent = (ratio * 100).roundToInt()
    return if (percent == 0 && ratio > 0f) "<1%" else "$percent%"
}

@Composable
private fun PluginGeoMapCard(
    node: PluginNode.GeoMap,
    data: PluginDataResult?,
    onRegionTrigger: (PluginAction, Map<String, String>) -> Unit,
) {
    val map = data?.geo
    PluginCard {
        Column(
            modifier = Modifier.padding(LifeHubSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.sm),
        ) {
            if (map == null) {
                if (data?.isError == true) {
                    Text(
                        text = data.emptyTitle.ifBlank { "地图加载失败" },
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
                            text = "地图加载中…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                return@Column
            }
            if (map.title.isNotBlank()) {
                Text(
                    text = map.title,
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            if (map.subtitle.isNotBlank()) {
                Text(
                    text = map.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            GeoMapCanvas(
                node = node,
                map = map,
                onRegionTrigger = onRegionTrigger,
            )
            GeoMapLegend(map)
        }
    }
}

@Composable
private fun GeoMapCanvas(
    node: PluginNode.GeoMap,
    map: PluginGeoMapData,
    onRegionTrigger: (PluginAction, Map<String, String>) -> Unit,
) {
    val aspect = map.aspectRatio
        .takeIf { it.isFinite() && it > 0.1f }
        ?.coerceIn(0.35f, 3.2f)
        ?: 1.3f
    BoxWithConstraints(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        val availableWidth = if (maxWidth > 0.dp) maxWidth else 1.dp
        val mapWidth = minOf(availableWidth, node.height.dp * aspect)
        val mapHeight = mapWidth / aspect
        val density = LocalDensity.current
        val widthPx = with(density) { mapWidth.toPx() }
        val heightPx = with(density) { mapHeight.toPx() }
        val tapRadiusPx = with(density) { 22.dp.toPx() }
        val geometry = remember(map, widthPx, heightPx, tapRadiusPx) {
            buildGeoGeometry(map, widthPx, heightPx, tapRadiusPx)
        }
        val textMeasurer = rememberTextMeasurer()
        val labelStyle = MaterialTheme.typography.labelSmall.copy(
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium,
        )
        val seaColor = MaterialTheme.colorScheme.surfaceContainerLowest
        val landColor = MaterialTheme.colorScheme.surfaceContainerHigh
        val litColor = MaterialTheme.colorScheme.primary
        val thinLineColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)
        val provinceLineColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.95f)
        val labelBackground = MaterialTheme.colorScheme.surface.copy(alpha = 0.82f)
        val labelColor = MaterialTheme.colorScheme.onSurface
        val mapDescription = buildString {
            append(map.title.ifBlank { "行政区地图" })
            val selectable = map.regions.count { it.interactive }
            if (selectable > 0) append("，$selectable 个可点亮区域")
            append("，点击区域查看详情")
            if (node.zoomable) append("，支持双指缩放和拖动")
        }
        val borderWidth = with(density) { 1.dp.toPx() }
        val cornerRadius = CornerRadius(with(density) { 20.dp.toPx() })
        var mapScale by remember { mutableFloatStateOf(1f) }
        var mapOffset by remember { mutableStateOf(Offset.Zero) }
        LaunchedEffect(widthPx, heightPx) {
            mapOffset = clampMapOffset(mapOffset, mapScale, widthPx, heightPx)
        }
        fun applyScale(newScale: Float) {
            val clamped = newScale.coerceIn(1f, 4f)
            if (clamped <= 1.01f) {
                mapScale = 1f
                mapOffset = Offset.Zero
            } else {
                val center = Offset(widthPx / 2f, heightPx / 2f)
                val ratio = clamped / mapScale
                mapOffset = clampMapOffset(
                    center + (mapOffset - center) * ratio,
                    clamped,
                    widthPx,
                    heightPx,
                )
                mapScale = clamped
            }
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
        Box(modifier = Modifier.size(mapWidth, mapHeight)) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .semantics { contentDescription = mapDescription }
                    .pointerInput(geometry, node.action, node.zoomable) {
                        if (!node.zoomable) {
                            detectTapGestures { position ->
                                val action = node.action ?: return@detectTapGestures
                                val region = geometry.hitTest(position) ?: return@detectTapGestures
                                onRegionTrigger(action, region.actionParams())
                            }
                            return@pointerInput
                        }
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            var pastTouchSlop = false
                            var didTransform = false
                            var totalPan = Offset.Zero
                            var event = awaitPointerEvent()
                            while (event.changes.any { it.pressed }) {
                                val pressedCount = event.changes.count { it.pressed }
                                val panChange = event.calculatePan()
                                if (pressedCount >= 2) {
                                    didTransform = true
                                    pastTouchSlop = true
                                    val centroid = event.calculateCentroid(useCurrent = true)
                                    val zoomChange = event.calculateZoom()
                                    val newScale = (mapScale * zoomChange).coerceIn(1f, 4f)
                                    if (newScale <= 1f) {
                                        mapScale = 1f
                                        mapOffset = Offset.Zero
                                    } else {
                                        val factor = newScale / mapScale
                                        mapOffset = clampMapOffset(
                                            centroid + (mapOffset - centroid) * factor + panChange,
                                            newScale,
                                            widthPx,
                                            heightPx,
                                        )
                                        mapScale = newScale
                                    }
                                    event.changes.forEach { it.consume() }
                                } else {
                                    totalPan += panChange
                                    if (!pastTouchSlop &&
                                        totalPan.getDistance() > viewConfiguration.touchSlop
                                    ) {
                                        pastTouchSlop = true
                                        didTransform = true
                                    }
                                    if (pastTouchSlop && mapScale > 1f) {
                                        mapOffset = clampMapOffset(
                                            mapOffset + panChange,
                                            mapScale,
                                            widthPx,
                                            heightPx,
                                        )
                                        event.changes.forEach { it.consume() }
                                    }
                                }
                                event = awaitPointerEvent()
                            }
                            val tapAction = node.action
                            if (!didTransform && !pastTouchSlop && tapAction != null) {
                                val base = Offset(
                                    (down.position.x - mapOffset.x) / mapScale,
                                    (down.position.y - mapOffset.y) / mapScale,
                                )
                                val region = geometry.hitTest(
                                    base,
                                    tapRadiusPx / mapScale,
                                ) ?: return@awaitEachGesture
                                onRegionTrigger(tapAction, region.actionParams())
                            }
                        }
                    },
            ) {
                drawRoundRect(color = seaColor, cornerRadius = cornerRadius)
                val rounded = Path().apply {
                    addRoundRect(
                        RoundRect(
                            rect = Rect(0f, 0f, size.width, size.height),
                            cornerRadius = cornerRadius,
                        ),
                    )
                }
                clipPath(rounded) {
                    withTransform({
                        translate(mapOffset.x, mapOffset.y)
                        scale(mapScale, mapScale, pivot = Offset.Zero)
                    }) {
                        // 缩放时按当前倍率反比补偿描边宽度，防止放大 3×–4× 后省市界线变粗盖住小区县。
                        val invScale = 1f / mapScale.coerceAtLeast(1f)
                        geometry.shapes.forEach { shape ->
                            val region = shape.region
                            if (region.level != PluginGeoLevel.PROVINCE && region.name.isNotBlank()) {
                                drawPath(
                                    path = shape.path,
                                    color = if (region.lit) litColor.copy(alpha = 0.86f) else landColor,
                                )
                            }
                        }
                        geometry.shapes.forEach { shape ->
                            val region = shape.region
                            if (region.level != PluginGeoLevel.PROVINCE) {
                                drawPath(
                                    path = shape.path,
                                    color = if (region.lit) litColor else thinLineColor,
                                    style = Stroke(
                                        width = (if (region.lit) 1.2f else 0.7f).dp.toPx() * invScale,
                                    ),
                                )
                            }
                        }
                        geometry.shapes.forEach { shape ->
                            if (shape.region.level == PluginGeoLevel.PROVINCE) {
                                drawPath(
                                    path = shape.path,
                                    color = provinceLineColor,
                                    style = Stroke(width = 1.8f.dp.toPx() * invScale),
                                )
                            }
                        }
                    }
                }
                // 标签绘制在缩放变换之外：字号随缩放温和增大，避免放大后被文字盖住。
                val placed = mutableListOf<Rect>()
                val paddingX = 3.dp.toPx()
                val paddingY = 1.5.dp.toPx()
                geometry.labels.forEach { label ->
                    val center = Offset(
                        x = label.position.x * mapScale + mapOffset.x,
                        y = label.position.y * mapScale + mapOffset.y,
                    )
                    if (center.x < -48f || center.x > size.width + 48f ||
                        center.y < -48f || center.y > size.height + 48f
                    ) {
                        return@forEach
                    }
                    val baseSize = if (label.province) 12f else 10f
                    val zoomFactor = 1f + (mapScale - 1f) * 0.22f
                    val fontSize = (baseSize * label.areaFactor * zoomFactor).coerceIn(8.5f, 22f)
                    val layout = textMeasurer.measure(
                        text = AnnotatedString(label.text),
                        style = labelStyle.copy(
                            color = labelColor,
                            fontSize = fontSize.sp,
                        ),
                        maxLines = 1,
                    )
                    val textWidth = layout.size.width.toFloat()
                    val textHeight = layout.size.height.toFloat()
                    if (textWidth <= 0f || textHeight <= 0f) return@forEach
                    val maxLeft = (size.width - textWidth - 2f).coerceAtLeast(2f)
                    val maxTop = (size.height - textHeight - 2f).coerceAtLeast(2f)
                    val left = (center.x - textWidth / 2f).coerceIn(2f, maxLeft)
                    val top = (center.y - textHeight / 2f).coerceIn(2f, maxTop)
                    val rect = Rect(
                        left - paddingX,
                        top - paddingY,
                        left + textWidth + paddingX,
                        top + textHeight + paddingY,
                    )
                    if (placed.any { it.overlaps(rect) }) return@forEach
                    placed += rect
                    drawRoundRect(
                        color = labelBackground,
                        topLeft = rect.topLeft,
                        size = rect.size,
                        cornerRadius = CornerRadius(4.dp.toPx()),
                    )
                    drawText(layout, topLeft = Offset(left, top))
                }
                drawRoundRect(
                    color = thinLineColor,
                    cornerRadius = cornerRadius,
                    style = Stroke(width = borderWidth),
                )
            }
        }
        if (node.zoomable) {
            Spacer(modifier = Modifier.height(6.dp))
            GeoMapZoomSlider(
                scale = mapScale,
                onScaleChange = { applyScale(it) },
            )
        }
        }
    }
}

/** 地图外的平滑倍率滑块与快捷微调按钮：不遮挡地图内容，单手也可精细放大。 */
@Composable
private fun GeoMapZoomSlider(
    scale: Float,
    onScaleChange: (Float) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .semantics { contentDescription = "地图缩放倍率" },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(LifeHubSpacing.xs),
    ) {
        TextButton(
            onClick = { onScaleChange((scale - 0.5f).coerceAtLeast(1f)) },
            enabled = scale > 1.01f,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
            modifier = Modifier.widthIn(min = 40.dp),
        ) {
            Text(
                text = "−",
                style = MaterialTheme.typography.titleMedium,
            )
        }
        Slider(
            value = scale,
            onValueChange = onScaleChange,
            valueRange = 1f..4f,
            modifier = Modifier.weight(1f),
        )
        TextButton(
            onClick = { onScaleChange((scale + 0.5f).coerceAtMost(4f)) },
            enabled = scale < 3.99f,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
            modifier = Modifier.widthIn(min = 40.dp),
        ) {
            Text(
                text = "+",
                style = MaterialTheme.typography.titleMedium,
            )
        }
        Text(
            text = String.format(Locale.US, "%.1f×", scale),
            style = MaterialTheme.typography.labelMedium.merge(LifeHubType.tabularNumbers),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (scale > 1.01f) {
            TextButton(
                onClick = { onScaleChange(1f) },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
            ) {
                Text("复位")
            }
        }
    }
}

@Composable
private fun GeoMapLegend(map: PluginGeoMapData) {
    val hasProvince = map.regions.any { it.level == PluginGeoLevel.PROVINCE }
    val thinLevels = map.regions
        .filter { it.level != PluginGeoLevel.PROVINCE }
        .map { it.level }
        .distinct()
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(LifeHubSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.86f), CircleShape),
            )
            Text(
                text = "已点亮",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (hasProvince) {
            GeoMapLegendItem(
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.95f),
                thickness = 1.8.dp,
                label = "省界",
            )
        }
        if (PluginGeoLevel.COUNTY in thinLevels) {
            GeoMapLegendItem(
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.55f),
                thickness = 0.7.dp,
                label = "区县界",
            )
        }
        if (PluginGeoLevel.CITY in thinLevels) {
            GeoMapLegendItem(
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.55f),
                thickness = 0.7.dp,
                label = "市界",
            )
        }
        Spacer(modifier = Modifier.weight(1f))
        val litCount = map.regions.count { it.lit }
        if (litCount > 0) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ) {
                Text(
                    text = "已点亮 $litCount",
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(
                        horizontal = LifeHubSpacing.sm,
                        vertical = 4.dp,
                    ),
                )
            }
        }
    }
}

@Composable
private fun GeoMapLegendItem(color: Color, thickness: Dp, label: String) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = LifeHubSpacing.sm, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Canvas(modifier = Modifier.size(width = 16.dp, height = 8.dp)) {
                drawLine(
                    color = color,
                    start = Offset(0f, size.height / 2f),
                    end = Offset(size.width, size.height / 2f),
                    strokeWidth = thickness.toPx(),
                    cap = StrokeCap.Round,
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

private class GeoShape(
    val region: PluginGeoRegion,
    val path: Path,
    val bounds: Rect,
    val center: Offset,
)

private class GeoLabel(
    val text: String,
    val position: Offset,
    val priority: Int,
    /** 省名字号随面积与缩放自适应；区县固定为基础字号。 */
    val areaFactor: Float = 1f,
    val province: Boolean = false,
)

private class GeoGeometry(
    val shapes: List<GeoShape>,
    val labels: List<GeoLabel>,
    private val widthPx: Float,
    private val heightPx: Float,
    private val tapRadiusPx: Float,
) {
    private val interactiveShapes: List<GeoShape> =
        shapes.filter { it.region.interactive }

    fun hitTest(position: Offset, tapRadius: Float = tapRadiusPx): PluginGeoRegion? {
        if (widthPx <= 0f || heightPx <= 0f) return null
        val nx = position.x / widthPx
        val ny = position.y / heightPx
        // 多个嵌套/相邻区域同时命中时优先选外接框最小的目标（如被河北包围的北京/天津或城中区）。
        interactiveShapes
            .filter { shape ->
                shape.bounds.contains(position) && pointInRings(shape.region.rings, nx, ny)
            }
            .minByOrNull { shape -> shape.bounds.width * shape.bounds.height }
            ?.let { return it.region }

        // 小区域或岛屿难以精确点中时，选择最近的区域中心。
        var nearest: GeoShape? = null
        var nearestDistance = tapRadius * tapRadius
        interactiveShapes.forEach { shape ->
            val dx = shape.center.x - position.x
            val dy = shape.center.y - position.y
            val distance = dx * dx + dy * dy
            if (distance <= nearestDistance) {
                nearestDistance = distance
                nearest = shape
            }
        }
        return nearest?.region
    }
}

private fun clampMapOffset(
    offset: Offset,
    scale: Float,
    widthPx: Float,
    heightPx: Float,
): Offset {
    if (scale <= 1f) return Offset.Zero
    val maxX = widthPx * (scale - 1f)
    val maxY = heightPx * (scale - 1f)
    return Offset(
        x = offset.x.coerceIn(-maxX, 0f),
        y = offset.y.coerceIn(-maxY, 0f),
    )
}

private fun buildGeoGeometry(
    map: PluginGeoMapData,
    widthPx: Float,
    heightPx: Float,
    tapRadiusPx: Float,
): GeoGeometry {
    val shapes = ArrayList<GeoShape>(map.regions.size)
    map.regions.forEach { region ->
        val path = Path()
        path.fillType = PathFillType.EvenOdd
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        region.rings.forEach { ring ->
            if (ring.size < 3) return@forEach
            ring.forEachIndexed { index, point ->
                val x = point.x * widthPx
                val y = point.y * heightPx
                if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y
            }
            path.close()
        }
        if (minX > maxX) {
            minX = 0f
            minY = 0f
            maxX = widthPx
            maxY = heightPx
        }
        val center = Offset(
            x = (region.labelX * widthPx).coerceIn(0f, widthPx),
            y = (region.labelY * heightPx).coerceIn(0f, heightPx),
        )
        shapes += GeoShape(
            region = region,
            path = path,
            bounds = Rect(minX, minY, maxX, maxY),
            center = center,
        )
    }
    val labels = shapes.mapNotNull { shape ->
        val region = shape.region
        val text = region.label
        if (text.isBlank()) return@mapNotNull null
        val priority = when {
            region.lit -> 2
            region.level != PluginGeoLevel.PROVINCE -> 1
            else -> 0
        }
        val area = if (widthPx > 0f && heightPx > 0f) {
            (shape.bounds.width * shape.bounds.height / (widthPx * heightPx)).coerceIn(0f, 1f)
        } else {
            0f
        }
        val areaFactor = if (region.level == PluginGeoLevel.PROVINCE) {
            (0.9f + 0.6f * sqrt(area)).coerceIn(0.9f, 1.35f)
        } else {
            1f
        }
        GeoLabel(
            text = text,
            position = shape.center,
            priority = priority,
            areaFactor = areaFactor,
            province = region.level == PluginGeoLevel.PROVINCE,
        )
    }.sortedByDescending { it.priority }
    return GeoGeometry(
        shapes = shapes,
        labels = labels,
        widthPx = widthPx,
        heightPx = heightPx,
        tapRadiusPx = tapRadiusPx,
    )
}

private fun pointInRings(rings: List<List<PluginGeoPoint>>, x: Float, y: Float): Boolean {
    var inside = false
    rings.forEach { ring ->
        if (ring.size < 3) return@forEach
        var j = ring.lastIndex
        var i = 0
        while (i < ring.size) {
            val xi = ring[i].x
            val yi = ring[i].y
            val xj = ring[j].x
            val yj = ring[j].y
            if ((yi > y) != (yj > y) &&
                x < (xj - xi) * (y - yi) / (yj - yi) + xi
            ) {
                inside = !inside
            }
            j = i
            i += 1
        }
    }
    return inside
}

private fun PluginGeoRegion.actionParams(): Map<String, String> = buildMap {
    put("regionId", id)
    put("regionName", name)
    put("level", level.name.lowercase(Locale.ROOT))
    put("lit", if (lit) "1" else "0")
    if (note.isNotBlank()) put("note", note)
    if (parentId.isNotBlank()) put("parentId", parentId)
    if (parentName.isNotBlank()) put("parentName", parentName)
    if (provinceId.isNotBlank()) put("provinceId", provinceId)
    if (provinceName.isNotBlank()) put("provinceName", provinceName)
    putAll(params)
}

@Composable
private fun PluginRating(
    node: PluginNode.Rating,
    value: Int,
    onSelect: (Int) -> Unit,
) {
    val max = node.max.coerceIn(1, 5)
    val selected = value.coerceIn(0, max)
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.sm),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = node.label.ifBlank { "地区评分" },
                style = MaterialTheme.typography.titleSmall,
            )
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = if (selected == 0) "未评分" else "$selected 星",
                style = MaterialTheme.typography.labelMedium,
                color = if (selected == 0) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.primary
                },
            )
        }
        Row(
            modifier = Modifier.selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(LifeHubSpacing.xs),
        ) {
            (1..max).forEach { star ->
                val active = star <= selected
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .selectable(
                            selected = selected == star,
                            role = Role.RadioButton,
                            onClick = { onSelect(star) },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(
                            if (active) R.drawable.ic_star else R.drawable.ic_star_outline,
                        ),
                        contentDescription = "$star 星",
                        tint = if (active) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.outline
                        },
                        modifier = Modifier.size(32.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun PluginChips(
    node: PluginNode.Chips,
    selected: String,
    onSelect: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.sm)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LifeHubSpacing.xs),
        ) {
            Text(
                text = node.label,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            HelpBadge(help = node.help)
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(LifeHubSpacing.sm)) {
            items(node.options, key = { it.value }) { option ->
                FilterChip(
                    selected = selected == option.value,
                    onClick = { onSelect(option.value) },
                    label = { Text(option.label) },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PluginSegmented(
    node: PluginNode.Segmented,
    selected: String,
    onSelect: (String) -> Unit,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val optionCount = node.options.size.coerceAtLeast(1)
        // 手机端窄分段按钮（例如 Row 内“支出/收入”或三选项“用存款消费”）隐藏勾选图标并收紧内边距，避免文字被挤成省略号。
        val compact = maxWidth / optionCount < 116.dp
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            node.options.forEachIndexed { index, option ->
                SegmentedButton(
                    selected = selected == option.value,
                    onClick = { onSelect(option.value) },
                    shape = SegmentedButtonDefaults.itemShape(index, node.options.size),
                    icon = if (compact) {
                        {}
                    } else {
                        { SegmentedButtonDefaults.Icon(selected == option.value) }
                    },
                ) {
                    Text(
                        text = option.label,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PluginDatePickerField(
    node: PluginNode.DatePicker,
    value: String,
    onValueChange: (String) -> Unit,
) {
    val formatter = remember { DateTimeFormatter.ofPattern("M月d日") }
    val date = remember(value) {
        runCatching { LocalDate.parse(value) }.getOrNull()
            ?: if (value.isBlank() && node.defaultToday) LocalDate.now() else null
    }
    var showDialog by remember { mutableStateOf(false) }
    val displayText = date?.format(formatter).orEmpty()
    val a11yLabel = if (displayText.isNotBlank()) {
        "${node.placeholder.ifBlank { "选择日期" }}：$displayText"
    } else {
        node.placeholder.ifBlank { "选择日期" }
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .semantics { contentDescription = a11yLabel }
            .clickable(role = Role.Button, onClickLabel = a11yLabel) { showDialog = true },
    ) {
        OutlinedTextField(
            value = displayText,
            onValueChange = {},
            modifier = Modifier.fillMaxWidth(),
            enabled = false,
            readOnly = true,
            label = node.placeholder
                .takeIf { it.isNotBlank() }
                ?.let { hint ->
                    {
                        Text(
                            text = hint,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
            trailingIcon = {
                Icon(
                    painter = painterResource(R.drawable.ic_arrow_down),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            },
            singleLine = true,
            shape = MaterialTheme.shapes.medium,
            textStyle = MaterialTheme.typography.bodyLarge,
            colors = OutlinedTextFieldDefaults.colors(
                disabledTextColor = MaterialTheme.colorScheme.onSurface,
                disabledBorderColor = MaterialTheme.colorScheme.outline,
                disabledLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                disabledPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant,
                disabledTrailingIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
            ),
        )
    }
    if (showDialog) {
        val state = rememberDatePickerState(
            initialSelectedDateMillis = date
                ?.atStartOfDay(ZoneOffset.UTC)
                ?.toInstant()
                ?.toEpochMilli(),
        )
        DatePickerDialog(
            onDismissRequest = { showDialog = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        state.selectedDateMillis?.let { millis ->
                            onValueChange(
                                Instant.ofEpochMilli(millis)
                                    .atZone(ZoneOffset.UTC)
                                    .toLocalDate()
                                    .toString(),
                            )
                        }
                        showDialog = false
                    },
                ) {
                    Text("确定")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDialog = false }) {
                    Text("取消")
                }
            },
        ) {
            DatePicker(state = state)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PluginTimePickerField(
    node: PluginNode.TimePicker,
    value: String,
    onSelect: (String) -> Unit,
) {
    val parsed = remember(value) { parseTimeValue(value) }
    var showDialog by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.sm)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LifeHubSpacing.xs),
        ) {
            Text(
                text = node.label,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            HelpBadge(help = node.help)
        }
        OutlinedButton(
            onClick = { showDialog = true },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = parsed?.let { (hour, minute) -> formatTimeValue(hour, minute) }
                    ?: "选择时间",
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    if (showDialog) {
        val now = LocalTime.now()
        val state = rememberTimePickerState(
            initialHour = parsed?.first ?: now.hour,
            initialMinute = parsed?.second ?: now.minute,
            is24Hour = true,
        )
        AlertDialog(
            onDismissRequest = { showDialog = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        onSelect(formatTimeValue(state.hour, state.minute))
                        showDialog = false
                    },
                ) {
                    Text("确定")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDialog = false }) {
                    Text("取消")
                }
            },
            text = { TimePicker(state = state) },
        )
    }
}

/** 解析 `HH:mm`；格式不对时返回 null，由宿主回退到当前时间。 */
private fun parseTimeValue(value: String): Pair<Int, Int>? {
    val parts = value.split(':')
    if (parts.size != 2) return null
    val hour = parts[0].toIntOrNull() ?: return null
    val minute = parts[1].toIntOrNull() ?: return null
    if (hour !in 0..23 || minute !in 0..59) return null
    return hour to minute
}

private fun formatTimeValue(hour: Int, minute: Int): String = "%02d:%02d".format(hour, minute)

@Composable
private fun PluginSelector(
    node: PluginNode.Selector,
    selected: String,
    onSelect: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val current = node.options.firstOrNull { it.value == selected }
        ?: node.options.firstOrNull()
    val iconRes = when (node.icon) {
        PluginSelectorIcons.FILTER -> R.drawable.ic_filter
        PluginSelectorIcons.SORT -> R.drawable.ic_sort_desc
        else -> null
    }
    Box(modifier = Modifier.fillMaxWidth()) {
        OutlinedButton(
            onClick = { expanded = true },
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(
                horizontal = LifeHubSpacing.md,
                vertical = LifeHubSpacing.sm,
            ),
        ) {
            if (iconRes != null) {
                Icon(
                    painter = painterResource(iconRes),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(LifeHubSpacing.xs))
            }
            Text(
                text = current?.label ?: node.label.orEmpty(),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Start,
            )
            Icon(
                painter = painterResource(R.drawable.ic_arrow_down),
                contentDescription = node.label,
                modifier = Modifier.size(16.dp),
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            node.options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option.label) },
                    trailingIcon = if (option.value == current?.value) {
                        {
                            Text(
                                text = "✓",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    } else {
                        null
                    },
                    onClick = {
                        expanded = false
                        if (option.value != selected) onSelect(option.value)
                    },
                )
            }
        }
    }
}

@Composable
private fun PluginRecordListView(
    node: PluginNode.RecordList,
    data: PluginDataResult?,
    onTrigger: (PluginAction) -> Unit,
    onLoadMore: ((Int) -> Unit)? = null,
) {
    if (data == null) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = LifeHubSpacing.sm),
            horizontalArrangement = Arrangement.spacedBy(LifeHubSpacing.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                strokeWidth = 2.dp,
            )
            Text(
                text = stringResource(R.string.renderer_loading),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }

    if (data.items.isEmpty()) {
        val onRetry = LocalPluginRefresh.current
        PluginCard {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(LifeHubSpacing.xxl),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.sm),
            ) {
                if (data.isError) {
                    ErrorStateBadge(size = 96.dp)
                } else {
                    EmptyStateIllustration(size = 96.dp)
                }
                Text(
                    text = data.emptyTitle.ifBlank { node.emptyTitle },
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                )
                val message = data.emptyMessage.ifBlank { node.emptyMessage }
                if (message.isNotBlank()) {
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
                if (data.isError) {
                    // 加载失败时给出明确的重试入口，而不是只留一句错误文案。
                    FilledTonalButton(onClick = { onRetry(PluginRefreshRequest.ALL) }) {
                        Text(stringResource(R.string.renderer_retry))
                    }
                } else {
                    node.emptyActionLabel?.takeIf { it.isNotBlank() }?.let { label ->
                        node.emptyAction?.let { action ->
                            LifeHubPrimaryButton(onClick = { onTrigger(action) }) {
                                Text(label)
                            }
                        }
                    }
                }
            }
        }
        return
    }

    if (data.items.any { it.roomy }) {
        RoomyRecordList(items = data.items, onTrigger = onTrigger)
        return
    }

    val collapsible = node.collapsedCount > 0 && data.items.size > node.collapsedCount
    var expanded by remember(node.sourceId, node.collapsedCount) {
        mutableStateOf(false)
    }
    val visibleItems = if (collapsible && !expanded) {
        data.items.take(node.collapsedCount)
    } else {
        data.items
    }

    // 同一天的记录合并到一张卡片，日期头在卡片内部，行与行之间用分割线。
    val groups = visibleItems.groupBy { it.groupTitle }
    Column(verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.md)) {
        groups.forEach { (groupTitle, items) ->
            PluginCard {
                Column {
                    if (groupTitle.isNotBlank()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(
                                    horizontal = LifeHubSpacing.lg,
                                    vertical = LifeHubSpacing.md,
                                ),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = groupTitle,
                                style = MaterialTheme.typography.titleSmall,
                            )
                            items.firstOrNull { it.groupTotal.isNotBlank() }
                                ?.let { item ->
                                    Text(
                                        text = item.groupTotal,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }

                    items.forEachIndexed { index, item ->
                        key(item.id) {
                            RecordRow(item = item, onTrigger = onTrigger)
                        }
                        if (index != items.lastIndex) {
                            HorizontalDivider(
                                modifier = Modifier.padding(start = 68.dp),
                                color = MaterialTheme.colorScheme.outlineVariant,
                            )
                        }
                    }
                }
            }
        }
        if (collapsible) {
            PluginCard {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { expanded = !expanded }
                        .padding(
                            horizontal = LifeHubSpacing.lg,
                            vertical = LifeHubSpacing.md,
                        ),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        painter = painterResource(
                            if (expanded) R.drawable.ic_arrow_up else R.drawable.ic_arrow_down,
                        ),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.width(LifeHubSpacing.xs))
                    Text(
                        text = if (expanded) {
                            stringResource(R.string.renderer_collapse)
                        } else {
                            stringResource(
                                R.string.renderer_expand_rest,
                                data.items.size - node.collapsedCount,
                            )
                        },
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
        onLoadMore?.let { loadMore ->
            FilledTonalButton(
                onClick = { loadMore(data.items.size) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(node.loadMoreLabel)
            }
        }
    }
}

/** 滑动行的锚点，Settled 始终存在。 */
private enum class SwipeAnchor { Settled, StartToEnd, EndToStart }

private data class SwipeVisual(
    val direction: SwipeAnchor,
    val progress: Float,
)

private data class SwipeThresholds(
    val positional: Float,
    val velocityPx: Float,
)

/** 插件未填写或填写非法值时回退到宿主默认值。 */
private fun Float?.sanitizedSwipePositionalThreshold(): Float =
    this?.takeIf { it.isFinite() }
        ?.coerceIn(
            PluginSwipeDefaults.MIN_POSITIONAL_THRESHOLD,
            PluginSwipeDefaults.MAX_POSITIONAL_THRESHOLD,
        )
        ?: PluginSwipeDefaults.POSITIONAL_THRESHOLD

private fun Float?.sanitizedSwipeVelocityThreshold(): Float =
    this?.takeIf { it.isFinite() }
        ?.coerceIn(0f, PluginSwipeDefaults.MAX_VELOCITY_THRESHOLD_DP)
        ?: PluginSwipeDefaults.VELOCITY_THRESHOLD_DP

/**
 * 释放后的统一回弹：未过阈值回原位，过阈值先触发动作再回原位。
 * 阈值可由插件按滑动动作自定义；未填写时使用宿主默认 60% 与 500dp/s。
 */
private class SwipeActionFlingBehavior(
    private val state: AnchoredDraggableState<SwipeAnchor>,
    private val thresholdsFor: (SwipeAnchor) -> SwipeThresholds,
    private val onAction: (SwipeAnchor) -> Unit,
) : TargetedFlingBehavior {

    // 无过冲的弹簧：避免回弹越过 0 时短暂亮起反方向动作色。
    private val settleSpec = spring<Float>(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMediumLow,
    )

    override suspend fun ScrollScope.performFling(
        initialVelocity: Float,
        onRemainingDistanceUpdated: (Float) -> Unit,
    ): Float {
        val offset = state.offset
        if (offset.isNaN()) return initialVelocity
        val startPosition = state.anchors.positionOf(SwipeAnchor.StartToEnd)
        val endPosition = state.anchors.positionOf(SwipeAnchor.EndToStart)
        val direction = when {
            offset == 0f -> SwipeAnchor.Settled
            !startPosition.isNaN() && offset * startPosition > 0f -> SwipeAnchor.StartToEnd
            !endPosition.isNaN() && offset * endPosition > 0f -> SwipeAnchor.EndToStart
            else -> SwipeAnchor.Settled
        }
        val targetDistance = when (direction) {
            SwipeAnchor.StartToEnd -> abs(startPosition)
            SwipeAnchor.EndToStart -> abs(endPosition)
            SwipeAnchor.Settled -> 0f
        }
        val thresholds = thresholdsFor(direction)
        val passedPosition = targetDistance > 0f &&
            abs(offset) >= targetDistance * thresholds.positional
        val velocityMatchesDirection = offset != 0f && initialVelocity * offset > 0f
        val passedVelocity = velocityMatchesDirection &&
            abs(initialVelocity) >= thresholds.velocityPx
        // 已越过位置阈值后又向反方向快速甩回时，应取消本次动作。
        val reversedVelocity = offset != 0f && initialVelocity * offset < 0f &&
            abs(initialVelocity) >= thresholds.velocityPx
        val target = if (!reversedVelocity &&
            direction != SwipeAnchor.Settled &&
            (passedPosition || passedVelocity)
        ) {
            direction
        } else {
            SwipeAnchor.Settled
        }
        if (target != SwipeAnchor.Settled) onAction(target)
        // 这里已经在 Modifier.anchoredDraggable 的 anchoredDrag 作用域内，
        // 不能再调用 state.animateTo（会嵌套等待同一个 MutatorMutex 而卡住），
        // 直接用当前 ScrollScope 做 spring 归位。
        animate(
            initialValue = offset,
            targetValue = 0f,
            animationSpec = settleSpec,
        ) { value, _ ->
            scrollBy(value - state.requireOffset())
        }
        onRemainingDistanceUpdated(0f)
        return 0f
    }
}

@Composable
private fun RecordRow(
    item: PluginDataItem,
    onTrigger: (PluginAction) -> Unit,
) {
    val swipeRight = item.swipeRightAction
    val swipeLeft = item.swipeLeftAction
    if (swipeRight == null && swipeLeft == null) {
        RecordRowContent(item = item, onTrigger = onTrigger)
        return
    }

    // 列表刷新后同一行可能换成另一条记录，动作必须跟随当前 item，避免误删已删除的记录。
    val currentSwipeRight by rememberUpdatedState(swipeRight)
    val currentSwipeLeft by rememberUpdatedState(swipeLeft)
    val currentOnTrigger by rememberUpdatedState(onTrigger)
    val density = LocalDensity.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    var rowWidthPx by remember { mutableIntStateOf(0) }
    val swipeState = remember { AnchoredDraggableState(SwipeAnchor.Settled) }
    val anchors = remember(rowWidthPx, isRtl, swipeRight != null, swipeLeft != null) {
        DraggableAnchors {
            val width = rowWidthPx.toFloat()
            SwipeAnchor.Settled at 0f
            if (swipeRight != null) {
                SwipeAnchor.StartToEnd at if (isRtl) -width else width
            }
            if (swipeLeft != null) {
                SwipeAnchor.EndToStart at if (isRtl) width else -width
            }
        }
    }
    LaunchedEffect(anchors, rowWidthPx) {
        if (rowWidthPx > 0) swipeState.updateAnchors(anchors)
    }
    val flingBehavior = remember(swipeState, density) {
        SwipeActionFlingBehavior(
            state = swipeState,
            thresholdsFor = { direction ->
                val action = when (direction) {
                    SwipeAnchor.StartToEnd -> currentSwipeRight
                    SwipeAnchor.EndToStart -> currentSwipeLeft
                    SwipeAnchor.Settled -> null
                }
                SwipeThresholds(
                    positional = action?.swipePositionalThreshold
                        .sanitizedSwipePositionalThreshold(),
                    velocityPx = with(density) {
                        action?.swipeVelocityThreshold
                            .sanitizedSwipeVelocityThreshold()
                            .dp
                            .toPx()
                    },
                )
            },
            onAction = { anchor ->
                val action = when (anchor) {
                    SwipeAnchor.StartToEnd -> currentSwipeRight
                    SwipeAnchor.EndToStart -> currentSwipeLeft
                    SwipeAnchor.Settled -> null
                }
                action?.let { currentOnTrigger(it.action) }
            },
        )
    }
    // 背景进度直接由位移计算。M3 的 progress 在 target 回到 Settled 时会返回 1，
    // 导致轻微滑动松手后在回位途中闪成最深颜色。
    val visual by remember(swipeState, rowWidthPx) {
        derivedStateOf {
            val offset = swipeState.offset.takeIf { !it.isNaN() } ?: 0f
            val startPosition = swipeState.anchors.positionOf(SwipeAnchor.StartToEnd)
            val endPosition = swipeState.anchors.positionOf(SwipeAnchor.EndToStart)
            val direction = when {
                offset == 0f -> SwipeAnchor.Settled
                !startPosition.isNaN() && offset * startPosition > 0f -> SwipeAnchor.StartToEnd
                !endPosition.isNaN() && offset * endPosition > 0f -> SwipeAnchor.EndToStart
                else -> SwipeAnchor.Settled
            }
            SwipeVisual(
                direction = direction,
                progress = if (rowWidthPx > 0) {
                    (abs(offset) / rowWidthPx).coerceIn(0f, 1f)
                } else {
                    0f
                },
            )
        }
    }
    // 滑动是纯手势，TalkBack 用户需要等价的自定义动作入口。
    val accessibilityActions = buildList {
        swipeRight?.let { action ->
            add(
                CustomAccessibilityAction(action.label) {
                    onTrigger(action.action)
                    true
                },
            )
        }
        swipeLeft?.let { action ->
            add(
                CustomAccessibilityAction(action.label) {
                    onTrigger(action.action)
                    true
                },
            )
        }
    }
    val swipeModifier = if (accessibilityActions.isEmpty()) {
        Modifier
    } else {
        Modifier.semantics { customActions = accessibilityActions }
    }
    val activeAction = when (visual.direction) {
        SwipeAnchor.StartToEnd -> swipeRight
        SwipeAnchor.EndToStart -> swipeLeft
        SwipeAnchor.Settled -> null
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .onSizeChanged { rowWidthPx = it.width }
            .then(swipeModifier)
            .anchoredDraggable(
                state = swipeState,
                orientation = Orientation.Horizontal,
                flingBehavior = flingBehavior,
            ),
    ) {
        if (activeAction != null) {
            val completing = visual.direction == SwipeAnchor.StartToEnd
            val easedProgress = FastOutSlowInEasing.transform(visual.progress)
            val containerBase = if (completing) {
                MaterialTheme.colorScheme.secondary
            } else {
                MaterialTheme.colorScheme.error
            }
            val contentBase = if (completing) {
                MaterialTheme.colorScheme.onSecondary
            } else {
                MaterialTheme.colorScheme.onError
            }
            val container = lerpColor(
                containerBase.copy(alpha = 0.55f),
                containerBase,
                easedProgress,
            )
            val tint = lerpColor(
                contentBase.copy(alpha = 0.55f),
                contentBase,
                easedProgress,
            )
            val iconScale = lerpFloat(0.8f, 1f, easedProgress)
            Row(
                modifier = Modifier
                    .matchParentSize()
                    .background(container)
                    .padding(horizontal = LifeHubSpacing.xl),
                horizontalArrangement = if (completing) {
                    Arrangement.Start
                } else {
                    Arrangement.End
                },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    painter = painterResource(
                        if (completing) R.drawable.ic_check else R.drawable.ic_trash,
                    ),
                    contentDescription = null,
                    modifier = Modifier
                        .size(22.dp)
                        .graphicsLayer {
                            scaleX = iconScale
                            scaleY = iconScale
                        },
                    tint = tint,
                )
                Spacer(Modifier.width(LifeHubSpacing.xs))
                Text(
                    text = activeAction.label,
                    color = tint,
                    fontWeight = FontWeight.SemiBold,
                    style = MaterialTheme.typography.titleSmall,
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .offset {
                    IntOffset(
                        (swipeState.offset.takeIf { !it.isNaN() } ?: 0f).roundToInt(),
                        0,
                    )
                }
                // 与 PluginCard 同色，滑动时只露出背景动作区，而不是整行被染色。
                .background(MaterialTheme.colorScheme.surfaceContainerLow),
        ) {
            RecordRowContent(item = item, onTrigger = onTrigger)
        }
    }
}

@Composable
private fun RoomyRecordList(
    items: List<PluginDataItem>,
    onTrigger: (PluginAction) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.md)) {
        var currentGroup = ""
        items.forEachIndexed { index, item ->
            if (item.groupTitle.isNotBlank() && item.groupTitle != currentGroup) {
                currentGroup = item.groupTitle
                Text(
                    text = item.groupTitle,
                    modifier = Modifier.padding(
                        start = LifeHubSpacing.xs,
                        top = if (index == 0) 0.dp else LifeHubSpacing.sm,
                    ),
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            key(item.id) {
                PluginCard {
                    RecordRow(item = item, onTrigger = onTrigger)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecordRowContent(
    item: PluginDataItem,
    onTrigger: (PluginAction) -> Unit,
) {
    val navigateAction = item.actions.firstOrNull { it.action is PluginAction.Navigate }
    val rowClickAction = item.clickAction ?: navigateAction?.action
    val extraActions = if (item.actionsInMenu) {
        emptyList()
    } else {
        item.actions.filter { it.action !== rowClickAction }
    }
    var menuExpanded by remember { mutableStateOf(false) }
    val leadingAction = item.leadingAction
    val dimmed = item.completed
    val titleColor = if (dimmed) {
        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    val subtitleColor = if (dimmed) {
        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    val semanticColors = LocalLifeHubSemanticColors.current
    val trailingColor = when {
        dimmed -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
        item.tone == PluginDataTone.POSITIVE -> semanticColors.positive
        item.tone == PluginDataTone.NEGATIVE -> semanticColors.negative
        else -> MaterialTheme.colorScheme.onSurface
    }
    val footerColor = when {
        dimmed -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
        item.tone == PluginDataTone.NEGATIVE -> semanticColors.negative
        item.tone == PluginDataTone.POSITIVE -> semanticColors.positive
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    val stackActionsBelow = extraActions.isNotEmpty() &&
        (!LocalPluginWideLayout.current || extraActions.size >= 2 || item.trailing.isNotBlank())

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (rowClickAction != null) {
                    Modifier.clickable { onTrigger(rowClickAction) }
                } else {
                    Modifier
                },
            )
            .padding(
                horizontal = LifeHubSpacing.lg,
                vertical = if (item.roomy) LifeHubSpacing.lg else LifeHubSpacing.md,
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(
                    min = if (item.roomy) {
                        LifeHubSizes.listRowTriple
                    } else {
                        LifeHubSizes.listRowDouble
                    },
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
        val leadingArt = rememberPluginAssetBitmap(item.leadingArtAsset, isBoard = false)
        if (leadingArt != null) {
            Box(
                modifier = Modifier
                    .size(if (item.roomy) 54.dp else 44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .then(
                        if (leadingAction != null) {
                            Modifier.clickable(onClickLabel = leadingAction.label) {
                                onTrigger(leadingAction.action)
                            }
                        } else {
                            Modifier
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    bitmap = leadingArt,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Spacer(Modifier.width(LifeHubSpacing.md))
        } else if (item.leadingText.isNotBlank()) {
            // 分类色块跟着金额语义走：支出偏红、收入偏绿，一眼能分出收支方向。
            val badgeContainer = when {
                dimmed -> MaterialTheme.colorScheme.surfaceVariant
                item.tone == PluginDataTone.NEGATIVE -> MaterialTheme.colorScheme.errorContainer
                item.tone == PluginDataTone.POSITIVE ->
                    MaterialTheme.colorScheme.tertiaryContainer

                else -> MaterialTheme.colorScheme.primaryContainer
            }
            val badgeContent = when {
                dimmed -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                item.tone == PluginDataTone.NEGATIVE -> MaterialTheme.colorScheme.onErrorContainer
                item.tone == PluginDataTone.POSITIVE ->
                    MaterialTheme.colorScheme.onTertiaryContainer

                else -> MaterialTheme.colorScheme.onPrimaryContainer
            }
            Surface(
                shape = LifeHubExpressiveShapes.badge,
                color = badgeContainer,
                contentColor = badgeContent,
                modifier = Modifier
                    .size(if (item.roomy) 52.dp else LifeHubSizes.rowLeading)
                    .clip(LifeHubExpressiveShapes.badge)
                    .then(
                        if (leadingAction != null) {
                            Modifier.clickable(onClickLabel = leadingAction.label) {
                                onTrigger(leadingAction.action)
                            }
                        } else {
                            Modifier
                        },
                    ),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = item.leadingText,
                        style = if (item.roomy) {
                            MaterialTheme.typography.titleLarge
                        } else {
                            MaterialTheme.typography.titleMedium
                        },
                        color = badgeContent,
                    )
                }
            }
            Spacer(modifier = Modifier.width(LifeHubSpacing.md))
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.xxs),
        ) {
            Text(
                text = item.title,
                style = if (item.roomy) {
                    MaterialTheme.typography.titleMedium
                } else {
                    MaterialTheme.typography.titleSmall
                },
                color = titleColor,
                maxLines = item.titleMaxLines.coerceAtLeast(1),
                overflow = TextOverflow.Ellipsis,
            )
            if (item.subtitle.isNotBlank()) {
                Text(
                    text = item.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = subtitleColor,
                    maxLines = item.subtitleMaxLines.coerceAtLeast(1),
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (item.footer.isNotBlank()) {
                Text(
                    text = item.footer,
                    style = MaterialTheme.typography.labelSmall,
                    color = footerColor,
                )
            }
        }
        if (item.trailing.isNotBlank()) {
            Spacer(modifier = Modifier.width(LifeHubSpacing.sm))
            Text(
                text = item.trailing,
                style = MaterialTheme.typography.titleMedium.merge(LifeHubType.amount),
                fontWeight = FontWeight.SemiBold,
                color = trailingColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (!stackActionsBelow) {
            extraActions.forEach { itemAction ->
                TextButton(
                    onClick = { onTrigger(itemAction.action) },
                    contentPadding = PaddingValues(horizontal = LifeHubSpacing.sm),
                ) {
                    Text(
                        text = itemAction.label,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
        if (item.actionsInMenu && item.actions.isNotEmpty()) {
            Box {
                IconButton(onClick = { menuExpanded = true }) {
                    Icon(
                        painter = painterResource(R.drawable.ic_more_vert),
                        contentDescription = "更多操作",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                ) {
                    item.actions.forEach { itemAction ->
                        DropdownMenuItem(
                            text = { Text(itemAction.label) },
                            onClick = {
                                menuExpanded = false
                                onTrigger(itemAction.action)
                            },
                        )
                    }
                }
            }
        }
        }
        if (stackActionsBelow) {
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = LifeHubSpacing.xs),
                horizontalArrangement = Arrangement.spacedBy(LifeHubSpacing.xs, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.xxs),
            ) {
                extraActions.forEach { itemAction ->
                    TextButton(
                        onClick = { onTrigger(itemAction.action) },
                        contentPadding = PaddingValues(horizontal = LifeHubSpacing.sm, vertical = 2.dp),
                    ) {
                        Text(
                            text = itemAction.label,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PluginListView(items: List<PluginListItem>) {
    PluginCard {
        if (items.isEmpty()) {
            Text(
                text = stringResource(R.string.renderer_list_empty),
                modifier = Modifier.padding(LifeHubSpacing.lg),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Column {
                items.forEachIndexed { index, item ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = LifeHubSizes.listRowSingle)
                            .padding(horizontal = LifeHubSpacing.lg),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.xxs),
                        ) {
                            Text(
                                text = item.title,
                                style = MaterialTheme.typography.titleSmall,
                            )
                            if (item.subtitle.isNotBlank()) {
                                Text(
                                    text = item.subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        if (item.trailing.isNotBlank()) {
                            Text(
                                text = item.trailing,
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                    }
                    if (index != items.lastIndex) {
                        HorizontalDivider(
                            modifier = Modifier.padding(start = LifeHubSpacing.lg),
                            color = MaterialTheme.colorScheme.outlineVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PluginEmptyState(node: PluginNode.Empty) {
    PluginCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(LifeHubSpacing.xxl),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.sm),
        ) {
            EmptyStateIllustration()
            Text(
                text = node.title,
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
            )
            if (node.message.isNotBlank()) {
                Text(
                    text = node.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/**
 * v2 声明式分栏：宽屏左右两栏，窄屏按主栏、副栏顺序堆叠。
 */
@Composable
private fun PluginPane(
    node: PluginNode.Pane,
    wideLayout: Boolean,
    content: @Composable (List<PluginNode>) -> Unit,
) {
    if (wideLayout) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(LifeHubSpacing.xl),
            verticalAlignment = Alignment.Top,
        ) {
            Column(
                modifier = Modifier.weight(node.primaryWeight),
                verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.md),
            ) {
                content(node.primary)
            }
            Column(
                modifier = Modifier.weight(1f - node.primaryWeight),
                verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.lg),
            ) {
                content(node.secondary)
            }
        }
    } else {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.lg),
        ) {
            content(node.primary)
            content(node.secondary)
        }
    }
}

/** v2 数据源驱动的卡片网格。 */
@Composable
private fun PluginCardListView(
    node: PluginNode.CardList,
    data: PluginDataResult?,
    onTrigger: (PluginAction) -> Unit,
    onLoadMore: ((Int) -> Unit)? = null,
) {
    if (data == null) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = LifeHubSpacing.sm),
            horizontalArrangement = Arrangement.spacedBy(LifeHubSpacing.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            Text(
                text = stringResource(R.string.renderer_loading),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }

    if (data.items.isEmpty()) {
        val onRetry = LocalPluginRefresh.current
        PluginCard {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(LifeHubSpacing.xxl),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.sm),
            ) {
                if (data.isError) {
                    ErrorStateBadge(size = 96.dp)
                } else {
                    EmptyStateIllustration(size = 96.dp)
                }
                Text(
                    text = data.emptyTitle.ifBlank { node.emptyTitle },
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                )
                val message = data.emptyMessage.ifBlank { node.emptyMessage }
                if (message.isNotBlank()) {
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
                if (data.isError) {
                    FilledTonalButton(onClick = { onRetry(PluginRefreshRequest.ALL) }) {
                        Text(stringResource(R.string.renderer_retry))
                    }
                } else {
                    node.emptyActionLabel?.takeIf { it.isNotBlank() }?.let { label ->
                        node.emptyAction?.let { action ->
                            LifeHubPrimaryButton(onClick = { onTrigger(action) }) { Text(label) }
                        }
                    }
                }
            }
        }
        return
    }

    val collapsible = node.collapsedCount > 0 && data.items.size > node.collapsedCount
    var expanded by remember(node.sourceId, node.collapsedCount) {
        mutableStateOf(false)
    }
    val visibleItems = if (collapsible && !expanded) {
        data.items.take(node.collapsedCount)
    } else {
        data.items
    }
    val desiredColumns = if (LocalPluginWideLayout.current) {
        (node.columns + 1).coerceAtMost(PluginCardColumnsMax)
    } else {
        node.columns
    }
    // 列数不超过实际条目数：只有一张卡片时占满整行，避免被补位挤成半宽而放不下徽标与进度。
    val columns = minOf(desiredColumns, visibleItems.size).coerceAtLeast(1)

    Column(verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.md)) {
        visibleItems.chunked(columns).forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(LifeHubSpacing.md),
                verticalAlignment = Alignment.Top,
            ) {
                rowItems.forEach { item ->
                    Box(modifier = Modifier.weight(1f)) {
                        PluginCardItem(item = item, onTrigger = onTrigger)
                    }
                }
                // 末行不足时补空位，保证卡片等宽。
                repeat(columns - rowItems.size) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
        if (collapsible) {
            FilledTonalButton(
                onClick = { expanded = !expanded },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    if (expanded) {
                        stringResource(R.string.renderer_collapse)
                    } else {
                        stringResource(
                            R.string.renderer_expand_rest,
                            data.items.size - node.collapsedCount,
                        )
                    },
                )
            }
        }
        onLoadMore?.let { loadMore ->
            FilledTonalButton(
                onClick = { loadMore(data.items.size) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(node.loadMoreLabel)
            }
        }
    }
}

private const val PluginCardColumnsMax = 4

/** 卡片宽度低于该值时按窄卡片排布：徽标独占一行，标题与副标题放宽到至少两行。 */
private val PluginCardCompactWidth = 240.dp

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun PluginCardItem(
    item: PluginDataItem,
    onTrigger: (PluginAction) -> Unit,
) {
    val clickAction = item.clickAction ?: item.actions.firstOrNull { it.action is PluginAction.Navigate }?.action
    val interactionSource = remember { MutableInteractionSource() }
    val coverBitmap = rememberPluginAssetBitmap(item.coverAsset, isBoard = true)
    val leadingBitmap = rememberPluginAssetBitmap(item.leadingArtAsset, isBoard = false)
    PluginCard(
        modifier = if (clickAction != null) {
            Modifier
                .pressScale(interactionSource)
                .clickable(
                    interactionSource = interactionSource,
                    indication = LocalIndication.current,
                    onClick = { onTrigger(clickAction) },
                )
        } else {
            Modifier
        },
    ) {
        BoxWithConstraints {
            // 多列网格里的窄卡片放不下「图标 + 标题 + 徽标」，徽标改独占一行，并放宽标题与副标题行数。
            val compact = maxWidth < PluginCardCompactWidth
            Column {
                if (coverBitmap != null) {
                    // 立体封面展示（带书脊压痕阴影与右侧微弱纸页厚度边，适合书架精装本与视觉画册）
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(1.18f)
                            .background(Color(0xFFEDE4D4)),
                    ) {
                        // 右侧纸页厚度边
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .fillMaxHeight()
                                .width(6.dp)
                                .background(
                                    Brush.horizontalGradient(
                                        colors = listOf(Color(0xFFE7DAC6), Color(0xFFF9F4EA), Color(0xFFD5C4AC)),
                                    ),
                                ),
                        )
                        Image(
                            bitmap = coverBitmap,
                            contentDescription = item.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(end = 5.dp),
                        )
                        // 左侧书脊装订压痕阴影
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .width(18.dp)
                                .background(
                                    Brush.horizontalGradient(
                                        colorStops = arrayOf(
                                            0f to Color(0x552B1B12),
                                            0.45f to Color(0x18FFFFFF),
                                            0.7f to Color(0x362B1B12),
                                            1f to Color.Transparent,
                                        ),
                                    ),
                                ),
                        )
                    }
                }
                Column(
                    modifier = Modifier.padding(LifeHubSpacing.lg),
                    verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.sm),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (leadingBitmap != null) {
                            Image(
                                bitmap = leadingBitmap,
                                contentDescription = null,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(RoundedCornerShape(8.dp)),
                            )
                            Spacer(Modifier.width(LifeHubSpacing.sm))
                        } else if (item.leadingText.isNotBlank()) {
                            Text(
                                text = item.leadingText,
                                style = MaterialTheme.typography.titleLarge,
                            )
                            Spacer(Modifier.width(LifeHubSpacing.sm))
                        }
                        Text(
                            text = item.title,
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = if (compact) {
                                item.titleMaxLines.coerceAtLeast(2)
                            } else {
                                item.titleMaxLines
                            },
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (!compact && item.badge.isNotBlank()) {
                            PluginCardBadge(item.badge)
                        }
                    }
                    if (compact && item.badge.isNotBlank()) {
                        PluginCardBadge(item.badge)
                    }
                    if (item.subtitle.isNotBlank()) {
                        Text(
                            text = item.subtitle,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = if (compact) {
                                item.subtitleMaxLines.coerceAtLeast(2)
                            } else {
                                item.subtitleMaxLines
                            },
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (item.footer.isNotBlank()) {
                        Text(
                            text = item.footer,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    item.progress?.let { progress ->
                        val progressText = item.progressLabel.ifBlank {
                            "已用 ${(progress * 100).roundToInt()}%"
                        }
                        LifeHubProgressBar(
                            progress = { progress.coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .semantics {
                                    contentDescription = "${item.title} $progressText"
                                },
                            height = 6.dp,
                        )
                        if (item.progressLabel.isNotBlank()) {
                            Text(
                                text = item.progressLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (item.trailing.isNotBlank()) {
                        Text(
                            text = item.trailing,
                            style = MaterialTheme.typography.titleSmall,
                            color = item.tone.metricColor(),
                        )
                    }
                    if (item.actions.isNotEmpty()) {
                        // 窄卡片里按钮换行排布，避免标签被挤成一字一行的竖排文字。
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(LifeHubSpacing.sm),
                            verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.xs),
                        ) {
                            item.actions.take(PluginDataLimits.MAX_ACTIONS_PER_ITEM).forEach { action ->
                                TextButton(onClick = { onTrigger(action.action) }) {
                                    Text(
                                        text = action.label,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 通用插件美术图加载助手：按用途选择 ICON/BOARD 解码上限，缺失或非法时静默返回 null。 */
@Composable
internal fun rememberPluginAssetBitmap(
    assetPath: String?,
    isBoard: Boolean,
): ImageBitmap? {
    val artRepository = LocalPluginArtRepository.current
    val identity = LocalPluginRenderIdentity.current
    val pluginId = identity?.pluginId.orEmpty()
    val pluginVersion = identity?.pluginVersion.orEmpty()
    val bitmap by produceState<ImageBitmap?>(
        initialValue = null,
        pluginId,
        pluginVersion,
        assetPath,
        isBoard,
    ) {
        value = if (artRepository != null && pluginId.isNotBlank() && !assetPath.isNullOrBlank()) {
            if (isBoard) {
                artRepository.loadMotionBackground(pluginId, pluginVersion, assetPath)
            } else {
                artRepository.loadMotionAsset(pluginId, pluginVersion, assetPath)
            }
        } else {
            null
        }
    }
    return bitmap
}

/** 卡片状态徽标：宽卡片贴在标题右侧，窄卡片独占一行。 */
@Composable
private fun PluginCardBadge(badge: String) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Text(
            text = badge,
            modifier = Modifier
                .padding(
                    horizontal = LifeHubSpacing.sm,
                    vertical = 2.dp,
                )
                .clearAndSetSemantics {
                    contentDescription = "状态：$badge"
                },
            style = MaterialTheme.typography.labelSmall,
        )
    }
}

@Composable
private fun PluginSwitchField(
    node: PluginNode.Switch,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = LifeHubSpacing.xs),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LifeHubSpacing.xs),
        ) {
            Text(
                text = node.label,
                modifier = Modifier.weight(1f, fill = false),
                style = MaterialTheme.typography.bodyLarge,
            )
            HelpBadge(help = node.help)
        }
        LifeHubSwitch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

/**
 * 标签旁的轻量说明入口：浅色小问号，点击弹出浮层说明。
 * 问号靠左对齐，保证与标签的视觉间距始终为统一的 4dp（[LifeHubSpacing.xs]）；
 * 触控区域保持 24×36dp，不因扩大热区而撑开文字间距；无说明文案时不渲染。
 */
@Composable
private fun HelpBadge(help: String) {
    if (help.isBlank()) return
    var expanded by remember { mutableStateOf(false) }
    val actionLabel = stringResource(R.string.renderer_help_action)
    Box {
        Box(
            modifier = Modifier
                .size(width = LifeHubSizes.icon, height = 36.dp)
                .clip(CircleShape)
                .clickable(role = Role.Button) { expanded = true }
                .semantics { contentDescription = actionLabel },
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(
                text = "?",
                style = MaterialTheme.typography.labelSmall.merge(
                    androidx.compose.ui.text.TextStyle(
                        fontSize = 11.sp,
                        lineHeight = 11.sp,
                    ),
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.62f),
                fontWeight = FontWeight.Medium,
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.widthIn(max = 280.dp),
        ) {
            Text(
                text = help,
                modifier = Modifier.padding(horizontal = LifeHubSpacing.lg, vertical = LifeHubSpacing.md),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun PluginSliderField(
    node: PluginNode.Slider,
    value: Float,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.xs)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text = node.label, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = formatSliderValue(value, node.step) + node.unit,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Slider(
            value = value.coerceIn(node.min, node.max),
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished,
            valueRange = node.min..node.max,
            steps = sliderSteps(node.min, node.max, node.step),
        )
    }
}

private fun sliderSteps(min: Float, max: Float, step: Float): Int {
    if (step <= 0f || max <= min) return 0
    val count = ((max - min) / step).toInt() - 1
    return count.coerceIn(0, 100)
}

private fun formatSliderValue(value: Float, step: Float): String =
    if (step >= 1f) value.roundToInt().toString() else String.format(Locale.US, "%.2f", value)

@Composable
private fun PluginBannerView(
    node: PluginNode.Banner,
    onTrigger: (PluginAction) -> Unit,
) {
    val semantic = LocalLifeHubSemanticColors.current
    val accent = when (node.tone) {
        PluginBannerTone.INFO -> semantic.info
        PluginBannerTone.SUCCESS -> semantic.positive
        PluginBannerTone.WARNING -> semantic.warning
        PluginBannerTone.DANGER -> semantic.negative
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.4f)),
    ) {
        Column(
            modifier = Modifier.padding(LifeHubSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.xs),
        ) {
            Text(
                text = node.title,
                style = MaterialTheme.typography.titleSmall,
                color = accent,
            )
            if (node.message.isNotBlank()) {
                Text(
                    text = node.message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            node.actionLabel?.takeIf { it.isNotBlank() }?.let { label ->
                node.action?.let { action ->
                    TextButton(onClick = { onTrigger(action) }) { Text(label) }
                }
            }
        }
    }
}

@Composable
private fun PluginKeyValueView(items: List<PluginKeyValueItem>) {
    PluginCard {
        Column(modifier = Modifier.padding(LifeHubSpacing.lg)) {
            items.forEachIndexed { index, item ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = LifeHubSpacing.sm),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = item.label,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = item.value,
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.End,
                    )
                }
                if (index != items.lastIndex) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        }
    }
}

@Composable
private fun PluginProgressView(node: PluginNode.Progress) {
    Column(verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.xs)) {
        if (node.label.isNotBlank() || node.valueLabel.isNotBlank()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(text = node.label, style = MaterialTheme.typography.bodyMedium)
                Text(
                    text = node.valueLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = node.tone.metricColor(),
                )
            }
        }
        LifeHubProgressBar(
            progress = { node.value.coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth(),
            color = node.tone.metricColor(),
            height = 8.dp,
        )
    }
}

@Composable
private fun PluginTabsField(
    node: PluginNode.Tabs,
    selected: String,
    onSelect: (String) -> Unit,
) {
    val current = selected.ifBlank { node.defaultValue ?: node.options.firstOrNull()?.value.orEmpty() }
    val equalWidth = node.options.size <= 4
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.88f),
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
        ),
    ) {
        val rowModifier = if (equalWidth) {
            Modifier
                .fillMaxWidth()
                .padding(4.dp)
                .selectableGroup()
        } else {
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(4.dp)
                .selectableGroup()
        }
        Row(
            modifier = rowModifier,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            node.options.forEach { option ->
                val isSelected = option.value == current
                val itemModifier = if (equalWidth) {
                    Modifier.weight(1f)
                } else {
                    Modifier
                }
                Surface(
                    modifier = itemModifier
                        .clip(RoundedCornerShape(12.dp))
                        .selectable(
                            selected = isSelected,
                            role = Role.Tab,
                            onClick = { onSelect(option.value) },
                        ),
                    shape = RoundedCornerShape(12.dp),
                    color = if (isSelected) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        Color.Transparent
                    },
                    contentColor = if (isSelected) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    shadowElevation = if (isSelected) 1.dp else 0.dp,
                ) {
                    Box(
                        modifier = Modifier
                            .heightIn(min = 40.dp)
                            .padding(horizontal = LifeHubSpacing.md, vertical = LifeHubSpacing.sm),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = option.label,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/** 校验失败时返回内联错误文案；通过时返回 null。 */
private fun PluginInputValidation.failureMessage(value: String): String? {
    if (value.isBlank()) return null
    val number = value.toDoubleOrNull()
    min?.let { minValue ->
        if (number == null || number < minValue) {
            return message.ifBlank { "不能小于 $minValue" }
        }
    }
    max?.let { maxValue ->
        if (number == null || number > maxValue) {
            return message.ifBlank { "不能大于 $maxValue" }
        }
    }
    minLength?.let { if (value.length < it) return message.ifBlank { "至少需要 $it 个字符" } }
    maxLength?.let { if (value.length > it) return message.ifBlank { "最多 $it 个字符" } }
    pattern?.let { regex ->
        if (PluginPatternSafety.rejectionReason(regex) != null) {
            return message.ifBlank { "校验规则不安全，请联系插件作者" }
        }
        val matched = PluginPatternSafety.matches(regex, value)
        if (matched == null) {
            return message.ifBlank { "校验超时，请简化输入后重试" }
        }
        if (!matched) {
            return message.ifBlank { "格式不正确" }
        }
    }
    return null
}

internal fun PluginPageDocument.collectChipOptions(): Map<String, Set<String>> = buildMap {
    fun visit(nodes: List<PluginNode>) {
        nodes.forEach { node ->
            when (node) {
                is PluginNode.Chips -> put(node.id, node.options.map { it.value }.toSet())
                is PluginNode.Segmented -> put(node.id, node.options.map { it.value }.toSet())
                is PluginNode.Selector -> put(node.id, node.options.map { it.value }.toSet())
                is PluginNode.Tabs -> put(node.id, node.options.map { it.value }.toSet())
                is PluginNode.Rating -> put(
                    node.id,
                    (0..node.max).map { it.toString() }.toSet(),
                )
                is PluginNode.Section -> visit(node.children)
                is PluginNode.Row -> visit(node.children)
                is PluginNode.When -> visit(node.children)
                is PluginNode.Pane -> {
                    visit(node.primary)
                    visit(node.secondary)
                }

                else -> Unit
            }
        }
    }
    visit(nodes)
}

private fun PluginPageDocument.defaultFieldValues(): Map<String, String> = buildMap {
    fun visit(nodes: List<PluginNode>) {
        nodes.forEach { node ->
            when (node) {
                is PluginNode.Chips -> node.defaultValue?.let { put(node.id, it) }
                is PluginNode.Segmented -> node.defaultValue?.let { put(node.id, it) }
                is PluginNode.DatePicker -> if (node.defaultToday) {
                    put(node.id, LocalDate.now().toString())
                }
                is PluginNode.TimePicker -> node.defaultValue.takeIf { it.isNotBlank() }
                    ?.let { put(node.id, it) }
                is PluginNode.Selector -> node.defaultValue?.let { put(node.id, it) }
                is PluginNode.Tabs -> (node.defaultValue ?: node.options.firstOrNull()?.value)
                    ?.let { put(node.id, it) }
                is PluginNode.Rating -> node.defaultValue?.let { put(node.id, it) }
                is PluginNode.EmojiPicker -> node.defaultValue?.let { put(node.id, it) }
                is PluginNode.Switch -> put(node.id, node.defaultValue.toString())
                is PluginNode.Slider -> put(
                    node.id,
                    formatSliderValue(node.defaultValue ?: node.min, node.step),
                )
                is PluginNode.DateStrip -> if (node.defaultToday) {
                    put(node.id, LocalDate.now().toString())
                }
                is PluginNode.PeriodNav -> put(node.anchorId, LocalDate.now().toString())
                is PluginNode.Section -> visit(node.children)
                is PluginNode.Row -> visit(node.children)
                is PluginNode.When -> visit(node.children)
                is PluginNode.Pane -> {
                    visit(node.primary)
                    visit(node.secondary)
                }

                else -> Unit
            }
        }
    }
    visit(nodes)
}

/**
 * 数据源回填的合并规则：返回本次可以写入的输入值。
 *
 * 只写页面已声明、导航参数未给出、用户尚未改动且选项合法的输入；错误态数据源不参与回填。
 * 同页多个数据源给出同一个 id 时，按加载顺序以最后一份为准。
 */
internal fun mergeFieldValues(
    results: Collection<PluginDataResult>,
    declaredFieldIds: Set<String>,
    initialParams: Map<String, String>,
    initialValues: Map<String, String>,
    currentValues: Map<String, String>,
    chipOptions: Map<String, Set<String>>,
): Map<String, String> {
    val merged = mutableMapOf<String, String>()
    for (result in results) {
        if (result.isError) continue
        for ((id, value) in result.fieldValues) {
            if (id !in declaredFieldIds || id in initialParams) continue
            // 用户改过的输入保持原样；未改动时当前值应与页面初值一致。
            if (currentValues[id] != initialValues[id]) continue
            val allowed = chipOptions[id]
            if (allowed != null && value !in allowed) continue
            merged[id] = value
        }
    }
    return merged
}

private data class PendingAction(
    val action: PluginAction,
    val params: Map<String, String>,
    val confirm: PluginConfirmDialog,
)

private fun PluginAction.withParams(extra: Map<String, String>): PluginAction = when (this) {
    is PluginAction.Host -> copy(params = params + extra)
    is PluginAction.Navigate -> copy(params = params + extra)
}

private val previewDocument = PluginPageDocument(
    schemaVersion = 1,
    pageId = "home",
    title = "示例首页",
    nodes = listOf(
        PluginNode.Title("Hello Plugin", 1),
        PluginNode.Text("声明式页面预览，所有内容都由宿主组件渲染。"),
        PluginNode.Section(
            title = "输入",
            children = listOf(
                PluginNode.Input("name", "你的名字", "请输入"),
                PluginNode.Input("amount", "金额", "0.00", PluginInputKind.MONEY),
                PluginNode.Input("date", "日期", "YYYY-MM-DD", PluginInputKind.DATE),
            ),
        ),
        PluginNode.Button("打个招呼", PluginAction.Host("com.lifehub.plugin.hello.greet")),
        PluginNode.ListBlock(listOf(PluginListItem("列表项", "说明", "v1"))),
        PluginNode.Empty("空态示例", "暂无数据"),
        PluginNode.Loading("加载中"),
    ),
)

@Preview(showBackground = true, heightDp = 1_200)
@Composable
private fun PluginPageRendererPreview() {
    LifeHubTheme {
        Surface {
            Column(
                modifier = Modifier
                    .padding(LifeHubSpacing.xl)
                    .verticalScroll(rememberScrollState()),
            ) {
                PluginPageRenderer(
                    pluginId = "com.lifehub.plugin.hello",
                    document = previewDocument,
                    initialParams = mapOf("name" to "预览用户"),
                    onAction = { PluginActionResult.Success },
                    onNavigate = { _, _ -> },
                    onShowMessage = { _, _, _ -> },
                )
            }
        }
    }
}

@Preview(showBackground = true, heightDp = 1_200)
@Composable
private fun PluginPageRendererDarkPreview() {
    LifeHubTheme(darkTheme = true) {
        Surface {
            Column(
                modifier = Modifier
                    .padding(LifeHubSpacing.xl)
                    .verticalScroll(rememberScrollState()),
            ) {
                PluginPageRenderer(
                    pluginId = "com.lifehub.plugin.hello",
                    document = previewDocument,
                    initialParams = emptyMap(),
                    onAction = { PluginActionResult.Success },
                    onNavigate = { _, _ -> },
                    onShowMessage = { _, _, _ -> },
                )
            }
        }
    }
}
