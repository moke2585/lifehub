package com.lifehub.pluginapi

/**
 * 页面输入字段的收集、裁剪与求值。
 *
 * 宿主渲染器与校验器共用这一份实现，避免两边对新节点的遍历规则出现分歧。
 */
object PluginPageFields {

    /**
     * 按当前输入值裁剪掉条件不成立的 [PluginNode.When]。
     *
     * 裁剪后的树用于渲染、收集输入 id、必填校验与动作参数，
     * 这样被隐藏的输入既不会拦住提交，也不会把残留值带给插件。
     */
    fun prune(nodes: List<PluginNode>, values: Map<String, String>): List<PluginNode> = buildList {
        nodes.forEach { node ->
            when (node) {
                is PluginNode.When ->
                    if (node.condition.evaluate(values)) addAll(prune(node.children, values))

                is PluginNode.Section -> add(node.copy(children = prune(node.children, values)))
                is PluginNode.Row -> add(node.copy(children = prune(node.children, values)))
                is PluginNode.Pane -> add(
                    node.copy(
                        primary = prune(node.primary, values),
                        secondary = prune(node.secondary, values),
                    ),
                )

                else -> add(node)
            }
        }
    }

    /** 页面声明的全部输入 id，按声明顺序去重。 */
    fun fieldIds(nodes: List<PluginNode>): List<String> = buildList {
        val seen = mutableSetOf<String>()
        fun addId(id: String) {
            if (seen.add(id)) add(id)
        }

        fun visit(list: List<PluginNode>) {
            list.forEach { node ->
                when (node) {
                    is PluginNode.Input -> addId(node.id)
                    is PluginNode.Chips -> addId(node.id)
                    is PluginNode.Segmented -> addId(node.id)
                    is PluginNode.DatePicker -> addId(node.id)
                    is PluginNode.TimePicker -> addId(node.id)
                    is PluginNode.Selector -> addId(node.id)
                    is PluginNode.Rating -> addId(node.id)
                    is PluginNode.DateStrip -> addId(node.id)
                    is PluginNode.DateWheel -> addId(node.id)
                    is PluginNode.EmojiPicker -> addId(node.id)
                    is PluginNode.Switch -> addId(node.id)
                    is PluginNode.Slider -> addId(node.id)
                    is PluginNode.Tabs -> addId(node.id)
                    is PluginNode.PeriodNav -> addId(node.anchorId)
                    is PluginNode.IconGrid -> {
                        addId(node.selectedInputId)
                        addId(node.iconInputId)
                    }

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

    /** 页面声明的输入控件（用于必填与校验）。 */
    fun inputs(nodes: List<PluginNode>): List<PluginNode.Input> = buildList {
        fun visit(list: List<PluginNode>) {
            list.forEach { node ->
                when (node) {
                    is PluginNode.Input -> add(node)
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

    /** 页面用到的全部数据源 id。 */
    fun dataSources(nodes: List<PluginNode>): List<String> = buildList {
        val seen = mutableSetOf<String>()
        fun addSource(id: String) {
            if (seen.add(id)) add(id)
        }

        fun visit(list: List<PluginNode>) {
            list.forEach { node ->
                when (node) {
                    is PluginNode.RecordList -> addSource(node.sourceId)
                    is PluginNode.CardList -> addSource(node.sourceId)
                    is PluginNode.Metrics -> addSource(node.sourceId)
                    is PluginNode.BarChart -> addSource(node.sourceId)
                    is PluginNode.DonutChart -> addSource(node.sourceId)
                    is PluginNode.GeoMap -> addSource(node.sourceId)
                    is PluginNode.PeriodNav -> addSource(node.sourceId)
                    is PluginNode.IconGrid -> addSource(node.sourceId)
                    is PluginNode.Calendar -> addSource(node.sourceId)
                    is PluginNode.ActionButton -> addSource(node.sourceId)
                    is PluginNode.MotionBoard -> addSource(node.sourceId)
                    is PluginNode.QrCode -> addSource(node.sourceId)
                    is PluginNode.BookReader -> addSource(node.sourceId)
                    is PluginNode.WebStage -> node.sourceId?.let(::addSource)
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

    /** 节点树中是否命中谓词（含嵌套）。 */
    fun anyNode(nodes: List<PluginNode>, predicate: (PluginNode) -> Boolean): Boolean {
        fun visit(list: List<PluginNode>): Boolean = list.any { node ->
            predicate(node) || when (node) {
                is PluginNode.Section -> visit(node.children)
                is PluginNode.Row -> visit(node.children)
                is PluginNode.When -> visit(node.children)
                is PluginNode.Pane -> visit(node.primary) || visit(node.secondary)
                else -> false
            }
        }
        return visit(nodes)
    }
}

/** 按当前输入值裁剪掉条件不成立的 when 节点。 */
fun PluginPageDocument.prunedNodes(values: Map<String, String>): List<PluginNode> =
    prunedNodes(
        values = values,
        hasConditions = PluginPageFields.anyNode(nodes) { it is PluginNode.When },
    )

/**
 * 已提前判断是否包含 [PluginNode.When] 时使用，避免每次输入变化都重新扫描整棵树。
 */
fun PluginPageDocument.prunedNodes(
    values: Map<String, String>,
    hasConditions: Boolean,
): List<PluginNode> =
    if (hasConditions) {
        PluginPageFields.prune(nodes, values)
    } else {
        // 没有条件节点时直接复用原树，避免每次输入变化都复制整棵树。
        nodes
    }

/** 页面声明的全部输入 id。 */
fun PluginPageDocument.collectFieldIds(): List<String> = PluginPageFields.fieldIds(nodes)

/** 页面用到的全部数据源 id。 */
fun PluginPageDocument.dataSourceIds(): List<String> = PluginPageFields.dataSources(nodes)

/** 页面声明的输入控件。 */
fun PluginPageDocument.collectInputNodes(): List<PluginNode.Input> = PluginPageFields.inputs(nodes)

/**
 * 过滤动作参数：只移除“属于页面输入但当前被条件隐藏”的初始值。
 *
 * `returnTo`、`id` 等非输入参数会原样保留；被 `when` 隐藏的输入不会提交。
 */
fun filterVisibleParams(
    initialParams: Map<String, String>,
    declaredFieldIds: Set<String>,
    visibleFieldIds: Collection<String>,
): Map<String, String> {
    val visible = visibleFieldIds.toSet()
    return initialParams.filterKeys { key ->
        key !in declaredFieldIds || key in visible
    }
}

/**
 * 双轨页面契约：`file` 与 `fileV2` 必须保持一致的页面语义。
 *
 * 布局可以不同，但页面 id、输入 id、数据源 id 与动作引用必须一致，
 * 否则旧宿主/新宿主会看到不同的数据行为。
 */
data class PluginPageContract(
    val pageId: String,
    val fieldIds: Set<String>,
    val dataSourceIds: Set<String>,
    val actionRefs: Set<String>,
) {
    companion object {
        fun of(document: PluginPageDocument): PluginPageContract = PluginPageContract(
            pageId = document.pageId,
            fieldIds = document.collectFieldIds().toSet(),
            dataSourceIds = document.dataSourceIds().toSet(),
            actionRefs = document.collectActionRefs(),
        )
    }
}

/** 页面中所有动作的稳定引用集合，用于双轨一致性比较。 */
fun PluginPageDocument.collectActionRefs(): Set<String> = buildSet {
    fun add(action: PluginAction?) {
        when (action) {
            is PluginAction.Host -> add("host:${action.actionId}")
            is PluginAction.Navigate -> add("navigate:${action.pageId}")
            null -> Unit
        }
    }

    fun visit(nodes: List<PluginNode>) {
        nodes.forEach { node ->
            when (node) {
                is PluginNode.Button -> add(node.action)
                is PluginNode.Input -> add(node.action)
                is PluginNode.DateStrip -> add(node.action)
                is PluginNode.TimePicker -> add(node.action)
                is PluginNode.Chips -> add(node.action)
                is PluginNode.Segmented -> add(node.action)
                is PluginNode.Selector -> add(node.action)
                is PluginNode.PeriodNav -> add(node.shiftAction)
                is PluginNode.BarChart -> add(node.action)
                is PluginNode.RecordList -> {
                    add(node.emptyAction)
                    add(node.loadMoreAction)
                }
                is PluginNode.CardList -> {
                    add(node.emptyAction)
                    add(node.loadMoreAction)
                }
                is PluginNode.IconGrid -> add(node.manageAction)
                is PluginNode.GeoMap -> add(node.action)
                is PluginNode.Calendar -> add(node.dayAction)
                is PluginNode.Switch -> add(node.action)
                is PluginNode.Slider -> add(node.action)
                is PluginNode.Banner -> add(node.action)
                is PluginNode.Tabs -> add(node.action)
                is PluginNode.MotionBoard -> {
                    add(node.swipeUpAction)
                    add(node.swipeDownAction)
                    add(node.swipeLeftAction)
                    add(node.swipeRightAction)
                    add(node.itemAction)
                    add(node.cellAction)
                    add(node.dropAction)
                }
                is PluginNode.BookReader -> {
                    add(node.flipAction)
                    add(node.emptyAction)
                }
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
    topBarActions.forEach { add(it.action) }
}
