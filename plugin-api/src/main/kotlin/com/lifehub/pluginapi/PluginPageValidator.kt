package com.lifehub.pluginapi

/**
 * 页面 schema 校验器。除格式与资源上限外，还检查导航目标是否在 manifest 的页面清单中。
 */
object PluginPageValidator {
    private val inputIdPattern = Regex("^[a-z][a-zA-Z0-9_]{0,63}$")
    private val timeValuePattern = Regex("^([01]\\d|2[0-3]):[0-5]\\d$")
    private val dataSourcePattern = Regex("^[a-z][a-zA-Z0-9_]{0,63}$")
    private val actionIdPattern = Regex("^[a-z][a-zA-Z0-9_.-]*$")
    private val paramKeyPattern = Regex("^[a-zA-Z][a-zA-Z0-9_]{0,63}$")
    private val WEB_HEX_COLOR_PATTERN = Regex("^#([0-9A-Fa-f]{6}|[0-9A-Fa-f]{8})$")

    fun validate(
        document: PluginPageDocument,
        expectedPageId: String,
        availablePageIds: Set<String>,
    ): List<PluginIssue> {
        val context = ValidationContext(availablePageIds, document.schemaVersion)
        val issues = context.issues

        if (document.schemaVersion !in PluginSchemaLimits.SUPPORTED_SCHEMA_VERSIONS) {
            issues += PluginIssue(
                PluginIssueCode.UNSUPPORTED_SCHEMA_VERSION,
                "页面 ${document.pageId} 的 schemaVersion ${document.schemaVersion} 不受支持，" +
                    "当前支持 ${PluginSchemaLimits.SUPPORTED_SCHEMA_VERSIONS.sorted().joinToString("、")}",
            )
        }
        if (document.pageId != expectedPageId) {
            issues += PluginIssue(
                PluginIssueCode.PAGE_ID_MISMATCH,
                "页面文件声明的 pageId「${document.pageId}」与 manifest 中的「$expectedPageId」不一致",
            )
        }
        if (document.title.isBlank()) {
            issues += PluginIssue(PluginIssueCode.INVALID_SCHEMA, "页面标题不能为空")
        }
        context.checkText(
            value = document.title,
            field = "页面标题",
            maxLength = PluginSchemaLimits.MAX_PAGE_TITLE_LENGTH,
        )
        document.backgroundAsset?.let { asset ->
            if (!PluginPathRules.isSafeAssetPath(asset) || !PluginArtLimits.hasAllowedExtension(asset)) {
                issues += PluginIssue(
                    PluginIssueCode.INVALID_SCHEMA,
                    "页面背景资源路径不合法：$asset",
                )
            }
        }
        if (document.nodes.isEmpty()) {
            issues += PluginIssue(PluginIssueCode.INVALID_SCHEMA, "页面至少需要一个节点")
        }

        context.declaredFieldIds = document.collectFieldIds().toSet()
        context.walk(document.nodes, depth = 1)
        context.validateTopBarActions(document.topBarActions)

        if (context.nodeCount > PluginSchemaLimits.MAX_NODES_PER_PAGE) {
            issues += PluginIssue(
                PluginIssueCode.TOO_MANY_NODES,
                "页面节点数 ${context.nodeCount} 超过上限 ${PluginSchemaLimits.MAX_NODES_PER_PAGE}",
            )
        }
        if (context.maxDepth > PluginSchemaLimits.MAX_NODE_DEPTH) {
            issues += PluginIssue(
                PluginIssueCode.NODE_TOO_DEEP,
                "页面节点嵌套深度 ${context.maxDepth} 超过上限 ${PluginSchemaLimits.MAX_NODE_DEPTH}",
            )
        }
        return issues
    }

    /**
     * 页面中被降级为占位的未知节点类型。
     *
     * 这些节点不会让插件不可用，但宿主无法渲染，调用方应记录日志或在工具链里给出警告。
     */
    fun unknownNodeTypes(document: PluginPageDocument): List<String> {
        val types = mutableListOf<String>()

        fun visit(nodes: List<PluginNode>) {
            nodes.forEach { node ->
                when (node) {
                    is PluginNode.Unknown -> types += node.type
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
        visit(document.nodes)
        return types
    }

    private class ValidationContext(
        private val availablePageIds: Set<String>,
        private val schemaVersion: Int,
    ) {
        val issues = mutableListOf<PluginIssue>()
        var nodeCount = 0
            private set
        var maxDepth = 0
            private set

        /** 页面声明的全部输入 id；条件表达式只能引用这里的 id。 */
        var declaredFieldIds: Set<String> = emptySet()

        private val inputIds = mutableSetOf<String>()

        private val isV2: Boolean get() = schemaVersion >= 2

        /** v2 专属能力在 v1 文档里必须报错，避免旧宿主拿到无法渲染的页面。 */
        private fun requireV2(what: String) {
            if (!isV2) {
                report(PluginIssueCode.INVALID_SCHEMA, "$what 需要 schemaVersion 2")
            }
        }

        fun validateTopBarActions(actions: List<PluginTopBarAction>) {
            if (actions.size > 6) {
                report(PluginIssueCode.INVALID_SCHEMA, "顶栏动作最多 6 个（含浮动按钮）")
            }
            actions.forEach { action ->
                if (action.icon !in PluginTopBarIcons.ALL) {
                    report(
                        PluginIssueCode.INVALID_SCHEMA,
                        "不支持的顶栏图标：${action.icon}",
                    )
                }
                if (action.contentDescription.isBlank()) {
                    report(PluginIssueCode.INVALID_SCHEMA, "顶栏动作描述不能为空")
                }
                checkText(
                    action.contentDescription,
                    "顶栏动作描述",
                    PluginSchemaLimits.MAX_BUTTON_LABEL_LENGTH,
                )
                validateAction(action.action)
            }
        }

        fun walk(nodes: List<PluginNode>, depth: Int) {
            if (depth > PluginSchemaLimits.MAX_NODE_DEPTH) {
                maxDepth = maxOf(maxDepth, depth)
                return
            }
            maxDepth = maxOf(maxDepth, depth)
            nodes.forEach { node ->
                nodeCount += 1
                when (node) {
                    is PluginNode.Title -> {
                        checkText(node.text, "标题文本", PluginSchemaLimits.MAX_TEXT_LENGTH)
                        if (node.level !in 1..3) {
                            report(PluginIssueCode.INVALID_SCHEMA, "标题 level 只能是 1、2 或 3")
                        }
                    }

                    is PluginNode.Text -> checkText(
                        node.text,
                        "文本",
                        PluginSchemaLimits.MAX_TEXT_LENGTH,
                    )

                    is PluginNode.Button -> {
                        if (node.label.isBlank()) {
                            report(PluginIssueCode.INVALID_SCHEMA, "按钮文案不能为空")
                        }
                        checkText(
                            node.label,
                            "按钮文案",
                            PluginSchemaLimits.MAX_BUTTON_LABEL_LENGTH,
                        )
                        validateAction(node.action)
                    }

                    is PluginNode.Section -> {
                        node.title?.let {
                            checkText(it, "分组标题", PluginSchemaLimits.MAX_PAGE_TITLE_LENGTH)
                        }
                        node.backgroundAsset?.let { asset ->
                            if (!PluginPathRules.isSafeAssetPath(asset) ||
                                !PluginArtLimits.hasAllowedExtension(asset)
                            ) {
                                report(
                                    PluginIssueCode.INVALID_SCHEMA,
                                    "分组背景资源路径不合法：$asset",
                                )
                            }
                        }
                        walk(node.children, depth + 1)
                    }

                    is PluginNode.Row -> {
                        if (node.children.isEmpty() || node.children.size > 4) {
                            report(
                                PluginIssueCode.INVALID_SCHEMA,
                                "行内节点数量必须在 1..4 之间",
                            )
                        }
                        walk(node.children, depth + 1)
                    }

                    is PluginNode.ListBlock -> {
                        if (node.items.size > PluginSchemaLimits.MAX_LIST_ITEMS) {
                            report(
                                PluginIssueCode.TOO_MANY_LIST_ITEMS,
                                "列表项 ${node.items.size} 超过上限 ${PluginSchemaLimits.MAX_LIST_ITEMS}",
                            )
                        }
                        node.items.forEach { item ->
                            if (item.title.isBlank()) {
                                report(PluginIssueCode.INVALID_SCHEMA, "列表项标题不能为空")
                            }
                            checkText(
                                item.title,
                                "列表项标题",
                                PluginSchemaLimits.MAX_LIST_ITEM_TEXT_LENGTH,
                            )
                            checkText(
                                item.subtitle,
                                "列表项副标题",
                                PluginSchemaLimits.MAX_LIST_ITEM_TEXT_LENGTH,
                            )
                            checkText(
                                item.trailing,
                                "列表项尾部文本",
                                PluginSchemaLimits.MAX_LIST_ITEM_TEXT_LENGTH,
                            )
                        }
                    }

                    is PluginNode.RecordList -> {
                        if (!dataSourcePattern.matches(node.sourceId)) {
                            report(
                                PluginIssueCode.INVALID_DATA_SOURCE,
                                "数据源 id 不合法：${node.sourceId}",
                            )
                        }
                        if (node.emptyTitle.isBlank()) {
                            report(PluginIssueCode.INVALID_SCHEMA, "记录列表空态标题不能为空")
                        }
                        checkText(node.emptyTitle, "记录列表空态标题", PluginSchemaLimits.MAX_TEXT_LENGTH)
                        checkText(node.emptyMessage, "记录列表空态说明", PluginSchemaLimits.MAX_TEXT_LENGTH)
                        if ((node.emptyActionLabel == null) != (node.emptyAction == null)) {
                            report(
                                PluginIssueCode.INVALID_SCHEMA,
                                "记录列表空态按钮文案与动作必须同时提供",
                            )
                        }
                        node.emptyActionLabel?.let {
                            if (it.isBlank()) {
                                report(PluginIssueCode.INVALID_SCHEMA, "空态按钮文案不能为空")
                            }
                            checkText(it, "空态按钮文案", PluginSchemaLimits.MAX_BUTTON_LABEL_LENGTH)
                        }
                        node.emptyAction?.let { validateAction(it) }
                        if (node.collapsedCount < 0) {
                            report(PluginIssueCode.INVALID_SCHEMA, "记录列表折叠条数不能为负数")
                        }
                        if (node.loadMoreAction != null) {
                            requireV2("recordList.loadMoreAction")
                            validateAction(node.loadMoreAction)
                        }
                        if (node.loadMoreLabel.isBlank()) {
                            report(PluginIssueCode.INVALID_SCHEMA, "记录列表加载更多文案不能为空")
                        }
                        checkText(
                            node.loadMoreLabel,
                            "记录列表加载更多文案",
                            PluginSchemaLimits.MAX_BUTTON_LABEL_LENGTH,
                        )
                    }

                    is PluginNode.Metrics -> {
                        if (!dataSourcePattern.matches(node.sourceId)) {
                            report(
                                PluginIssueCode.INVALID_DATA_SOURCE,
                                "指标数据源 id 不合法：${node.sourceId}",
                            )
                        }
                    }

                    is PluginNode.DateStrip -> {
                        if (!inputIdPattern.matches(node.id)) {
                            report(
                                PluginIssueCode.INVALID_INPUT,
                                "日期选择 id 不合法：${node.id}",
                            )
                        }
                        if (node.days !in 1..60) {
                            report(PluginIssueCode.INVALID_SCHEMA, "日期选择天数必须在 1..60 之间")
                        }
                        if (node.label.isBlank()) {
                            report(PluginIssueCode.INVALID_SCHEMA, "日期选择标签不能为空")
                        }
                        checkText(node.label, "日期选择标签", PluginSchemaLimits.MAX_PAGE_TITLE_LENGTH)
                        node.action?.let { validateAction(it) }
                    }

                    is PluginNode.DateWheel -> {
                        if (!inputIdPattern.matches(node.id)) {
                            report(
                                PluginIssueCode.INVALID_INPUT,
                                "日期滚轮 id 不合法：${node.id}",
                            )
                        }
                        if (!inputIds.add(node.id)) {
                            report(PluginIssueCode.DUPLICATE_INPUT_ID, "输入 id 重复：${node.id}")
                        }
                        if (inputIds.size > PluginSchemaLimits.MAX_INPUTS_PER_PAGE) {
                            report(
                                PluginIssueCode.INVALID_INPUT,
                                "输入数量超过上限 ${PluginSchemaLimits.MAX_INPUTS_PER_PAGE}",
                            )
                        }
                        if (node.label.isBlank()) {
                            report(PluginIssueCode.INVALID_SCHEMA, "日期滚轮标签不能为空")
                        }
                        checkText(node.label, "日期滚轮标签", PluginSchemaLimits.MAX_PAGE_TITLE_LENGTH)
                        checkText(
                            node.emptyLabel,
                            "日期滚轮空值文案",
                            PluginSchemaLimits.MAX_PAGE_TITLE_LENGTH,
                        )
                    }

                    is PluginNode.EmojiPicker -> {
                        if (!inputIdPattern.matches(node.id)) {
                            report(PluginIssueCode.INVALID_INPUT, "图标选择 id 不合法：${node.id}")
                        }
                        if (!inputIds.add(node.id)) {
                            report(PluginIssueCode.DUPLICATE_INPUT_ID, "输入 id 重复：${node.id}")
                        }
                        if (inputIds.size > PluginSchemaLimits.MAX_INPUTS_PER_PAGE) {
                            report(
                                PluginIssueCode.INVALID_INPUT,
                                "输入数量超过上限 ${PluginSchemaLimits.MAX_INPUTS_PER_PAGE}",
                            )
                        }
                        if (node.label.isBlank()) {
                            report(PluginIssueCode.INVALID_SCHEMA, "图标选择标签不能为空")
                        }
                        checkText(node.label, "图标选择标签", PluginSchemaLimits.MAX_PAGE_TITLE_LENGTH)
                        if (node.options.isEmpty() || node.options.size > 40) {
                            report(
                                PluginIssueCode.INVALID_SCHEMA,
                                "图标选项数量必须在 1..40 之间",
                            )
                        }
                        val optionValues = mutableSetOf<String>()
                        node.options.forEach { option ->
                            if (option.isBlank()) {
                                report(PluginIssueCode.INVALID_SCHEMA, "图标选项不能为空")
                            }
                            checkText(option, "图标选项", 16)
                            if (option.isNotBlank() && !optionValues.add(option)) {
                                report(PluginIssueCode.INVALID_SCHEMA, "图标选项重复：$option")
                            }
                        }
                        node.defaultValue?.let { defaultValue ->
                            if (defaultValue !in optionValues) {
                                report(
                                    PluginIssueCode.INVALID_SCHEMA,
                                    "图标默认值不在选项中：$defaultValue",
                                )
                            }
                        }
                        if (node.collapsedCount < 0) {
                            report(PluginIssueCode.INVALID_SCHEMA, "图标折叠个数不能为负数")
                        }
                    }

                    is PluginNode.Chips -> {
                        if (!inputIdPattern.matches(node.id)) {
                            report(PluginIssueCode.INVALID_INPUT, "快捷选择 id 不合法：${node.id}")
                        }
                        if (node.label.isBlank()) {
                            report(PluginIssueCode.INVALID_SCHEMA, "快捷选择标签不能为空")
                        }
                        checkText(node.label, "快捷选择标签", PluginSchemaLimits.MAX_PAGE_TITLE_LENGTH)
                        if (node.options.isEmpty() || node.options.size > 20) {
                            report(
                                PluginIssueCode.INVALID_SCHEMA,
                                "快捷选择选项数量必须在 1..20 之间",
                            )
                        }
                        val optionValues = mutableSetOf<String>()
                        node.options.forEach { option ->
                            if (option.label.isBlank() || option.value.isBlank()) {
                                report(PluginIssueCode.INVALID_SCHEMA, "快捷选择选项不能为空")
                            }
                            checkText(option.label, "快捷选择选项文案", 40)
                            checkText(option.value, "快捷选择选项值", 64)
                            if (option.value.isNotBlank() && !optionValues.add(option.value)) {
                                report(
                                    PluginIssueCode.INVALID_SCHEMA,
                                    "快捷选择选项值重复：${option.value}",
                                )
                            }
                        }
                        node.defaultValue?.let { defaultValue ->
                            if (defaultValue !in optionValues) {
                                report(
                                    PluginIssueCode.INVALID_SCHEMA,
                                    "快捷选择默认值不在选项中：$defaultValue",
                                )
                            }
                        }
                        node.action?.let { validateAction(it) }
                    }

                    is PluginNode.Segmented -> {
                        if (!inputIdPattern.matches(node.id)) {
                            report(PluginIssueCode.INVALID_INPUT, "分段选择 id 不合法：${node.id}")
                        }
                        if (node.options.isEmpty() || node.options.size > 4) {
                            report(
                                PluginIssueCode.INVALID_SCHEMA,
                                "分段选择选项数量必须在 1..4 之间",
                            )
                        }
                        val optionValues = mutableSetOf<String>()
                        node.options.forEach { option ->
                            if (option.label.isBlank() || option.value.isBlank()) {
                                report(PluginIssueCode.INVALID_SCHEMA, "分段选择选项不能为空")
                            }
                            checkText(option.label, "分段选择选项文案", 40)
                            checkText(option.value, "分段选择选项值", 64)
                            if (option.value.isNotBlank() && !optionValues.add(option.value)) {
                                report(
                                    PluginIssueCode.INVALID_SCHEMA,
                                    "分段选择选项值重复：${option.value}",
                                )
                            }
                        }
                        node.defaultValue?.let { defaultValue ->
                            if (defaultValue !in optionValues) {
                                report(
                                    PluginIssueCode.INVALID_SCHEMA,
                                    "分段选择默认值不在选项中：$defaultValue",
                                )
                            }
                        }
                        node.action?.let { validateAction(it) }
                    }

                    is PluginNode.DatePicker -> {
                        if (!inputIdPattern.matches(node.id)) {
                            report(PluginIssueCode.INVALID_INPUT, "日期选择 id 不合法：${node.id}")
                        }
                        checkText(
                            node.placeholder,
                            "日期选择占位文案",
                            PluginSchemaLimits.MAX_BUTTON_LABEL_LENGTH,
                        )
                    }

                    is PluginNode.TimePicker -> {
                        if (!inputIdPattern.matches(node.id)) {
                            report(PluginIssueCode.INVALID_INPUT, "时间选择 id 不合法：${node.id}")
                        }
                        checkText(node.label, "时间选择标签", PluginSchemaLimits.MAX_PAGE_TITLE_LENGTH)
                        if (node.defaultValue.isNotBlank() && !timeValuePattern.matches(node.defaultValue)) {
                            report(
                                PluginIssueCode.INVALID_SCHEMA,
                                "时间选择默认值格式应为 HH:mm：${node.defaultValue}",
                            )
                        }
                        node.action?.let { validateAction(it) }
                    }

                    is PluginNode.IconGrid -> {
                        if (!dataSourcePattern.matches(node.sourceId)) {
                            report(
                                PluginIssueCode.INVALID_DATA_SOURCE,
                                "分类网格数据源 id 不合法：${node.sourceId}",
                            )
                        }
                        if (node.columns !in 2..6) {
                            report(PluginIssueCode.INVALID_SCHEMA, "分类网格列数必须在 2..6 之间")
                        }
                        if (!inputIdPattern.matches(node.selectedInputId)) {
                            report(
                                PluginIssueCode.INVALID_INPUT,
                                "分类网格选中字段 id 不合法：${node.selectedInputId}",
                            )
                        }
                        if (!inputIdPattern.matches(node.iconInputId)) {
                            report(
                                PluginIssueCode.INVALID_INPUT,
                                "分类网格图标字段 id 不合法：${node.iconInputId}",
                            )
                        }
                        if (node.maxItems < 0) {
                            report(PluginIssueCode.INVALID_SCHEMA, "分类网格展示数量不能为负数")
                        }
                        if (node.collapsedRows !in 0..20) {
                            report(PluginIssueCode.INVALID_SCHEMA, "分类网格折叠行数必须在 0..20 之间")
                        }
                        if (node.manageLabel.isBlank()) {
                            report(PluginIssueCode.INVALID_SCHEMA, "分类网格管理入口文案不能为空")
                        }
                        checkText(
                            node.manageLabel,
                            "分类网格管理入口文案",
                            PluginSchemaLimits.MAX_BUTTON_LABEL_LENGTH,
                        )
                        checkText(
                            node.emptyTitle,
                            "分类网格空态标题",
                            PluginSchemaLimits.MAX_TEXT_LENGTH,
                        )
                        checkText(
                            node.emptyMessage,
                            "分类网格空态说明",
                            PluginSchemaLimits.MAX_TEXT_LENGTH,
                        )
                        node.manageAction?.let { validateAction(it) }
                    }

                    is PluginNode.Selector -> {
                        if (!inputIdPattern.matches(node.id)) {
                            report(PluginIssueCode.INVALID_INPUT, "选择器 id 不合法：${node.id}")
                        }
                        if (!inputIds.add(node.id)) {
                            report(PluginIssueCode.DUPLICATE_INPUT_ID, "输入 id 重复：${node.id}")
                        }
                        if (inputIds.size > PluginSchemaLimits.MAX_INPUTS_PER_PAGE) {
                            report(
                                PluginIssueCode.INVALID_INPUT,
                                "输入数量超过上限 ${PluginSchemaLimits.MAX_INPUTS_PER_PAGE}",
                            )
                        }
                        if (node.icon !in PluginSelectorIcons.ALL) {
                            report(
                                PluginIssueCode.INVALID_SCHEMA,
                                "不支持的选择器图标：${node.icon}",
                            )
                        }
                        node.label?.let {
                            checkText(it, "选择器标签", PluginSchemaLimits.MAX_PAGE_TITLE_LENGTH)
                        }
                        if (node.options.isEmpty() || node.options.size > 20) {
                            report(
                                PluginIssueCode.INVALID_SCHEMA,
                                "选择器选项数量必须在 1..20 之间",
                            )
                        }
                        val optionValues = mutableSetOf<String>()
                        node.options.forEach { option ->
                            if (option.label.isBlank() || option.value.isBlank()) {
                                report(PluginIssueCode.INVALID_SCHEMA, "选择器选项不能为空")
                            }
                            checkText(option.label, "选择器选项文案", 40)
                            checkText(option.value, "选择器选项值", 64)
                            if (option.value.isNotBlank() && !optionValues.add(option.value)) {
                                report(
                                    PluginIssueCode.INVALID_SCHEMA,
                                    "选择器选项值重复：${option.value}",
                                )
                            }
                        }
                        node.defaultValue?.let { defaultValue ->
                            if (defaultValue !in optionValues) {
                                report(
                                    PluginIssueCode.INVALID_SCHEMA,
                                    "选择器默认值不在选项中：$defaultValue",
                                )
                            }
                        }
                        node.action?.let { validateAction(it) }
                    }

                    is PluginNode.PeriodNav -> {
                        if (!dataSourcePattern.matches(node.sourceId)) {
                            report(
                                PluginIssueCode.INVALID_DATA_SOURCE,
                                "周期导航数据源 id 不合法：${node.sourceId}",
                            )
                        }
                        if (!inputIdPattern.matches(node.anchorId)) {
                            report(
                                PluginIssueCode.INVALID_INPUT,
                                "周期导航锚点 id 不合法：${node.anchorId}",
                            )
                        }
                        if (node.resetLabel.isBlank()) {
                            report(PluginIssueCode.INVALID_SCHEMA, "周期导航重置文案不能为空")
                        }
                        checkText(node.resetLabel, "周期导航重置文案", 40)
                        validateAction(node.shiftAction)
                    }

                    is PluginNode.BarChart -> {
                        if (!dataSourcePattern.matches(node.sourceId)) {
                            report(
                                PluginIssueCode.INVALID_DATA_SOURCE,
                                "柱状图数据源 id 不合法：${node.sourceId}",
                            )
                        }
                        if (node.title.isBlank()) {
                            report(PluginIssueCode.INVALID_SCHEMA, "柱状图标题不能为空")
                        }
                        checkText(node.title, "柱状图标题", PluginSchemaLimits.MAX_PAGE_TITLE_LENGTH)
                        node.action?.let { validateAction(it) }
                    }

                    is PluginNode.DonutChart -> {
                        if (!dataSourcePattern.matches(node.sourceId)) {
                            report(
                                PluginIssueCode.INVALID_DATA_SOURCE,
                                "环图数据源 id 不合法：${node.sourceId}",
                            )
                        }
                        if (node.title.isBlank()) {
                            report(PluginIssueCode.INVALID_SCHEMA, "环图标题不能为空")
                        }
                        checkText(node.title, "环图标题", PluginSchemaLimits.MAX_PAGE_TITLE_LENGTH)
                    }

                    is PluginNode.GeoMap -> {
                        if (!dataSourcePattern.matches(node.sourceId)) {
                            report(
                                PluginIssueCode.INVALID_DATA_SOURCE,
                                "地图数据源 id 不合法：${node.sourceId}",
                            )
                        }
                        if (node.height !in 240..720) {
                            report(
                                PluginIssueCode.INVALID_SCHEMA,
                                "地图高度必须在 240..720 之间",
                            )
                        }
                        node.action?.let { validateAction(it) }
                    }

                    is PluginNode.Calendar -> {
                        if (!dataSourcePattern.matches(node.sourceId)) {
                            report(
                                PluginIssueCode.INVALID_DATA_SOURCE,
                                "月历数据源 id 不合法：${node.sourceId}",
                            )
                        }
                        checkText(node.title, "月历标题", PluginSchemaLimits.MAX_PAGE_TITLE_LENGTH)
                        node.dayAction?.let { validateAction(it) }
                    }

                    is PluginNode.MotionBoard -> {
                        requireV2("motionBoard 节点")
                        if (!dataSourcePattern.matches(node.sourceId)) {
                            report(
                                PluginIssueCode.INVALID_DATA_SOURCE,
                                "动效舞台数据源 id 不合法：${node.sourceId}",
                            )
                        }
                        val maxSide = PluginDataLimits.MAX_MOTION_BOARD_SIDE
                        if (node.rows !in 1..maxSide) {
                            report(
                                PluginIssueCode.INVALID_SCHEMA,
                                "动效舞台 rows 必须在 1..$maxSide 之间",
                            )
                        }
                        if (node.cols !in 1..maxSide) {
                            report(
                                PluginIssueCode.INVALID_SCHEMA,
                                "动效舞台 cols 必须在 1..$maxSide 之间",
                            )
                        }
                        if (node.gapDp !in 0..24) {
                            report(PluginIssueCode.INVALID_SCHEMA, "动效舞台 gapDp 必须在 0..24 之间")
                        }
                        node.aspectRatio?.let { ratio ->
                            if (!ratio.isFinite() || ratio !in 0.4f..2.5f) {
                                report(
                                    PluginIssueCode.INVALID_SCHEMA,
                                    "动效舞台 aspectRatio 必须在 0.4..2.5 之间",
                                )
                            }
                        }
                        node.swipeUpAction?.let { validateAction(it) }
                        node.swipeDownAction?.let { validateAction(it) }
                        node.swipeLeftAction?.let { validateAction(it) }
                        node.swipeRightAction?.let { validateAction(it) }
                        node.itemAction?.let { validateAction(it) }
                        node.cellAction?.let { validateAction(it) }
                        node.dropAction?.let { validateAction(it) }
                    }

                    is PluginNode.QrCode -> {
                        requireV2("qrCode 节点")
                        if (!dataSourcePattern.matches(node.sourceId)) {
                            report(
                                PluginIssueCode.INVALID_DATA_SOURCE,
                                "二维码数据源 id 不合法：${node.sourceId}",
                            )
                        }
                        if (node.sizeDp !in 96..320) {
                            report(
                                PluginIssueCode.INVALID_SCHEMA,
                                "二维码尺寸 sizeDp 必须在 96..320 之间",
                            )
                        }
                    }

                    is PluginNode.ActionButton -> {
                        if (!dataSourcePattern.matches(node.sourceId)) {
                            report(
                                PluginIssueCode.INVALID_DATA_SOURCE,
                                "行动按钮数据源 id 不合法：${node.sourceId}",
                            )
                        }
                        checkText(
                            node.fallbackLabel,
                            "行动按钮兜底文案",
                            PluginSchemaLimits.MAX_BUTTON_LABEL_LENGTH,
                        )
                    }

                    is PluginNode.Rating -> {
                        if (!inputIdPattern.matches(node.id)) {
                            report(PluginIssueCode.INVALID_INPUT, "评分控件 id 不合法：${node.id}")
                        }
                        if (!inputIds.add(node.id)) {
                            report(PluginIssueCode.DUPLICATE_INPUT_ID, "输入 id 重复：${node.id}")
                        }
                        if (inputIds.size > PluginSchemaLimits.MAX_INPUTS_PER_PAGE) {
                            report(
                                PluginIssueCode.INVALID_INPUT,
                                "输入数量超过上限 ${PluginSchemaLimits.MAX_INPUTS_PER_PAGE}",
                            )
                        }
                        if (node.max !in 3..5) {
                            report(PluginIssueCode.INVALID_SCHEMA, "评分星数必须在 3..5 之间")
                        }
                        checkText(node.label, "评分标签", PluginSchemaLimits.MAX_PAGE_TITLE_LENGTH)
                        node.defaultValue?.let { defaultValue ->
                            val value = defaultValue.toIntOrNull()
                            if (value == null || value !in 0..node.max) {
                                report(
                                    PluginIssueCode.INVALID_INPUT,
                                    "评分默认值必须位于 0..${node.max}",
                                )
                            }
                        }
                    }

                    is PluginNode.Input -> {
                        if (!inputIdPattern.matches(node.id)) {
                            report(PluginIssueCode.INVALID_INPUT, "输入框 id 不合法：${node.id}")
                        }
                        if (!inputIds.add(node.id)) {
                            report(PluginIssueCode.DUPLICATE_INPUT_ID, "输入框 id 重复：${node.id}")
                        }
                        if (inputIds.size > PluginSchemaLimits.MAX_INPUTS_PER_PAGE) {
                            report(
                                PluginIssueCode.INVALID_INPUT,
                                "输入框数量超过上限 ${PluginSchemaLimits.MAX_INPUTS_PER_PAGE}",
                            )
                        }
                        if (node.label.isBlank()) {
                            report(PluginIssueCode.INVALID_INPUT, "输入框 ${node.id} 缺少标签")
                        }
                        checkText(node.label, "输入框标签", PluginSchemaLimits.MAX_PAGE_TITLE_LENGTH)
                        checkText(node.placeholder, "输入框占位符", PluginSchemaLimits.MAX_TEXT_LENGTH)
                        node.action?.let { validateAction(it) }
                        node.validation?.let { validation ->
                            requireV2("input.validation")
                            validateInputValidation(validation)
                        }
                    }

                    is PluginNode.Empty -> {
                        if (node.title.isBlank()) {
                            report(PluginIssueCode.INVALID_SCHEMA, "空态标题不能为空")
                        }
                        checkText(node.title, "空态标题", PluginSchemaLimits.MAX_TEXT_LENGTH)
                        checkText(node.message, "空态说明", PluginSchemaLimits.MAX_TEXT_LENGTH)
                    }

                    is PluginNode.Loading -> checkText(
                        node.text,
                        "加载态文本",
                        PluginSchemaLimits.MAX_TEXT_LENGTH,
                    )

                    is PluginNode.Unknown -> Unit

                    is PluginNode.When -> {
                        requireV2("when 节点")
                        validateCondition(node.condition, depth = 1)
                        if (node.children.isEmpty()) {
                            report(PluginIssueCode.INVALID_SCHEMA, "when 节点至少需要一个子节点")
                        }
                        walk(node.children, depth + 1)
                    }

                    is PluginNode.Pane -> {
                        requireV2("pane 节点")
                        if (node.primary.isEmpty() && node.secondary.isEmpty()) {
                            report(PluginIssueCode.INVALID_SCHEMA, "pane 节点至少需要一栏内容")
                        }
                        if (node.primaryWeight !in 0.2f..0.8f) {
                            report(PluginIssueCode.INVALID_SCHEMA, "pane 主栏占比必须在 0.2..0.8 之间")
                        }
                        walk(node.primary, depth + 1)
                        walk(node.secondary, depth + 1)
                    }

                    is PluginNode.CardList -> {
                        requireV2("cardList 节点")
                        if (!dataSourcePattern.matches(node.sourceId)) {
                            report(
                                PluginIssueCode.INVALID_DATA_SOURCE,
                                "卡片数据源 id 不合法：${node.sourceId}",
                            )
                        }
                        if (node.columns !in 1..PluginSchemaLimits.MAX_CARD_COLUMNS) {
                            report(
                                PluginIssueCode.INVALID_SCHEMA,
                                "卡片列数必须在 1..${PluginSchemaLimits.MAX_CARD_COLUMNS} 之间",
                            )
                        }
                        if (node.emptyTitle.isBlank()) {
                            report(PluginIssueCode.INVALID_SCHEMA, "卡片列表空态标题不能为空")
                        }
                        checkText(node.emptyTitle, "卡片列表空态标题", PluginSchemaLimits.MAX_TEXT_LENGTH)
                        checkText(node.emptyMessage, "卡片列表空态说明", PluginSchemaLimits.MAX_TEXT_LENGTH)
                        if ((node.emptyActionLabel == null) != (node.emptyAction == null)) {
                            report(
                                PluginIssueCode.INVALID_SCHEMA,
                                "卡片列表空态按钮文案与动作必须同时提供",
                            )
                        }
                        node.emptyActionLabel?.let {
                            checkText(it, "卡片列表空态按钮文案", PluginSchemaLimits.MAX_BUTTON_LABEL_LENGTH)
                        }
                        node.emptyAction?.let { validateAction(it) }
                        if (node.collapsedCount < 0) {
                            report(PluginIssueCode.INVALID_SCHEMA, "卡片列表折叠条数不能为负数")
                        }
                        node.loadMoreAction?.let {
                            requireV2("cardList.loadMoreAction")
                            validateAction(it)
                        }
                        checkText(
                            node.loadMoreLabel,
                            "卡片列表加载更多文案",
                            PluginSchemaLimits.MAX_BUTTON_LABEL_LENGTH,
                        )
                    }

                    is PluginNode.Switch -> {
                        requireV2("switch 节点")
                        validateFieldId(node.id, "开关")
                        if (node.label.isBlank()) {
                            report(PluginIssueCode.INVALID_INPUT, "开关 ${node.id} 缺少标签")
                        }
                        checkText(node.label, "开关标签", PluginSchemaLimits.MAX_PAGE_TITLE_LENGTH)
                        node.action?.let { validateAction(it) }
                    }

                    is PluginNode.Slider -> {
                        requireV2("slider 节点")
                        validateFieldId(node.id, "滑块")
                        if (node.label.isBlank()) {
                            report(PluginIssueCode.INVALID_INPUT, "滑块 ${node.id} 缺少标签")
                        }
                        checkText(node.label, "滑块标签", PluginSchemaLimits.MAX_PAGE_TITLE_LENGTH)
                        checkText(node.unit, "滑块单位", 16)
                        if (node.max <= node.min) {
                            report(PluginIssueCode.INVALID_SCHEMA, "滑块 max 必须大于 min")
                        }
                        if (node.step <= 0f) {
                            report(PluginIssueCode.INVALID_SCHEMA, "滑块 step 必须大于 0")
                        }
                        node.defaultValue?.let {
                            if (it < node.min || it > node.max) {
                                report(
                                    PluginIssueCode.INVALID_INPUT,
                                    "滑块默认值必须位于 ${node.min}..${node.max}",
                                )
                            }
                        }
                        node.action?.let { validateAction(it) }
                    }

                    is PluginNode.Divider -> requireV2("divider 节点")

                    is PluginNode.Banner -> {
                        requireV2("banner 节点")
                        if (node.title.isBlank()) {
                            report(PluginIssueCode.INVALID_SCHEMA, "横幅标题不能为空")
                        }
                        checkText(node.title, "横幅标题", PluginSchemaLimits.MAX_PAGE_TITLE_LENGTH)
                        checkText(node.message, "横幅说明", PluginSchemaLimits.MAX_TEXT_LENGTH)
                        if ((node.actionLabel == null) != (node.action == null)) {
                            report(PluginIssueCode.INVALID_SCHEMA, "横幅按钮文案与动作必须同时提供")
                        }
                        node.actionLabel?.let {
                            checkText(it, "横幅按钮文案", PluginSchemaLimits.MAX_BUTTON_LABEL_LENGTH)
                        }
                        node.action?.let { validateAction(it) }
                    }

                    is PluginNode.KeyValue -> {
                        requireV2("keyValue 节点")
                        if (node.items.isEmpty()) {
                            report(PluginIssueCode.INVALID_SCHEMA, "键值列表至少需要一项")
                        }
                        if (node.items.size > PluginSchemaLimits.MAX_KEY_VALUE_ITEMS) {
                            report(
                                PluginIssueCode.TOO_MANY_LIST_ITEMS,
                                "键值项 ${node.items.size} 超过上限 ${PluginSchemaLimits.MAX_KEY_VALUE_ITEMS}",
                            )
                        }
                        node.items.forEach { item ->
                            if (item.label.isBlank()) {
                                report(PluginIssueCode.INVALID_SCHEMA, "键值项标签不能为空")
                            }
                            checkText(item.label, "键值项标签", PluginSchemaLimits.MAX_LIST_ITEM_TEXT_LENGTH)
                            checkText(item.value, "键值项值", PluginSchemaLimits.MAX_LIST_ITEM_TEXT_LENGTH)
                        }
                    }

                    is PluginNode.Progress -> {
                        requireV2("progress 节点")
                        if (node.value !in 0f..1f) {
                            report(PluginIssueCode.INVALID_SCHEMA, "进度条 value 必须在 0..1 之间")
                        }
                        checkText(node.label, "进度条标签", PluginSchemaLimits.MAX_PAGE_TITLE_LENGTH)
                        checkText(node.valueLabel, "进度条数值文案", 40)
                    }

                    is PluginNode.Tabs -> {
                        requireV2("tabs 节点")
                        validateFieldId(node.id, "标签页")
                        if (node.options.size < 2 || node.options.size > PluginSchemaLimits.MAX_TABS) {
                            report(
                                PluginIssueCode.INVALID_SCHEMA,
                                "标签页选项数量必须在 2..${PluginSchemaLimits.MAX_TABS} 之间",
                            )
                        }
                        val optionValues = mutableSetOf<String>()
                        node.options.forEach { option ->
                            if (option.label.isBlank() || option.value.isBlank()) {
                                report(PluginIssueCode.INVALID_SCHEMA, "标签页选项不能为空")
                            }
                            checkText(option.label, "标签页选项文案", 40)
                            checkText(option.value, "标签页选项值", 64)
                            if (option.value.isNotBlank() && !optionValues.add(option.value)) {
                                report(PluginIssueCode.INVALID_SCHEMA, "标签页选项值重复：${option.value}")
                            }
                        }
                        node.defaultValue?.let { defaultValue ->
                            if (defaultValue !in optionValues) {
                                report(
                                    PluginIssueCode.INVALID_SCHEMA,
                                    "标签页默认值不在选项中：$defaultValue",
                                )
                            }
                        }
                        node.action?.let { validateAction(it) }
                    }

                    is PluginNode.BookReader -> {
                        requireV2("bookReader 节点")
                        if (!dataSourcePattern.matches(node.sourceId)) {
                            report(
                                PluginIssueCode.INVALID_DATA_SOURCE,
                                "翻书阅读器数据源 id 不合法：${node.sourceId}",
                            )
                        }
                        if (!node.aspectRatio.isFinite() || node.aspectRatio !in 0.45f..1.6f) {
                            report(
                                PluginIssueCode.INVALID_SCHEMA,
                                "翻书阅读器宽高比必须在 0.45..1.6 之间",
                            )
                        }
                        if (node.emptyTitle.isBlank()) {
                            report(PluginIssueCode.INVALID_SCHEMA, "翻书阅读器空态标题不能为空")
                        }
                        checkText(node.emptyTitle, "翻书阅读器空态标题", PluginSchemaLimits.MAX_TEXT_LENGTH)
                        checkText(node.emptyMessage, "翻书阅读器空态说明", PluginSchemaLimits.MAX_TEXT_LENGTH)
                        if ((node.emptyActionLabel == null) != (node.emptyAction == null)) {
                            report(
                                PluginIssueCode.INVALID_SCHEMA,
                                "翻书阅读器空态按钮文案与动作必须同时提供",
                            )
                        }
                        node.emptyActionLabel?.let {
                            checkText(it, "翻书阅读器空态按钮文案", PluginSchemaLimits.MAX_BUTTON_LABEL_LENGTH)
                        }
                        node.emptyAction?.let { validateAction(it) }
                        node.flipAction?.let { validateAction(it) }
                    }

                    is PluginNode.WebStage -> {
                        requireV2("webStage 节点")
                        if (!PluginPathRules.isSafeAssetPath(node.entryAsset) ||
                            !node.entryAsset.endsWith(".html")
                        ) {
                            report(
                                PluginIssueCode.INVALID_SCHEMA,
                                "webStage 入口文件必须为安全相对路径且以 .html 结尾：${node.entryAsset}",
                            )
                        }
                        node.sourceId?.let { src ->
                            if (!dataSourcePattern.matches(src)) {
                                report(
                                    PluginIssueCode.INVALID_DATA_SOURCE,
                                    "webStage 数据源 id 不合法：$src",
                                )
                            }
                        }
                        node.aspectRatio?.let { ratio ->
                            if (!ratio.isFinite() || ratio !in 0.4f..2.5f) {
                                report(
                                    PluginIssueCode.INVALID_SCHEMA,
                                    "webStage 宽高比必须在 0.4..2.5 之间",
                                )
                            }
                        }
                        node.backgroundColor?.let { hex ->
                            if (!WEB_HEX_COLOR_PATTERN.matches(hex)) {
                                report(
                                    PluginIssueCode.INVALID_SCHEMA,
                                    "webStage 背景色必须为 #RRGGBB 或 #AARRGGBB 格式：$hex",
                                )
                            }
                        }
                    }
                }
            }
        }

        private fun validateFieldId(id: String, what: String) {
            if (!inputIdPattern.matches(id)) {
                report(PluginIssueCode.INVALID_INPUT, "$what id 不合法：$id")
            }
            if (!inputIds.add(id)) {
                report(PluginIssueCode.DUPLICATE_INPUT_ID, "输入 id 重复：$id")
            }
            if (inputIds.size > PluginSchemaLimits.MAX_INPUTS_PER_PAGE) {
                report(
                    PluginIssueCode.INVALID_INPUT,
                    "输入数量超过上限 ${PluginSchemaLimits.MAX_INPUTS_PER_PAGE}",
                )
            }
        }

        private fun validateCondition(condition: PluginCondition, depth: Int) {
            if (depth > PluginSchemaLimits.MAX_CONDITION_DEPTH) {
                report(
                    PluginIssueCode.NODE_TOO_DEEP,
                    "条件表达式嵌套深度超过上限 ${PluginSchemaLimits.MAX_CONDITION_DEPTH}",
                )
                return
            }
            val referenced = condition.referencedInputIds()
            if (referenced.size > PluginSchemaLimits.MAX_CONDITION_INPUTS) {
                report(
                    PluginIssueCode.INVALID_SCHEMA,
                    "条件引用的输入数量 ${referenced.size} 超过上限 " +
                        PluginSchemaLimits.MAX_CONDITION_INPUTS,
                )
            }
            referenced.forEach { id ->
                if (id !in declaredFieldIds) {
                    report(
                        PluginIssueCode.INVALID_INPUT,
                        "条件引用了页面未声明的输入：$id",
                    )
                }
            }
            when (condition) {
                is PluginCondition.All -> {
                    if (condition.conditions.isEmpty()) {
                        report(PluginIssueCode.INVALID_SCHEMA, "all 条件至少需要一个子条件")
                    }
                    condition.conditions.forEach { validateCondition(it, depth + 1) }
                }

                is PluginCondition.Any -> {
                    if (condition.conditions.isEmpty()) {
                        report(PluginIssueCode.INVALID_SCHEMA, "any 条件至少需要一个子条件")
                    }
                    condition.conditions.forEach { validateCondition(it, depth + 1) }
                }

                is PluginCondition.In -> {
                    if (condition.values.isEmpty()) {
                        report(PluginIssueCode.INVALID_SCHEMA, "in 条件至少需要一个候选值")
                    }
                    if (condition.values.size > 20) {
                        report(PluginIssueCode.INVALID_SCHEMA, "in 条件候选值最多 20 个")
                    }
                }

                is PluginCondition.Equals,
                is PluginCondition.NotEquals,
                is PluginCondition.NotEmpty,
                is PluginCondition.Empty,
                -> Unit
            }
        }

        private fun validateInputValidation(validation: PluginInputValidation) {
            validation.min?.let { min ->
                validation.max?.let { max ->
                    if (max < min) {
                        report(PluginIssueCode.INVALID_INPUT, "validation.max 不能小于 validation.min")
                    }
                }
            }
            validation.minLength?.let { if (it < 0) report(PluginIssueCode.INVALID_INPUT, "minLength 不能为负数") }
            validation.maxLength?.let { maxLength ->
                if (maxLength < 0) {
                    report(PluginIssueCode.INVALID_INPUT, "maxLength 不能为负数")
                }
                validation.minLength?.let { minLength ->
                    if (maxLength < minLength) {
                        report(PluginIssueCode.INVALID_INPUT, "maxLength 不能小于 minLength")
                    }
                }
            }
            validation.pattern?.let { pattern ->
                if (pattern.length > PluginSchemaLimits.MAX_PATTERN_LENGTH) {
                    report(
                        PluginIssueCode.INVALID_INPUT,
                        "validation.pattern 长度超过上限 ${PluginSchemaLimits.MAX_PATTERN_LENGTH}",
                    )
                }
                if (runCatching { Regex(pattern) }.isFailure) {
                    report(PluginIssueCode.INVALID_INPUT, "validation.pattern 不是合法正则：$pattern")
                }
                PluginPatternSafety.rejectionReason(pattern)?.let { reason ->
                    report(PluginIssueCode.INVALID_INPUT, "validation.pattern 不安全：$reason")
                }
            }
            checkText(validation.message, "校验提示文案", PluginSchemaLimits.MAX_TEXT_LENGTH)
        }

        private fun validateAction(action: PluginAction) {
            when (action) {
                is PluginAction.Host -> {
                    if (action.actionId.isBlank() ||
                        action.actionId.length > PluginSchemaLimits.MAX_ACTION_ID_LENGTH ||
                        !actionIdPattern.matches(action.actionId)
                    ) {
                        report(PluginIssueCode.INVALID_ACTION, "actionId 不合法：${action.actionId}")
                    }
                    validateParams(action.params)
                    validateConfirm(action.confirm)
                }

                is PluginAction.Navigate -> {
                    if (action.pageId !in availablePageIds) {
                        report(
                            PluginIssueCode.UNKNOWN_NAVIGATION_TARGET,
                            "导航目标页面不存在：${action.pageId}",
                        )
                    }
                    validateParams(action.params)
                    validateConfirm(action.confirm)
                }
            }
        }

        private fun validateParams(params: Map<String, String>) {
            if (params.size > PluginSchemaLimits.MAX_ACTION_PARAMS) {
                report(
                    PluginIssueCode.INVALID_ACTION,
                    "动作参数 ${params.size} 个，超过上限 ${PluginSchemaLimits.MAX_ACTION_PARAMS}",
                )
            }
            params.forEach { (key, value) ->
                if (!paramKeyPattern.matches(key)) {
                    report(PluginIssueCode.INVALID_ACTION, "动作参数名不合法：$key")
                }
                checkText(value, "动作参数 $key", PluginSchemaLimits.MAX_TEXT_LENGTH)
            }
        }

        private fun validateConfirm(confirm: PluginConfirmDialog?) {
            if (confirm == null) return
            if (confirm.title.isBlank()) {
                report(PluginIssueCode.INVALID_ACTION, "确认对话框标题不能为空")
            }
            checkText(confirm.title, "确认对话框标题", PluginSchemaLimits.MAX_PAGE_TITLE_LENGTH)
            checkText(
                confirm.message,
                "确认对话框内容",
                PluginSchemaLimits.MAX_CONFIRM_MESSAGE_LENGTH,
            )
            checkText(
                confirm.confirmLabel,
                "确认按钮文案",
                PluginSchemaLimits.MAX_BUTTON_LABEL_LENGTH,
            )
            checkText(
                confirm.cancelLabel,
                "取消按钮文案",
                PluginSchemaLimits.MAX_BUTTON_LABEL_LENGTH,
            )
        }

        fun checkText(value: String, field: String, maxLength: Int) {
            if (value.length > maxLength) {
                report(
                    PluginIssueCode.STRING_TOO_LONG,
                    "$field 长度 ${value.length} 超过上限 $maxLength",
                )
            }
        }

        private fun report(code: PluginIssueCode, message: String) {
            issues += PluginIssue(code, message)
        }
    }
}
