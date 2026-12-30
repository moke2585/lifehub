package com.lifehub.pluginapi

import kotlinx.serialization.Serializable

/**
 * 动态数据源：插件页面中的 recordList 节点按 sourceId 向宿主请求内容。
 * 数据源由第一方插件注册，宿主负责能力授权、存储注入与输出限额校验。
 */
@Serializable
data class PluginPageDataRequest(
    val pluginId: String,
    val pageId: String,
    val sourceId: String,
    val params: Map<String, String> = emptyMap(),
    /** v2：分页偏移量；宿主在“加载更多”时传入当前已展示的条目数。 */
    val offset: Int = 0,
)

data class PluginPageDataContext(
    val request: PluginPageDataRequest,
    val storage: PluginStorage? = null,
    /** 只读插件目录内的静态资源，例如内置地图数据。 */
    val assetReader: ((String) -> String?)? = null,
)

/** 归一化地图坐标，x/y 均在 0..1。 */
@Serializable
data class PluginGeoPoint(
    val x: Float,
    val y: Float,
)

@Serializable
enum class PluginGeoLevel {
    PROVINCE,
    CITY,
    COUNTY,
}

/** 地图区域：省界只描边，市/区县可点亮、可点击。 */
@Serializable
data class PluginGeoRegion(
    val id: String,
    val name: String,
    val level: PluginGeoLevel,
    val parentId: String = "",
    val parentName: String = "",
    val provinceId: String = "",
    val provinceName: String = "",
    val note: String = "",
    val lit: Boolean = false,
    val interactive: Boolean = true,
    /** 非空时在地图上绘制名称；用于省名和已点亮区域。 */
    val label: String = "",
    val labelX: Float = 0.5f,
    val labelY: Float = 0.5f,
    /** 点选该区域时附加给动作的参数，例如父级城市 id。 */
    val params: Map<String, String> = emptyMap(),
    val rings: List<List<PluginGeoPoint>> = emptyList(),
)

@Serializable
data class PluginGeoMapData(
    val title: String = "",
    val subtitle: String = "",
    /** 地图投影后的宽高比，宿主据此等比缩放。 */
    val aspectRatio: Float = 1.3f,
    val regions: List<PluginGeoRegion> = emptyList(),
)

/** 月历标记的色调；宿主映射到主题角色，插件不能自定义颜色。 */
@Serializable
enum class PluginCalendarTone {
    PRIMARY,
    SECONDARY,
    TERTIARY,
    ERROR,
    NEUTRAL,
}

/** 月历标记的绘制样式。 */
@Serializable
enum class PluginCalendarMarkStyle {
    /** 实心色块，用于已发生的事实。 */
    SOLID,

    /** 实线描边。 */
    OUTLINED,

    /** 虚线描边，用于预测或待确认的区间。 */
    DASHED,

    /** 日期下方的小圆点。 */
    DOT,
}

/**
 * 月历上的一条标记。连续日期用 [rangeStart] / [rangeEnd] 声明起止，
 * 宿主据此把相邻格子连成一条色带并在两端收口。
 */
@Serializable
data class PluginCalendarMark(
    val tone: PluginCalendarTone = PluginCalendarTone.PRIMARY,
    val style: PluginCalendarMarkStyle = PluginCalendarMarkStyle.SOLID,
    val label: String = "",
    val rangeStart: Boolean = false,
    val rangeEnd: Boolean = false,
)

@Serializable
data class PluginCalendarDay(
    /** ISO 日期，例如 2026-12-01。 */
    val date: String,
    /** 当月第几天（1..31）。 */
    val day: Int,
    /** 是否属于当前月；相邻月份的补位格为 false。 */
    val inMonth: Boolean = true,
    val today: Boolean = false,
    val marks: List<PluginCalendarMark> = emptyList(),
    /** 无障碍描述，例如「12月1日，经期第 1 天」。 */
    val label: String = "",
)

@Serializable
data class PluginCalendarLegend(
    val label: String,
    val tone: PluginCalendarTone = PluginCalendarTone.PRIMARY,
    val style: PluginCalendarMarkStyle = PluginCalendarMarkStyle.SOLID,
)

@Serializable
data class PluginCalendarData(
    /** 当前显示的月份，格式 yyyy-MM。 */
    val month: String,
    val weekdays: List<String> = listOf("一", "二", "三", "四", "五", "六", "日"),
    /** 当月网格，含相邻月份补位，共 28–42 项。 */
    val days: List<PluginCalendarDay> = emptyList(),
    val legend: List<PluginCalendarLegend> = emptyList(),
)

/** 动效舞台的坐标系。 */
@Serializable
enum class PluginMotionLayout {
    /** 行列网格坐标系（row / col / rowSpan / colSpan）：适合 2048、华容道、数独、扫雷。 */
    GRID,

    /** 归一化自由坐标系（x / y ∈ 0f..1f，复用 PluginGeoPoint 约定）：适合图钉、贴纸、跳棋点位。 */
    NORMALIZED,
}

/** 动效舞台元素的形状；所有颜色由宿主主题角色决定。 */
@Serializable
enum class PluginMotionShape {
    ROUNDED_RECT,
    CIRCLE,
    PILL,
    CARD,
}

/** 元素状态变化时的补间动效类型。 */
@Serializable
enum class PluginMotionStyle {
    /** 标准直线平滑位移（tween FastOutSlowIn）。 */
    SLIDE,

    /** 弹性位移（spring，带轻微回弹）。 */
    SPRING,

    /** 抛物线弧度跳跃（按进度 t 叠加 -sin(t * π) * arcHeight 垂直偏移）。 */
    ARC,

    /** 原地淡入缩放（不强调位移轨迹，适合翻牌/揭晓/完成）。 */
    FADE_SCALE,
}

/** 元素语义色调；宿主映射到 MaterialTheme.colorScheme 角色。 */
@Serializable
enum class PluginMotionTone {
    NEUTRAL,
    PRIMARY,
    SECONDARY,
    TERTIARY,
    POSITIVE,
    NEGATIVE,
    MUTED,
}

/** 动效舞台上的一个元素；同一 id 在连续状态间保持身份并补间移动。 */
@Serializable
data class PluginMotionItem(
    /** 稳定唯一 ID：宿主据此跟踪元素并执行补间动效。 */
    val id: String,
    /** GRID 模式下使用。 */
    val row: Int = 0,
    val col: Int = 0,
    val rowSpan: Int = 1,
    val colSpan: Int = 1,
    /** NORMALIZED 模式下使用：元素中心点坐标，均在 0f..1f。 */
    val x: Float = 0.5f,
    val y: Float = 0.5f,
    /** NORMALIZED 模式下的相对宽度/高度比例（0f < v <= 1f）；null 时使用默认尺寸。 */
    val widthFraction: Float? = null,
    val heightFraction: Float? = null,
    val shape: PluginMotionShape = PluginMotionShape.ROUNDED_RECT,
    /** 为 null 时继承舞台的 defaultMotion。 */
    val motion: PluginMotionStyle? = null,
    /** 主文案（如 "2048"、"A"）。 */
    val label: String = "",
    /** 次要角标/副文案。 */
    val subLabel: String = "",
    /** 前置 Emoji 或符号（artAsset 缺失/失败时的兜底）。 */
    val leadingText: String = "",
    /** 可选：相对插件资产根目录的 PNG/WebP 路径，复用 PluginArtRepository 安全解码。 */
    val artAsset: String? = null,
    val tone: PluginMotionTone = PluginMotionTone.PRIMARY,
    /** 强调级别（0..12），宿主据此映射色阶或描边，适配 2048 等数值梯度。 */
    val level: Int = 0,
    /** 层级顺序；数值大者绘制在上层。 */
    val zIndex: Int = 0,
    /** 新出现时播放弹出动画。 */
    val spawned: Boolean = false,
    /** 同位置或合并/触发变化时播放脉冲动画。 */
    val merged: Boolean = false,
    val interactive: Boolean = true,
    /** 是否允许拖起元素并在舞台上跟手移动；需配合 MotionBoard.dropAction 使用。 */
    val draggable: Boolean = false,
    /** 可选拖拽编组 ID：拖起某元素时，同编组且 zIndex >= 该元素的子叠会整体跟手移动。 */
    val dragGroupId: String? = null,
    /** 可选旋转角度（度，-180..180），用于手贴贴纸、胶带或扇形卡牌的自然微倾感。 */
    val rotation: Float = 0f,
    /** 为 true 且 artAsset 存在时，以 artAsset 为底图并在其上叠加 label / subLabel（适合档案卡、便签、桌游卡牌）。 */
    val overlayLabels: Boolean = false,
    /** 点选或拖放元素时附加给 itemAction / dropAction 的额外参数。 */
    val params: Map<String, String> = emptyMap(),
)

/** 动效舞台上连接两个元素的通用关系连线（如侦探证据墙红线、思维导图/关系图谱连线）。 */
@Serializable
data class PluginMotionEdge(
    val id: String,
    /** 起点元素 ID（必须存在于同一舞台的 items 中）。 */
    val fromId: String,
    /** 终点元素 ID（必须存在于同一舞台的 items 中）。 */
    val toId: String,
    /** 可选：连线中点标签徽章（如“时间线矛盾”、“同谋”）。 */
    val label: String = "",
    /** 语义色调；宿主映射到对应语义颜色（NEGATIVE 为经典红色）。 */
    val tone: PluginMotionTone = PluginMotionTone.NEGATIVE,
    /** 是否绘制为虚线（如待验证推测连线）。 */
    val dashed: Boolean = false,
    /** 线宽（dp），宿主钳制到 1f..6f。 */
    val strokeWidthDp: Float = 2.5f,
)

/** motionBoard 节点使用的通用动效舞台数据；与 metrics 可共用同一数据源。 */
@Serializable
data class PluginMotionBoardData(
    val layout: PluginMotionLayout = PluginMotionLayout.GRID,
    val rows: Int = 4,
    val cols: Int = 4,
    val items: List<PluginMotionItem> = emptyList(),
    /** 可选：连接舞台元素之间的关系连线（如红线举证、关系图谱）。 */
    val edges: List<PluginMotionEdge> = emptyList(),
    val subtitle: String = "",
    /** 为 true 时禁用全部滑动与点击手势（如结算或等待对手回合）。 */
    val locked: Boolean = false,
    /** 每次有效状态变化递增，用于触发同位置 merged 脉冲动画。 */
    val revision: Int = 0,
    val defaultMotion: PluginMotionStyle = PluginMotionStyle.SLIDE,
    /** 过渡时长（毫秒），宿主钳制到 80..600ms。 */
    val defaultDurationMs: Int = 140,
    /**
     * 可选：相对插件资产根目录的舞台底图 PNG/WebP 路径（如棋盘网格/楚河汉界/星位）。
     * 加载成功时宿主铺满舞台并自动隐藏默认空网格，缺失/非法/旧宿主自动回退空网格。
     */
    val backgroundAsset: String? = null,
)

/** qrCode 节点使用的数据：宿主在本地把 [payload] 编码为二维码；payload 为空时节点不渲染。 */
@Serializable
data class PluginQrCodeData(
    val payload: String = "",
    /** 二维码上方标题，例如“对手扫码加入房间”。 */
    val label: String = "",
    /** 二维码下方说明，例如“同一热点/局域网下扫码”。 */
    val hint: String = "",
)

/** bookReader 书页上的一枚装饰贴纸或印章。 */
@Serializable
data class PluginBookSticker(
    val id: String,
    val artAsset: String,
    /** 归一化中心坐标（0..1）。 */
    val x: Float = 0.5f,
    val y: Float = 0.5f,
    /** 相对书页宽度的比例（0.05..0.6）。 */
    val widthFraction: Float = 0.18f,
    /** 旋转角度（度，-180..180）。 */
    val rotation: Float = 0f,
)

/** bookReader 的单页内容。 */
@Serializable
data class PluginBookPage(
    val id: String,
    /** 单页纸张纹理底图（PNG/WebP）；为空时使用暖米白默认纸面。 */
    val paperAsset: String? = null,
    /** 页面顶部角落的手绘贴纸/印章（如心情或天气贴纸）。 */
    val headerArtAsset: String? = null,
    /** 日期邮戳文案，例如 "2026.12.26 · 周六"。 */
    val dateStamp: String = "",
    /** 顶部轻量徽标（如天气/地点/模板名）。 */
    val badge: String = "",
    val title: String = "",
    val subtitle: String = "",
    val body: String = "",
    val footer: String = "",
    val tags: List<String> = emptyList(),
    val stickers: List<PluginBookSticker> = emptyList(),
    /** 当前页底部的上下文动作（如贴贴纸、编辑、收藏）。 */
    val actions: List<PluginDataAction> = emptyList(),
)

/** bookReader 节点使用的整本书数据。 */
@Serializable
data class PluginBookData(
    val title: String = "",
    val subtitle: String = "",
    /** 书本四周的桌面背景图（如木纹桌面），保留桌面边缘营造立体感。 */
    val deskAsset: String? = null,
    /** 书本第 0 页精装封面图。 */
    val coverAsset: String? = null,
    /** 封面腰封/徽标文案，例如 "共 12 页"。 */
    val coverBadge: String = "",
    /** 初始翻开页索引：0 为封面，1..N 为内页。 */
    val initialPageIndex: Int = 0,
    val pages: List<PluginBookPage> = emptyList(),
)

@Serializable
data class PluginDataItem(
    val id: String,
    val title: String,
    val subtitle: String = "",
    val trailing: String = "",
    val leadingText: String = "",
    val groupTitle: String = "",
    val groupTotal: String = "",
    val tone: PluginDataTone = PluginDataTone.NEUTRAL,
    /** 已完成条目由宿主置灰并排在列表底部。 */
    val completed: Boolean = false,
    /** 标题最多显示行数；宿主超出后省略。 */
    val titleMaxLines: Int = 1,
    /** 副标题最多显示行数，可包含换行。 */
    val subtitleMaxLines: Int = 1,
    /** 副标题下方的弱化小字，例如紧急程度。 */
    val footer: String = "",
    /** 使用更宽松的独立卡片布局，展示完整标题与多行信息。 */
    val roomy: Boolean = false,
    /** 点击前置图标（emoji）时执行的动作；不占用行点击，用于日常任务提升倍率等场景。 */
    val leadingAction: PluginDataAction? = null,
    /** 覆盖整行点击行为；为 null 时使用第一个 navigate 动作。 */
    val clickAction: PluginAction? = null,
    /** 右滑（开始到结束）动作；动作声明 confirm 时宿主先弹确认框，否则直接执行。 */
    val swipeRightAction: PluginDataAction? = null,
    /** 左滑（结束到开始）动作；动作声明 confirm 时宿主先弹确认框，否则直接执行。 */
    val swipeLeftAction: PluginDataAction? = null,
    val actions: List<PluginDataAction> = emptyList(),
    /** 把 [actions] 收进行尾的三点菜单，给标题与副标题留出更多空间。 */
    val actionsInMenu: Boolean = false,
    /** v2：卡片右上角的短徽标，例如“超支”“已完成”。 */
    val badge: String = "",
    /** v2：卡片底部的进度（0..1）；null 表示不显示。 */
    val progress: Float? = null,
    /** v2：进度条右侧的数值文案，例如“¥120 / ¥300”。 */
    val progressLabel: String = "",
    /** 可选：卡片封面美术图（PNG/WebP），用于书架精装封面、明信片等视觉卡片。 */
    val coverAsset: String? = null,
    /** 可选：前置美术插画/贴纸（PNG/WebP），优先于 leadingText 展示。 */
    val leadingArtAsset: String? = null,
)

@Serializable
enum class PluginDataTone {
    NEUTRAL,
    POSITIVE,
    NEGATIVE,
}

@Serializable
data class PluginDataAction(
    val label: String,
    val action: PluginAction,
    val emphasis: PluginButtonEmphasis = PluginButtonEmphasis.SECONDARY,
    /** 仅滑动动作使用：位置阈值（行宽比例 0..1）；null 使用宿主默认值。 */
    val swipePositionalThreshold: Float? = null,
    /** 仅滑动动作使用：速度阈值（dp/s）；null 使用宿主默认值。 */
    val swipeVelocityThreshold: Float? = null,
)

/** 宿主滑动动作的默认触发阈值；插件未填写时使用。 */
object PluginSwipeDefaults {
    /** 位置阈值：行宽比例。 */
    const val POSITIONAL_THRESHOLD: Float = 0.6f

    /** 速度阈值：dp/s。 */
    const val VELOCITY_THRESHOLD_DP: Float = 500f

    const val MIN_POSITIONAL_THRESHOLD: Float = 0.05f
    const val MAX_POSITIONAL_THRESHOLD: Float = 0.95f
    const val MAX_VELOCITY_THRESHOLD_DP: Float = 5000f
}

@Serializable
data class PluginDataResult(
    val items: List<PluginDataItem> = emptyList(),
    val metrics: List<PluginMetric> = emptyList(),
    val bars: List<PluginBar> = emptyList(),
    val segments: List<PluginSegment> = emptyList(),
    val chartTotal: String = "",
    val periodLabel: String = "",
    val emptyTitle: String = "暂无内容",
    val emptyMessage: String = "",
    /** 数据源被拒绝、缺失或执行失败；宿主据此显示重试而不是普通空态。 */
    val isError: Boolean = false,
    /** geoMap 节点使用的地理数据；与 metrics 可共用同一数据源。 */
    val geo: PluginGeoMapData? = null,
    /** calendar 节点使用的月历数据；与 metrics 可共用同一数据源。 */
    val calendar: PluginCalendarData? = null,
    /** motionBoard 节点使用的通用动效舞台数据；与 metrics 可共用同一数据源。 */
    val motionBoard: PluginMotionBoardData? = null,
    /** qrCode 节点使用的二维码数据；与 metrics 可共用同一数据源。 */
    val qrCode: PluginQrCodeData? = null,
    /** bookReader 节点使用的翻书数据；与 metrics 可共用同一数据源。 */
    val book: PluginBookData? = null,
    /** actionButton 节点使用的主行动；为 null 时宿主按 fallbackLabel 决定是否渲染。 */
    val primaryAction: PluginDataAction? = null,
    /**
     * 数据源回填的输入值：宿主把值写入页面已声明的输入 id，用于设置页等需要展示已保存值的场景。
     *
     * 只写入用户尚未改动过的输入；页面未声明的 id、导航参数已给出的 id 与不在选项内的值会被忽略。
     */
    val fieldValues: Map<String, String> = emptyMap(),
    /**
     * webStage 节点专用的大容量自定义载荷（通常为 JSON 字符串，上限 256KB），
     * 用于棋盘/画布/复杂状态等场景，免受 fieldValues 单字段 500 字符限制。
     */
    val webPayload: String? = null,
)

@Serializable
data class PluginSegment(
    val label: String,
    val value: String,
    val ratio: Float,
)

@Serializable
data class PluginBar(
    val label: String,
    val value: String,
    val ratio: Float,
)

@Serializable
data class PluginMetric(
    val label: String,
    val value: String,
    /** 0..1 的比例，用于可视化进度条；null 表示不显示比例。 */
    val ratio: Float? = null,
    /**
     * 0..1 的已消耗比例；非 null 时宿主绘制双色进度条：
     * 左侧红色表示已消耗，右侧绿色表示剩余，此时忽略 [ratio]。
     */
    val consumedRatio: Float? = null,
    /** 语义色调，宿主据此给指标着色（例如收入绿、支出红）。 */
    val tone: PluginDataTone = PluginDataTone.NEUTRAL,
)

fun interface PluginPageDataHandler {
    fun load(context: PluginPageDataContext): PluginDataResult
}

object PluginDataLimits {
    const val MAX_ITEMS: Int = 200
    const val MAX_ACTIONS_PER_ITEM: Int = 3
    const val MAX_METRICS: Int = 5
    const val MAX_BARS: Int = 31
    const val MAX_SEGMENTS: Int = 8
    const val MAX_FIELD_VALUES: Int = 64
    const val MAX_TEXT_LENGTH: Int = 500
    const val MAX_GEO_REGIONS: Int = 500
    const val MAX_GEO_POINTS: Int = 40000
    const val MAX_CALENDAR_DAYS: Int = 42
    const val MAX_CALENDAR_MARKS_PER_DAY: Int = 2
    const val MAX_CALENDAR_LEGEND: Int = 4

    // ---- schema v2：qrCode ----

    const val MAX_QR_PAYLOAD_LENGTH: Int = 512
    const val MAX_QR_LABEL_LENGTH: Int = 40
    const val MAX_QR_HINT_LENGTH: Int = 120

    // ---- schema v2：motionBoard ----

    /** 动效舞台行列数上限（GRID 模式的 rows / cols）。 */
    const val MAX_MOTION_BOARD_SIDE: Int = 12
    const val MAX_MOTION_ITEMS: Int = 144
    const val MAX_MOTION_EDGES: Int = 64
    const val MAX_MOTION_EDGE_LABEL_LENGTH: Int = 28
    const val MAX_MOTION_LABEL_LENGTH: Int = 24
    const val MAX_MOTION_SUB_LABEL_LENGTH: Int = 16
    const val MAX_MOTION_LEVEL: Int = 12
    const val MIN_MOTION_DURATION_MS: Int = 80
    const val MAX_MOTION_DURATION_MS: Int = 600

    // ---- schema v2：bookReader ----

    const val MAX_BOOK_PAGES: Int = 120
    const val MAX_BOOK_STICKERS_PER_PAGE: Int = 24
    const val MAX_BOOK_BODY_LENGTH: Int = 4000

    // ---- schema v2：webStage ----

    /** webStage 专用载荷长度上限（256 KB 字符）。 */
    const val MAX_WEB_PAYLOAD_LENGTH: Int = 262_144
}
