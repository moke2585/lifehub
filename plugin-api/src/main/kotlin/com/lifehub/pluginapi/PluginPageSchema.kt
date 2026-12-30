package com.lifehub.pluginapi

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * 页面 schema 文档（v1/v2 共用节点模型的超集）。
 *
 * 节点使用 `type` 作为多态判别字段；未知节点类型由解析器降级为占位节点。
 */
@Serializable
data class PluginPageDocument(
    val schemaVersion: Int,
    val pageId: String,
    val title: String,
    val nodes: List<PluginNode> = emptyList(),
    /** 顶栏右侧的图标动作，最多 5 个（其中 icon=add 渲染为右下角浮动按钮），按声明顺序排列。 */
    val topBarActions: List<PluginTopBarAction> = emptyList(),
    /** 可选：相对插件资产根目录的页面背景底纹 PNG/WebP 路径（如木质桌面、信纸纹理）。 */
    val backgroundAsset: String? = null,
    /** 可选（schema v2）：为 true 时宿主自动隐藏顶栏与导航侧边栏，以全屏零白边模式渲染并仅在右上角保留暗色毛玻璃返回胶囊。 */
    val immersive: Boolean = false,
)

@Serializable
data class PluginTopBarAction(
    val icon: String,
    val contentDescription: String,
    val action: PluginAction,
)

object PluginTopBarIcons {
    const val ADD = "add"
    const val TRASH = "trash"
    const val CHART = "chart"
    const val NOTES = "notes"
    const val SEARCH = "search"
    const val LOANS = "loans"
    const val SAVINGS = "savings"
    const val SETTINGS = "settings"

    val ALL: Set<String> = setOf(ADD, TRASH, CHART, NOTES, SEARCH, LOANS, SAVINGS, SETTINGS)
}

object PluginSelectorIcons {
    const val FILTER = "filter"
    const val SORT = "sort"

    val ALL: Set<String> = setOf(FILTER, SORT)
}

@Serializable
sealed class PluginNode {

    @Serializable
    @SerialName("title")
    data class Title(
        val text: String,
        val level: Int = 1,
        /** 可选的功能说明：在标题旁显示浅色小问号，点击展开浮层说明。 */
        val help: String = "",
    ) : PluginNode()

    @Serializable
    @SerialName("text")
    data class Text(
        val text: String,
    ) : PluginNode()

    @Serializable
    @SerialName("button")
    data class Button(
        val label: String,
        val action: PluginAction,
        val emphasis: PluginButtonEmphasis = PluginButtonEmphasis.PRIMARY,
        val enabled: Boolean = true,
    ) : PluginNode()

    @Serializable
    @SerialName("section")
    data class Section(
        val title: String? = null,
        val children: List<PluginNode> = emptyList(),
        /** 可选的功能说明：在标题旁显示一个浅色小问号，点击后以浮层展示，不占用页面正文。 */
        val help: String = "",
        /** 可选：相对插件资产根目录的分区材质底纹 PNG/WebP 路径（如手账纸面纹理）。 */
        val backgroundAsset: String? = null,
    ) : PluginNode()

    @Serializable
    @SerialName("list")
    data class ListBlock(
        val items: List<PluginListItem> = emptyList(),
    ) : PluginNode()

    /** 由宿主数据源动态填充的记录列表。 */
    @Serializable
    @SerialName("recordList")
    data class RecordList(
        val sourceId: String,
        val emptyTitle: String = "暂无记录",
        val emptyMessage: String = "",
        /** 空态主按钮文案；与 emptyAction 同时提供时显示。 */
        val emptyActionLabel: String? = null,
        val emptyAction: PluginAction? = null,
        /** 为 true 时行动作会合并当前页面已填写的输入值，适合在编辑页点选分类等场景。 */
        val carryInputs: Boolean = false,
        /** 大于 0 时默认只展示前 N 条，其余通过“展开”查看。 */
        val collapsedCount: Int = 0,
        /** v2：列表末尾的“加载更多”动作；宿主触发时附带 offset 参数。 */
        val loadMoreAction: PluginAction? = null,
        /** v2：“加载更多”按钮文案。 */
        val loadMoreLabel: String = "加载更多",
    ) : PluginNode()

    /** 由宿主数据源提供的指标卡；sourceId 与 recordList 可共用同一数据源。 */
    @Serializable
    @SerialName("metrics")
    data class Metrics(
        val sourceId: String,
    ) : PluginNode()

    /** 横向滑动的日期选择条，选中的值写入同名输入并触发可选 action。 */
    @Serializable
    @SerialName("dateStrip")
    data class DateStrip(
        val id: String,
        val days: Int = 14,
        val label: String = "日期",
        val action: PluginAction? = null,
        val defaultToday: Boolean = false,
    ) : PluginNode()

    /** 年/月/日滚轮日期选择；选中值以 ISO 日期写入同名输入，空值表示未设置。 */
    @Serializable
    @SerialName("dateWheel")
    data class DateWheel(
        val id: String,
        val label: String = "截止日期",
        val allowEmpty: Boolean = true,
        val emptyLabel: String = "未设置",
        /** 可选的功能说明：在标签旁显示浅色小问号，点击展开浮层说明。 */
        val help: String = "",
    ) : PluginNode()

    /** Emoji 图标选择；选中值写入同名输入。 */
    @Serializable
    @SerialName("emojiPicker")
    data class EmojiPicker(
        val id: String,
        val label: String = "图标",
        val options: List<String> = emptyList(),
        val defaultValue: String? = null,
        /** 大于 0 时默认只展示前 N 个图标，其余通过“展开”查看。 */
        val collapsedCount: Int = 0,
    ) : PluginNode()

    /** 横向快捷选择，例如收支方向或分类。 */
    @Serializable
    @SerialName("chips")
    data class Chips(
        val id: String,
        val label: String,
        val options: List<PluginChipOption>,
        val defaultValue: String? = null,
        val action: PluginAction? = null,
        /** 可选的功能说明：在标签旁显示浅色小问号，点击展开浮层说明。 */
        val help: String = "",
    ) : PluginNode()

    /** 单行分段选择，使用 M3 SegmentedButton，适合 2–4 个互斥选项。 */
    @Serializable
    @SerialName("segmented")
    data class Segmented(
        val id: String,
        val options: List<PluginChipOption>,
        val defaultValue: String? = null,
        val action: PluginAction? = null,
    ) : PluginNode()

    /** 日期入口，点击打开 M3 日历选择器；选中值以 ISO 日期写入 id。 */
    @Serializable
    @SerialName("datePicker")
    data class DatePicker(
        val id: String,
        val placeholder: String = "选择日期",
        val defaultToday: Boolean = true,
    ) : PluginNode()

    /** Material 3 表盘时间选择；选中值以 `HH:mm` 写入 id，可选触发动作。 */
    @Serializable
    @SerialName("timePicker")
    data class TimePicker(
        val id: String,
        val label: String = "时间",
        /** 默认值，格式 `HH:mm`；为空时由宿主取当前时间。 */
        val defaultValue: String = "",
        val action: PluginAction? = null,
        /** 可选的功能说明：在标签旁显示浅色小问号，点击展开浮层说明。 */
        val help: String = "",
    ) : PluginNode()

    /**
     * 数据源驱动的图标网格，适合分类选择。
     *
     * 点击单元格会把分类名称写入 selectedInputId、图标写入 iconInputId，
     * 选中态由 selectedInputId 的当前值决定。
     */
    @Serializable
    @SerialName("iconGrid")
    data class IconGrid(
        val sourceId: String,
        val columns: Int = 5,
        val selectedInputId: String = "category",
        val iconInputId: String = "categoryEmoji",
        /** 大于 0 时只展示前 N 项，其余通过管理入口查看。 */
        val maxItems: Int = 0,
        /** 大于 0 且超过该行数时折叠，并提供下三角展开；0 表示不折叠。 */
        val collapsedRows: Int = 3,
        val manageLabel: String = "管理",
        val manageAction: PluginAction? = null,
        val emptyTitle: String = "暂无分类",
        val emptyMessage: String = "",
    ) : PluginNode()

    /** 图标 + 下拉菜单的紧凑选择器，适合筛选、排序等少量选项。 */
    @Serializable
    @SerialName("selector")
    data class Selector(
        val id: String,
        val icon: String,
        val label: String? = null,
        val options: List<PluginChipOption>,
        val defaultValue: String? = null,
        val action: PluginAction? = null,
    ) : PluginNode()

    /** 水平等宽排列子节点，用于把筛选与排序放在同一行。 */
    @Serializable
    @SerialName("row")
    data class Row(
        val children: List<PluginNode> = emptyList(),
    ) : PluginNode()

    /** 五星评分控件；选中值写入同名输入，0 表示未评分。 */
    @Serializable
    @SerialName("rating")
    data class Rating(
        val id: String,
        val label: String = "地区评分",
        val max: Int = 5,
        val defaultValue: String? = null,
    ) : PluginNode()

    /** 周期导航：上一段/下一段与当前范围标签，anchorId 保存当前锚点日期。 */
    @Serializable
    @SerialName("periodNav")
    data class PeriodNav(
        val sourceId: String,
        val anchorId: String = "anchor",
        val shiftAction: PluginAction,
        val resetLabel: String = "今天",
    ) : PluginNode()

    /** 数据源提供的柱状图；可选动作在选中柱子后由“查看明细”触发。 */
    @Serializable
    @SerialName("barChart")
    data class BarChart(
        val sourceId: String,
        val title: String = "趋势",
        val action: PluginAction? = null,
        /** 为 true 时在图表卡片内提供柱状图/折线图切换，默认显示柱状图；旧宿主忽略该字段。 */
        val showStyleToggle: Boolean = false,
    ) : PluginNode()

    /** 数据源提供的分类环图。 */
    @Serializable
    @SerialName("donutChart")
    data class DonutChart(
        val sourceId: String,
        val title: String = "分类",
    ) : PluginNode()

    @Serializable
    @SerialName("input")
    data class Input(
        val id: String,
        val label: String,
        val placeholder: String = "",
        val kind: PluginInputKind = PluginInputKind.TEXT,
        val required: Boolean = false,
        val multiline: Boolean = false,
        /** 键盘搜索/完成时触发的动作；提供时输入框显示搜索键。 */
        val action: PluginAction? = null,
        /** 页面打开时自动聚焦，适合金额、标题等首要输入。 */
        val autofocus: Boolean = false,
        /** v2：提交前校验；不通过时宿主显示内联错误并阻止动作。 */
        val validation: PluginInputValidation? = null,
        /** 可选的功能说明：在标签旁显示浅色小问号，点击展开浮层说明。 */
        val help: String = "",
    ) : PluginNode()

    /** 数据源提供的行政区划地图；点击区域时可携带区域参数触发动作。 */
    @Serializable
    @SerialName("geoMap")
    data class GeoMap(
        val sourceId: String,
        val height: Int = 480,
        /** 是否支持双指缩放与拖动；一级全国地图建议开启。 */
        val zoomable: Boolean = false,
        val action: PluginAction? = null,
    ) : PluginNode()

    /** 数据源驱动的月历网格；点选日期时可携带 date 参数触发动作。 */
    @Serializable
    @SerialName("calendar")
    data class Calendar(
        val sourceId: String,
        val title: String = "",
        /** 点选日期时触发的动作；宿主附带 ISO 日期参数 date。 */
        val dayAction: PluginAction? = null,
        /** 是否显示星期表头。 */
        val showWeekdays: Boolean = true,
    ) : PluginNode()

    /**
     * 数据源驱动的主行动按钮：文案与动作取自数据源返回的 primaryAction，
     * 适合「经期来了 / 经期结束了」这类随状态变化的主按钮。
     */
    @Serializable
    @SerialName("actionButton")
    data class ActionButton(
        val sourceId: String,
        /** 数据源未提供主行动时的兜底文案；为空时不渲染。 */
        val fallbackLabel: String = "",
        val emphasis: PluginButtonEmphasis = PluginButtonEmphasis.PRIMARY,
    ) : PluginNode()

    @Serializable
    @SerialName("empty")
    data class Empty(
        val title: String,
        val message: String = "",
    ) : PluginNode()

    @Serializable
    @SerialName("loading")
    data class Loading(
        val text: String = "加载中…",
    ) : PluginNode()

    // ------------------------------------------------------------------
    // schema v2 节点。v1 文档出现这些节点会被校验器拒绝。
    // ------------------------------------------------------------------

    /** v2：条件容器，条件成立时才渲染 children。 */
    @Serializable
    @SerialName("when")
    data class When(
        val condition: PluginCondition,
        val children: List<PluginNode> = emptyList(),
    ) : PluginNode()

    /**
     * v2：声明式分栏。
     *
     * 宽屏下 primary 在左、secondary 在右；窄屏按 primary、secondary 顺序堆叠。
     * 取代 v1 由宿主启发式判断的“摘要 + 列表”分栏。
     */
    @Serializable
    @SerialName("pane")
    data class Pane(
        val primary: List<PluginNode> = emptyList(),
        val secondary: List<PluginNode> = emptyList(),
        /** 主栏宽度占比，0.2..0.8。 */
        val primaryWeight: Float = 0.38f,
    ) : PluginNode()

    /** v2：数据源驱动的卡片网格。 */
    @Serializable
    @SerialName("cardList")
    data class CardList(
        val sourceId: String,
        /** 窄屏列数，1..2；宽屏会自动放大到最多 4 列。 */
        val columns: Int = 2,
        val emptyTitle: String = "暂无内容",
        val emptyMessage: String = "",
        val emptyActionLabel: String? = null,
        val emptyAction: PluginAction? = null,
        val carryInputs: Boolean = false,
        val collapsedCount: Int = 0,
        val loadMoreAction: PluginAction? = null,
        val loadMoreLabel: String = "加载更多",
    ) : PluginNode()

    /** v2：M3 开关；选中值以 "true"/"false" 写入 id。 */
    @Serializable
    @SerialName("switch")
    data class Switch(
        val id: String,
        val label: String,
        val defaultValue: Boolean = false,
        val action: PluginAction? = null,
        /** 可选的功能说明：在标签旁显示浅色小问号，点击展开浮层说明。 */
        val help: String = "",
    ) : PluginNode()

    /** v2：M3 滑块；选中值以字符串写入 id。 */
    @Serializable
    @SerialName("slider")
    data class Slider(
        val id: String,
        val label: String,
        val min: Float = 0f,
        val max: Float = 100f,
        val step: Float = 1f,
        val defaultValue: Float? = null,
        val unit: String = "",
        val action: PluginAction? = null,
    ) : PluginNode()

    /** v2：分隔线。 */
    @Serializable
    @SerialName("divider")
    data class Divider(
        val inset: Boolean = false,
    ) : PluginNode()

    /** v2：提示横幅。 */
    @Serializable
    @SerialName("banner")
    data class Banner(
        val tone: PluginBannerTone = PluginBannerTone.INFO,
        val title: String,
        val message: String = "",
        val actionLabel: String? = null,
        val action: PluginAction? = null,
    ) : PluginNode()

    /** v2：键值列表，值右对齐。 */
    @Serializable
    @SerialName("keyValue")
    data class KeyValue(
        val items: List<PluginKeyValueItem> = emptyList(),
    ) : PluginNode()

    /** v2：静态进度条。 */
    @Serializable
    @SerialName("progress")
    data class Progress(
        val label: String = "",
        /** 0..1。 */
        val value: Float,
        val valueLabel: String = "",
        val tone: PluginDataTone = PluginDataTone.NEUTRAL,
    ) : PluginNode()

    /** v2：M3 标签页；选中值写入 id。 */
    @Serializable
    @SerialName("tabs")
    data class Tabs(
        val id: String,
        val options: List<PluginChipOption> = emptyList(),
        val defaultValue: String? = null,
        val action: PluginAction? = null,
    ) : PluginNode()

    /**
     * v2：数据源驱动的通用动效舞台。
     *
     * 仅承载状态差异驱动的本地补间动画，不开放帧循环或脚本；
     * 支持 GRID / NORMALIZED 布局、四向滑动与元素/空格点选。
     */
    @Serializable
    @SerialName("motionBoard")
    data class MotionBoard(
        val sourceId: String,
        val layout: PluginMotionLayout = PluginMotionLayout.GRID,
        val rows: Int = 4,
        val cols: Int = 4,
        /** 舞台宽高比；null 时 GRID 自动取 cols/rows，NORMALIZED 默认 1.0f。 */
        val aspectRatio: Float? = null,
        val swipeUpAction: PluginAction? = null,
        val swipeDownAction: PluginAction? = null,
        val swipeLeftAction: PluginAction? = null,
        val swipeRightAction: PluginAction? = null,
        /** 点选元素时触发；宿主附带 itemId、row、col（及元素 params）。 */
        val itemAction: PluginAction? = null,
        /** GRID 模式下点选空格时触发；宿主附带 row、col。 */
        val cellAction: PluginAction? = null,
        /** 拖放元素松手时触发；宿主附带 itemId、row、col、targetRow、targetCol、dropX、dropY（及元素 params）。 */
        val dropAction: PluginAction? = null,
        val gapDp: Int = 8,
        val showEmptyCells: Boolean = true,
    ) : PluginNode()

    /**
     * 解析器遇到未知节点类型时的降级占位。
     *
     * 只由 [PluginPageParser] 构造，不会从 JSON 直接解码；宿主渲染为一行弱化提示，
     * 避免未来版本的节点让整个插件不可用。
     */
    /** v2：把数据源给出的文本在本地渲染为二维码；payload 为空时不渲染。 */
    @Serializable
    @SerialName("qrCode")
    data class QrCode(
        val sourceId: String,
        /** 二维码边长（dp），校验范围 96..320。 */
        val sizeDp: Int = 180,
    ) : PluginNode()

    /**
     * v2：数据源驱动的通用 3D 翻书阅读器。
     *
     * 保留四周桌面背景营造书本立体感，支持封面展示、纸张材质底纹、贴纸图层与真实 3D 翻页动效，
     * 适用于手账本、游记画册、读书笔记、相册与卡片图鉴等任意翻阅类场景。
     */
    @Serializable
    @SerialName("bookReader")
    data class BookReader(
        val sourceId: String,
        /** 书页宽高比（默认 0.72f，接近 A5 精装本比例），校验范围 0.45..1.6。 */
        val aspectRatio: Float = 0.72f,
        /** 翻页后可选触发的动作；宿主附带 pageId 与 pageIndex。 */
        val flipAction: PluginAction? = null,
        val emptyTitle: String = "这本书还是空白的",
        val emptyMessage: String = "",
        val emptyActionLabel: String? = null,
        val emptyAction: PluginAction? = null,
    ) : PluginNode()

    /**
     * 离线沙箱 WebStage 节点（schema v2）：
     * 在严格离线沙箱中加载插件包内的本地 HTML/CSS/JS/Canvas 舞台，并通过 `window.LifeHub`
     * JSBridge 调用插件 Action、读取数据源与触发触感反馈，实现无边界的自由画面与交互定制。
     *
     * 安全约束：仅允许访问当前插件包内的相对资源路径，默认禁止外网请求与越权文件访问。
     */
    @Serializable
    @SerialName("webStage")
    data class WebStage(
        /** 插件资产根目录下的 HTML 入口文件相对路径（如 "web/redacted/index.html"）。 */
        val entryAsset: String,
        /** 可选数据源 ID：宿主加载并在刷新时自动通过 `lifehub:data` 事件推送最新数据快照。 */
        val sourceId: String? = null,
        /** true 时作为沉浸式全屏舞台撑满页面内容区；false 时按 aspectRatio 嵌入滚动页面。 */
        val fullScreen: Boolean = true,
        /** fullScreen = false 时的舞台宽高比（0.4..2.5）。 */
        val aspectRatio: Float? = null,
        /** 可选加载底色（"#RRGGBB" 或 "#AARRGGBB"）；为空时自动跟随宿主当前主题 surface 颜色。 */
        val backgroundColor: String? = null,
    ) : PluginNode()

    @Serializable
    @SerialName("__unknown__")
    data class Unknown(
        /** 原节点类型名；用 originalType 避免与多态判别字段 type 冲突。 */
        @SerialName("originalType") val type: String,
        val raw: String = "",
    ) : PluginNode()
}

/** 节点类型名集合，供解析器判断“未知类型”与校验器判断版本门禁。 */
object PluginNodeTypes {
    /** v1 与 v2 都允许的节点类型。 */
    val V1: Set<String> = setOf(
        "title", "text", "button", "section", "list", "recordList", "metrics",
        "dateStrip", "dateWheel", "emojiPicker", "chips", "segmented", "datePicker",
        "iconGrid", "selector", "row", "rating", "periodNav", "barChart", "donutChart",
        "input", "geoMap", "calendar", "actionButton", "timePicker", "empty", "loading",
    )

    /** 只有 schemaVersion 2 才允许的节点类型。 */
    val V2_ONLY: Set<String> = setOf(
        "when", "pane", "cardList", "switch", "slider", "divider",
        "banner", "keyValue", "progress", "tabs", "motionBoard", "qrCode", "bookReader", "webStage",
    )

    val ALL: Set<String> = V1 + V2_ONLY
}

/** v2 条件表达式；按当前页面输入值求值。 */
@Serializable
sealed class PluginCondition {

    @Serializable
    @SerialName("all")
    data class All(val conditions: List<PluginCondition> = emptyList()) : PluginCondition()

    @Serializable
    @SerialName("any")
    data class Any(val conditions: List<PluginCondition> = emptyList()) : PluginCondition()

    @Serializable
    @SerialName("equals")
    data class Equals(val inputId: String, val value: String) : PluginCondition()

    @Serializable
    @SerialName("notEquals")
    data class NotEquals(val inputId: String, val value: String) : PluginCondition()

    @Serializable
    @SerialName("in")
    data class In(val inputId: String, val values: List<String> = emptyList()) : PluginCondition()

    @Serializable
    @SerialName("notEmpty")
    data class NotEmpty(val inputId: String) : PluginCondition()

    @Serializable
    @SerialName("empty")
    data class Empty(val inputId: String) : PluginCondition()

    /** 引用到的输入 id，供校验器检查是否真实存在。 */
    fun referencedInputIds(): List<String> = when (this) {
        is All -> conditions.flatMap { it.referencedInputIds() }
        is Any -> conditions.flatMap { it.referencedInputIds() }
        is Equals -> listOf(inputId)
        is NotEquals -> listOf(inputId)
        is In -> listOf(inputId)
        is NotEmpty -> listOf(inputId)
        is Empty -> listOf(inputId)
    }
}

/** 按当前输入值求值；[values] 为页面输入快照。 */
fun PluginCondition.evaluate(values: Map<String, String>): Boolean = when (this) {
    is PluginCondition.All -> conditions.all { it.evaluate(values) }
    is PluginCondition.Any -> conditions.any { it.evaluate(values) }
    is PluginCondition.Equals -> values[inputId].orEmpty() == value
    is PluginCondition.NotEquals -> values[inputId].orEmpty() != value
    is PluginCondition.In -> values[inputId].orEmpty() in this.values
    is PluginCondition.NotEmpty -> !values[inputId].isNullOrBlank()
    is PluginCondition.Empty -> values[inputId].isNullOrBlank()
}

/** v2 输入校验规则。 */
@Serializable
data class PluginInputValidation(
    /** 数值下限；适用于 money 与纯数字输入。 */
    val min: Double? = null,
    /** 数值上限。 */
    val max: Double? = null,
    /** 文本长度下限。 */
    val minLength: Int? = null,
    /** 文本长度上限。 */
    val maxLength: Int? = null,
    /** 正则表达式；宿主用 java.util.regex 校验。 */
    val pattern: String? = null,
    /** 校验失败时显示的文案；为空时宿主使用默认提示。 */
    val message: String = "",
)

/**
 * 校验正则的安全检查。
 *
 * Java 正则没有超时机制，嵌套量词（如 `(a+)+`）或量词修饰含 `|` 的分组
 * 可能造成灾难性回溯。这里在页面加载时拒绝常见高风险结构；
 * 运行时校验也会再次检查，避免旧页面绕过。
 */
object PluginPatternSafety {
    private val BACKREFERENCE = Regex("""\\[1-9]|\\k<""")

    /** 返回 null 表示可以执行；否则返回拒绝原因。 */
    fun rejectionReason(pattern: String): String? {
        if (BACKREFERENCE.containsMatchIn(pattern)) return "不支持反向引用"
        if (hasNestedQuantifier(pattern)) {
            return "不支持嵌套量词或量词修饰含 | 的分组"
        }
        return null
    }

    private class Frame(val start: Int) {
        var hasQuantifier = false
        var hasAlternation = false
    }

    private fun hasNestedQuantifier(pattern: String): Boolean {
        val stack = mutableListOf<Frame>()
        var inClass = false
        var escaped = false
        var i = 0
        while (i < pattern.length) {
            val c = pattern[i]
            if (escaped) {
                escaped = false
                i++
                continue
            }
            if (c == '\\') {
                escaped = true
                i++
                continue
            }
            if (inClass) {
                if (c == ']') inClass = false
                i++
                continue
            }
            when (c) {
                '[' -> inClass = true
                '(' -> stack += Frame(i)
                '|' -> stack.lastOrNull()?.hasAlternation = true
                '*', '+', '?' -> {
                    val frame = stack.lastOrNull()
                    // 组开头的 ? 属于 (?i)、非捕获组等修饰符，不是量词。
                    if (frame != null && i != frame.start + 1) {
                        frame.hasQuantifier = true
                    }
                }
                '{' -> {
                    if (pattern.getOrNull(i + 1)?.isDigit() == true) {
                        stack.lastOrNull()?.hasQuantifier = true
                    }
                }
                ')' -> {
                    if (stack.isEmpty()) {
                        i++
                        continue
                    }
                    val frame = stack.removeAt(stack.lastIndex)
                    val next = pattern.getOrNull(i + 1)
                    val quantified = next == '*' || next == '+' || next == '?' || next == '{'
                    if (quantified && (frame.hasQuantifier || frame.hasAlternation)) {
                        return true
                    }
                    val parent = stack.lastOrNull()
                    if (parent != null && (frame.hasQuantifier || frame.hasAlternation)) {
                        parent.hasQuantifier = true
                        if (frame.hasAlternation) parent.hasAlternation = true
                    }
                }
            }
            i++
        }
        return false
    }

    private class RegexBudgetExceeded : RuntimeException()

    private class StepBudget(var remaining: Int)

    private class BoundedCharSequence(
        private val text: String,
        private val budget: StepBudget,
    ) : CharSequence {
        override val length: Int get() = text.length

        override fun get(index: Int): Char {
            if (budget.remaining-- <= 0) throw RegexBudgetExceeded()
            return text[index]
        }

        override fun subSequence(startIndex: Int, endIndex: Int): CharSequence =
            BoundedCharSequence(text.substring(startIndex, endIndex), budget)

        override fun toString(): String = text
    }

    /**
     * 带执行步数预算的正则匹配。
     *
     * 返回 null 表示超过预算（通常意味着灾难性回溯），调用方应提示校验超时。
     * 这里通过限制 [CharSequence] 的读取次数中止失控匹配，不需要额外线程。
     */
    fun matches(pattern: String, value: String): Boolean? = try {
        Regex(pattern).matches(
            BoundedCharSequence(value, StepBudget(MAX_MATCH_STEPS)),
        )
    } catch (_: RegexBudgetExceeded) {
        null
    }

    private const val MAX_MATCH_STEPS = 100_000
}

@Serializable
data class PluginKeyValueItem(
    val label: String,
    val value: String,
)

@Serializable
enum class PluginBannerTone {
    @SerialName("info")
    INFO,

    @SerialName("success")
    SUCCESS,

    @SerialName("warning")
    WARNING,

    @SerialName("danger")
    DANGER,
}

@Serializable
data class PluginListItem(
    val title: String,
    val subtitle: String = "",
    val trailing: String = "",
)

@Serializable
data class PluginChipOption(
    val label: String,
    val value: String,
)

@Serializable
enum class PluginButtonEmphasis {
    @SerialName("primary")
    PRIMARY,

    @SerialName("secondary")
    SECONDARY,
}

@Serializable
enum class PluginInputKind {
    @SerialName("text")
    TEXT,

    @SerialName("money")
    MONEY,

    @SerialName("date")
    DATE,
}

/**
 * 动作绑定。`host` 交给宿主注册的 action handler，`navigate` 只允许跳到 manifest 声明的页面。
 */
@Serializable
sealed class PluginAction {

    @Serializable
    @SerialName("host")
    data class Host(
        val actionId: String,
        val params: Map<String, String> = emptyMap(),
        val confirm: PluginConfirmDialog? = null,
    ) : PluginAction()

    @Serializable
    @SerialName("navigate")
    data class Navigate(
        val pageId: String,
        val params: Map<String, String> = emptyMap(),
        val confirm: PluginConfirmDialog? = null,
    ) : PluginAction()
}

@Serializable
data class PluginConfirmDialog(
    val title: String,
    val message: String,
    val confirmLabel: String = "确定",
    val cancelLabel: String = "取消",
)
