package com.lifehub.pluginapi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.system.measureTimeMillis

class PluginPageSchemaTest {

    @Test
    fun parsesAllV1NodeTypes() {
        val json = pageJson(
            nodes = """
                [
                  {"type":"title","text":"标题","level":1},
                  {"type":"text","text":"正文"},
                  {"type":"section","title":"分组","children":[
                    {"type":"input","id":"name","label":"名字","kind":"text"},
                    {"type":"input","id":"amount","label":"金额","kind":"money"},
                    {"type":"input","id":"date","label":"日期","kind":"date"}
                  ]},
                  {"type":"button","label":"提交","action":{"type":"host","actionId":"com.example.submit","confirm":{"title":"确认","message":"确定提交？"}}},
                  {"type":"button","label":"跳转","emphasis":"secondary","action":{"type":"navigate","pageId":"about","params":{"from":"home"}}},
                  {"type":"list","items":[{"title":"条目","subtitle":"说明","trailing":"1"}]},
                  {"type":"recordList","sourceId":"records","emptyTitle":"暂无记录"},
                  {"type":"metrics","sourceId":"records"},
                  {"type":"dateStrip","id":"filterDate","days":14,"action":{"type":"host","actionId":"com.example.filter"}},
                  {"type":"dateWheel","id":"deadline","label":"截止日期"},
                  {"type":"emojiPicker","id":"icon","label":"图标","options":["📝","🎯"],"defaultValue":"📝"},
                  {"type":"chips","id":"direction","label":"方向","options":[{"label":"支出","value":"支出"},{"label":"收入","value":"收入"}],"defaultValue":"支出"},
                  {"type":"rating","id":"rating","label":"地区评分","max":5,"defaultValue":"0"},
                  {"type":"periodNav","sourceId":"records","shiftAction":{"type":"host","actionId":"com.example.shift"}},
                  {"type":"barChart","sourceId":"records","title":"趋势"},
                  {"type":"donutChart","sourceId":"records","title":"分类"},
                  {"type":"geoMap","sourceId":"records","height":480,"action":{"type":"navigate","pageId":"about"}},
                  {"type":"empty","title":"空","message":"没有数据"},
                  {"type":"loading","text":"加载中"}
                ]
            """.trimIndent(),
        )

        val document = PluginPageParser.parse(json).getOrThrow()
        val issues = PluginPageValidator.validate(
            document = document,
            expectedPageId = "home",
            availablePageIds = setOf("home", "about"),
        )

        assertEquals(19, document.nodes.size)
        assertTrue(issues.toString(), issues.isEmpty())
    }

    @Test
    fun acceptsValidTopBarActions() {
        val issues = validate(
            pageJson(
                topBarActions = """
                    [{"icon":"add","contentDescription":"新建","action":{"type":"navigate","pageId":"about"}}]
                """.trimIndent(),
            ),
        )

        assertTrue(issues.toString(), issues.isEmpty())
    }

    @Test
    fun acceptsFiveTopBarActionsIncludingAdd() {
        val actions = listOf(
            """{"icon":"search","contentDescription":"搜索","action":{"type":"navigate","pageId":"about"}}""",
            """{"icon":"chart","contentDescription":"统计","action":{"type":"navigate","pageId":"about"}}""",
            """{"icon":"savings","contentDescription":"存钱罐","action":{"type":"navigate","pageId":"about"}}""",
            """{"icon":"loans","contentDescription":"特殊账单","action":{"type":"navigate","pageId":"about"}}""",
            """{"icon":"settings","contentDescription":"设置","action":{"type":"navigate","pageId":"about"}}""",
            """{"icon":"add","contentDescription":"新建","action":{"type":"navigate","pageId":"about"}}""",
        ).joinToString(",")
        val issues = validate(pageJson(topBarActions = "[$actions]"))

        assertTrue(issues.toString(), issues.isEmpty())
    }

    @Test
    fun rejectsMoreThanSixTopBarActions() {
        val action = """{"icon":"search","contentDescription":"搜索","action":{"type":"navigate","pageId":"about"}}"""
        val issues = validate(pageJson(topBarActions = "[${List(7) { action }.joinToString(",")}]"))

        assertTrue(issues.any { it.code == PluginIssueCode.INVALID_SCHEMA })
    }

    @Test
    fun parsesHelpTextOnCommonNodes() {
        val nodes = """[
            {"type":"section","title":"说明","help":"分区说明","children":[]},
            {"type":"title","text":"标题","help":"标题说明"},
            {"type":"input","id":"name","label":"名称","help":"输入说明"},
            {"type":"switch","id":"flag","label":"开关","help":"开关说明"},
            {"type":"chips","id":"choice","label":"选项","options":[{"label":"甲","value":"a"}],"help":"选项说明"},
            {"type":"dateWheel","id":"date","label":"日期","help":"日期说明"},
            {"type":"timePicker","id":"time","label":"时间","help":"时间说明"}
        ]"""
        val document = PluginPageParser.parse(pageJson(nodes = nodes)).getOrThrow()

        assertEquals("分区说明", (document.nodes[0] as PluginNode.Section).help)
        assertEquals("标题说明", (document.nodes[1] as PluginNode.Title).help)
        assertEquals("输入说明", (document.nodes[2] as PluginNode.Input).help)
        assertEquals("开关说明", (document.nodes[3] as PluginNode.Switch).help)
        assertEquals("选项说明", (document.nodes[4] as PluginNode.Chips).help)
        assertEquals("日期说明", (document.nodes[5] as PluginNode.DateWheel).help)
        assertEquals("时间说明", (document.nodes[6] as PluginNode.TimePicker).help)
    }

    @Test
    fun parsesBarChartStyleToggleOption() {
        val document = PluginPageParser.parse(
            pageJson(
                nodes = """[{"type":"barChart","sourceId":"records","title":"趋势","showStyleToggle":true}]""",
            ),
        ).getOrThrow()
        val chart = document.nodes.single() as PluginNode.BarChart
        assertTrue(chart.showStyleToggle)
    }

    @Test
    fun rejectsUnknownTopBarIcon() {
        val issues = validate(
            pageJson(
                topBarActions = """
                    [{"icon":"share","contentDescription":"分享","action":{"type":"navigate","pageId":"about"}}]
                """.trimIndent(),
            ),
        )

        assertTrue(issues.any { it.code == PluginIssueCode.INVALID_SCHEMA })
    }

    @Test
    fun rejectsInvalidDataSourceId() {
        val issues = validate(
            pageJson(nodes = """[{"type":"recordList","sourceId":"Bad Source"}]"""),
        )

        assertTrue(issues.any { it.code == PluginIssueCode.INVALID_DATA_SOURCE })
    }

    @Test
    fun rejectsInvalidDateStripRange() {
        val issues = validate(
            pageJson(nodes = """[{"type":"dateStrip","id":"filterDate","days":0}]"""),
        )

        assertTrue(issues.any { it.code == PluginIssueCode.INVALID_SCHEMA })
    }

    @Test
    fun rejectsRatingStarCountOutsideRange() {
        val issues = validate(
            pageJson(nodes = """[{"type":"rating","id":"rating","max":2}]"""),
        )

        assertTrue(issues.any { it.code == PluginIssueCode.INVALID_SCHEMA })
    }

    @Test
    fun rejectsRatingDefaultOutsideRange() {
        val issues = validate(
            pageJson(nodes = """[{"type":"rating","id":"rating","max":5,"defaultValue":"6"}]"""),
        )

        assertTrue(issues.any { it.code == PluginIssueCode.INVALID_INPUT })
    }

    @Test
    fun rejectsGeoMapHeightOutsideRange() {
        val issues = validate(
            pageJson(nodes = """[{"type":"geoMap","sourceId":"map","height":100}]"""),
        )

        assertTrue(issues.any { it.code == PluginIssueCode.INVALID_SCHEMA })
    }

    @Test
    fun rejectsInvalidGeoMapDataSource() {
        val issues = validate(
            pageJson(nodes = """[{"type":"geoMap","sourceId":"Bad Map","height":480}]"""),
        )

        assertTrue(issues.any { it.code == PluginIssueCode.INVALID_DATA_SOURCE })
    }

    @Test
    fun rejectsChipsDefaultOutsideOptions() {
        val issues = validate(
            pageJson(
                nodes = """
                    [{"type":"chips","id":"direction","label":"方向",
                      "options":[{"label":"支出","value":"支出"}],
                      "defaultValue":"收入"}]
                """.trimIndent(),
            ),
        )

        assertTrue(issues.any { it.code == PluginIssueCode.INVALID_SCHEMA })
    }

    @Test
    fun rejectsUnsupportedSchemaVersion() {
        val issues = validate(pageJson(schemaVersion = 3))

        assertTrue(issues.any { it.code == PluginIssueCode.UNSUPPORTED_SCHEMA_VERSION })
    }

    @Test
    fun rejectsPageIdMismatch() {
        val issues = validate(pageJson(pageId = "other"), expectedPageId = "home")

        assertTrue(issues.any { it.code == PluginIssueCode.PAGE_ID_MISMATCH })
    }

    @Test
    fun downgradesUnknownTopLevelNode() {
        val result = PluginPageParser.parse(
            pageJson(nodes = """[{"type":"webview","url":"https://example.com"}]"""),
        )

        assertTrue(result.isSuccess)
        val document = result.getOrThrow()
        val unknown = document.nodes.single() as PluginNode.Unknown
        assertEquals("webview", unknown.type)
        assertTrue(PluginPageValidator.unknownNodeTypes(document).contains("webview"))
    }

    @Test
    fun downgradesUnknownNestedNodes() {
        val result = PluginPageParser.parse(
            pageJson(
                nodes = """
                    [
                      {"type":"section","title":"分组","children":[
                        {"type":"row","children":[
                          {"type":"futureButton","label":"未来按钮"},
                          {"type":"text","text":"仍然渲染"}
                        ]},
                        {"type":"when","condition":{"type":"notEmpty","inputId":"mode"},"children":[
                          {"type":"futureCard","title":"未来卡片"}
                        ]}
                      ]},
                      {"type":"pane","primary":[
                        {"type":"futureProgress","value":0.5}
                      ],"secondary":[
                        {"type":"text","text":"副栏"}
                      ]}
                    ]
                """.trimIndent(),
            ),
        )

        assertTrue(result.isSuccess)
        val document = result.getOrThrow()
        val section = document.nodes[0] as PluginNode.Section
        val row = section.children[0] as PluginNode.Row
        assertEquals("futureButton", (row.children[0] as PluginNode.Unknown).type)
        assertTrue(row.children[1] is PluginNode.Text)
        val whenNode = section.children[1] as PluginNode.When
        assertEquals("futureCard", (whenNode.children.single() as PluginNode.Unknown).type)
        val pane = document.nodes[1] as PluginNode.Pane
        assertEquals("futureProgress", (pane.primary.single() as PluginNode.Unknown).type)
        assertEquals(
            listOf("futureButton", "futureCard", "futureProgress"),
            PluginPageValidator.unknownNodeTypes(document),
        )
    }

    @Test
    fun acceptsV2NodesAndPrunesHiddenInputs() {
        val json = pageJson(
            schemaVersion = 2,
            nodes = """
                [
                  {
                    "type":"pane",
                    "primaryWeight":0.4,
                    "primary":[
                      {
                        "type":"when",
                        "condition":{"type":"equals","inputId":"mode","value":"advanced"},
                        "children":[{"type":"input","id":"advanced","label":"高级选项"}]
                      },
                      {
                        "type":"chips",
                        "id":"mode",
                        "label":"模式",
                        "options":[
                          {"label":"简单","value":"simple"},
                          {"label":"高级","value":"advanced"}
                        ],
                        "defaultValue":"simple"
                      }
                    ],
                    "secondary":[
                      {"type":"cardList","sourceId":"cards"},
                      {"type":"switch","id":"flag","label":"开关"},
                      {"type":"slider","id":"amount","label":"数量","min":0,"max":10,"defaultValue":5},
                      {
                        "type":"tabs",
                        "id":"tab",
                        "options":[{"label":"A","value":"a"},{"label":"B","value":"b"}],
                        "defaultValue":"a"
                      },
                      {"type":"banner","tone":"info","title":"提示"},
                      {"type":"keyValue","items":[{"label":"版本","value":"1"}]},
                      {"type":"progress","label":"进度","value":0.5}
                    ]
                  }
                ]
            """.trimIndent(),
        )

        val document = PluginPageParser.parse(json).getOrThrow()
        val issues = validate(json)
        assertTrue(issues.toString(), issues.isEmpty())
        assertEquals(
            listOf("advanced", "mode", "flag", "amount", "tab"),
            document.collectFieldIds(),
        )

        val simple = document.prunedNodes(mapOf("mode" to "simple"))
        val simplePane = simple.single() as PluginNode.Pane
        assertTrue(simplePane.primary.none { it is PluginNode.When })
        assertEquals(
            listOf("mode", "flag", "amount", "tab"),
            PluginPageFields.fieldIds(listOf(simplePane)),
        )

        val advanced = document.prunedNodes(mapOf("mode" to "advanced"))
        val advancedPane = advanced.single() as PluginNode.Pane
        assertEquals(
            listOf("advanced", "mode", "flag", "amount", "tab"),
            PluginPageFields.fieldIds(listOf(advancedPane)),
        )
    }

    @Test
    fun rejectsV2NodeInV1Document() {
        val issues = validate(
            pageJson(
                schemaVersion = 1,
                nodes = """[{"type":"switch","id":"flag","label":"开关"}]""",
            ),
        )

        assertTrue(issues.any { it.code == PluginIssueCode.INVALID_SCHEMA })
    }

    @Test
    fun rejectsConditionReferencingUnknownInput() {
        val issues = validate(
            pageJson(
                schemaVersion = 2,
                nodes = """
                    [{"type":"when","condition":{"type":"equals","inputId":"missing","value":"x"},
                      "children":[{"type":"text","text":"内容"}]}]
                """.trimIndent(),
            ),
        )

        assertTrue(issues.any { it.code == PluginIssueCode.INVALID_INPUT })
    }

    @Test
    fun rejectsTooManyNodes() {
        val nodes = List(PluginSchemaLimits.MAX_NODES_PER_PAGE + 1) {
            """{"type":"text","text":"x"}"""
        }.joinToString(",")

        val issues = validate(pageJson(nodes = "[$nodes]"))

        assertTrue(issues.any { it.code == PluginIssueCode.TOO_MANY_NODES })
    }

    @Test
    fun rejectsTooDeepNesting() {
        var node = """{"type":"text","text":"x"}"""
        repeat(PluginSchemaLimits.MAX_NODE_DEPTH + 1) {
            node = """{"type":"section","children":[$node]}"""
        }

        val issues = validate(pageJson(nodes = "[$node]"))

        assertTrue(issues.any { it.code == PluginIssueCode.NODE_TOO_DEEP })
    }

    @Test
    fun rejectsOverlongText() {
        val text = "a".repeat(PluginSchemaLimits.MAX_TEXT_LENGTH + 1)

        val issues = validate(pageJson(nodes = """[{"type":"text","text":"$text"}]"""))

        assertTrue(issues.any { it.code == PluginIssueCode.STRING_TOO_LONG })
    }

    @Test
    fun rejectsDuplicateInputIds() {
        val issues = validate(
            pageJson(
                nodes = """
                    [
                      {"type":"input","id":"name","label":"名字"},
                      {"type":"input","id":"name","label":"重复"}
                    ]
                """.trimIndent(),
            ),
        )

        assertTrue(issues.any { it.code == PluginIssueCode.DUPLICATE_INPUT_ID })
    }

    @Test
    fun rejectsInvalidInputId() {
        val issues = validate(
            pageJson(nodes = """[{"type":"input","id":"Bad Id","label":"名字"}]"""),
        )

        assertTrue(issues.any { it.code == PluginIssueCode.INVALID_INPUT })
    }

    @Test
    fun rejectsUnknownNavigationTarget() {
        val issues = validate(
            pageJson(
                nodes = """
                    [{"type":"button","label":"跳转","action":{"type":"navigate","pageId":"missing"}}]
                """.trimIndent(),
            ),
        )

        assertTrue(issues.any { it.code == PluginIssueCode.UNKNOWN_NAVIGATION_TARGET })
    }

    @Test
    fun rejectsInvalidActionId() {
        val issues = validate(
            pageJson(
                nodes = """
                    [{"type":"button","label":"提交","action":{"type":"host","actionId":"Bad Action"}}]
                """.trimIndent(),
            ),
        )

        assertTrue(issues.any { it.code == PluginIssueCode.INVALID_ACTION })
    }

    @Test
    fun rejectsTooManyListItems() {
        val items = List(PluginSchemaLimits.MAX_LIST_ITEMS + 1) {
            """{"title":"条目"}"""
        }.joinToString(",")

        val issues = validate(pageJson(nodes = """[{"type":"list","items":[$items]}]"""))

        assertTrue(issues.any { it.code == PluginIssueCode.TOO_MANY_LIST_ITEMS })
    }

    @Test
    fun pageContractIgnoresLayoutButChecksSemantics() {
        val v1 = PluginPageParser.parse(
            pageJson(
                nodes = """
                    [
                      {"type":"input","id":"name","label":"名字"},
                      {"type":"recordList","sourceId":"records","emptyAction":{"type":"navigate","pageId":"about"}},
                      {"type":"button","label":"保存","action":{"type":"host","actionId":"com.example.save"}}
                    ]
                """.trimIndent(),
            ),
        ).getOrThrow()
        val v2 = PluginPageParser.parse(
            pageJson(
                schemaVersion = 2,
                nodes = """
                    [{"type":"pane","primary":[
                       {"type":"input","id":"name","label":"名字"}
                     ],"secondary":[
                       {"type":"recordList","sourceId":"records","emptyAction":{"type":"navigate","pageId":"about"}},
                       {"type":"button","label":"保存","action":{"type":"host","actionId":"com.example.save"}}
                     ]}]
                """.trimIndent(),
            ),
        ).getOrThrow()

        assertEquals(PluginPageContract.of(v1), PluginPageContract.of(v2))
        assertTrue(PluginPageContract.of(v1).actionRefs.contains("host:com.example.save"))
        assertTrue(PluginPageContract.of(v1).actionRefs.contains("navigate:about"))
    }

    @Test
    fun pageContractDetectsDifferentActionRefs() {
        val v1 = PluginPageParser.parse(
            pageJson(nodes = """[{"type":"button","label":"保存","action":{"type":"host","actionId":"com.example.save"}}]"""),
        ).getOrThrow()
        val v2 = PluginPageParser.parse(
            pageJson(
                schemaVersion = 2,
                nodes = """[{"type":"button","label":"保存","action":{"type":"host","actionId":"com.example.other"}}]""",
            ),
        ).getOrThrow()

        assertTrue(PluginPageContract.of(v1) != PluginPageContract.of(v2))
    }

    @Test
    fun rejectsUnsafeValidationPatterns() {
        val nested = validate(
            pageJson(
                schemaVersion = 2,
                nodes = """
                    [{"type":"input","id":"name","label":"名字",
                      "validation":{"pattern":"(a+)+"}}]
                """.trimIndent(),
            ),
        )
        assertTrue(nested.any { it.code == PluginIssueCode.INVALID_INPUT })
        assertTrue(nested.any { it.message.contains("不安全") })

        val alternation = validate(
            pageJson(
                schemaVersion = 2,
                nodes = """
                    [{"type":"input","id":"name","label":"名字",
                      "validation":{"pattern":"(a|aa)+"}}]
                """.trimIndent(),
            ),
        )
        assertTrue(alternation.any { it.message.contains("不安全") })

        val backreference = validate(
            pageJson(
                schemaVersion = 2,
                nodes = """
                    [{"type":"input","id":"name","label":"名字",
                      "validation":{"pattern":"(a)\\1"}}]
                """.trimIndent(),
            ),
        )
        assertTrue(backreference.any { it.message.contains("反向引用") })

        val safe = validate(
            pageJson(
                schemaVersion = 2,
                nodes = """
                    [{"type":"input","id":"name","label":"名字",
                      "validation":{"pattern":"[a-z]+"}}]
                """.trimIndent(),
            ),
        )
        assertTrue(safe.toString(), safe.isEmpty())
    }

    @Test
    fun regexMatchAbortsWhenStepBudgetExceeded() {
        val elapsed = measureTimeMillis {
            val result = PluginPatternSafety.matches("a+", "a".repeat(200_000))
            assertNull("超长匹配应在预算内中止", result)
        }
        assertTrue("正则预算未及时中止：$elapsed ms", elapsed < 2_000)
        assertEquals(true, PluginPatternSafety.matches("[a-z]+", "abc"))
    }

    @Test
    fun prunesLargeConditionalTreeWithinBudget() {
        val condition = PluginCondition.Equals("mode", "show")
        val document = PluginPageDocument(
            schemaVersion = 2,
            pageId = "home",
            title = "首页",
            nodes = List(400) { index ->
                PluginNode.When(
                    condition = condition,
                    children = listOf(PluginNode.Text("内容$index")),
                )
            },
        )

        assertEquals(400, document.prunedNodes(mapOf("mode" to "show")).size)
        assertEquals(0, document.prunedNodes(mapOf("mode" to "hide")).size)
        val elapsed = measureTimeMillis {
            repeat(20) { document.prunedNodes(mapOf("mode" to "show")) }
        }
        assertTrue("条件树裁剪过慢：$elapsed ms", elapsed < 2_000)
    }

    @Test
    fun filtersHiddenInputParamsButKeepsNonInputParams() {
        val filtered = filterVisibleParams(
            initialParams = mapOf(
                "mode" to "advanced",
                "returnTo" to "list",
                "id" to "42",
            ),
            declaredFieldIds = setOf("mode"),
            visibleFieldIds = emptySet(),
        )

        assertEquals(mapOf("returnTo" to "list", "id" to "42"), filtered)
    }

    @Test
    fun parsesCalendarAndActionButtonNodes() {
        val json = pageJson(
            nodes = """
                [
                  {"type":"calendar","sourceId":"lunasprout_calendar","title":"月历",
                   "dayAction":{"type":"host","actionId":"com.example.select_day"}},
                  {"type":"actionButton","sourceId":"lunasprout_status","fallbackLabel":"经期来了"}
                ]
            """.trimIndent(),
        )

        val document = PluginPageParser.parse(json).getOrThrow()
        val issues = PluginPageValidator.validate(
            document = document,
            expectedPageId = "home",
            availablePageIds = setOf("home", "about"),
        )

        assertTrue(issues.toString(), issues.isEmpty())
        assertEquals(listOf("lunasprout_calendar", "lunasprout_status"), document.dataSourceIds())
        assertTrue(document.collectActionRefs().contains("host:com.example.select_day"))
        val calendar = document.nodes[0] as PluginNode.Calendar
        assertEquals("月历", calendar.title)
        assertTrue(calendar.showWeekdays)
        val actionButton = document.nodes[1] as PluginNode.ActionButton
        assertEquals("经期来了", actionButton.fallbackLabel)
    }

    @Test
    fun rejectsInvalidCalendarDataSource() {
        val issues = validate(
            pageJson(nodes = """[{"type":"calendar","sourceId":"Bad Source"}]"""),
        )

        assertTrue(issues.any { it.code == PluginIssueCode.INVALID_DATA_SOURCE })
    }

    @Test
    fun rejectsInvalidActionButtonDataSource() {
        val issues = validate(
            pageJson(nodes = """[{"type":"actionButton","sourceId":"Bad Source"}]"""),
        )

        assertTrue(issues.any { it.code == PluginIssueCode.INVALID_DATA_SOURCE })
    }

    @Test
    fun calendarAndActionButtonStayInPageContract() {
        val v1 = PluginPageParser.parse(
            pageJson(
                nodes = """
                    [
                      {"type":"calendar","sourceId":"lunasprout_calendar",
                       "dayAction":{"type":"navigate","pageId":"about"}},
                      {"type":"actionButton","sourceId":"lunasprout_status"}
                    ]
                """.trimIndent(),
            ),
        ).getOrThrow()
        val v2 = PluginPageParser.parse(
            pageJson(
                schemaVersion = 2,
                nodes = """
                    [{"type":"pane","primary":[
                       {"type":"calendar","sourceId":"lunasprout_calendar",
                        "dayAction":{"type":"navigate","pageId":"about"}}
                     ],"secondary":[
                       {"type":"actionButton","sourceId":"lunasprout_status"}
                     ]}]
                """.trimIndent(),
            ),
        ).getOrThrow()

        assertEquals(PluginPageContract.of(v1), PluginPageContract.of(v2))
    }

    private fun validate(
        json: String,
        expectedPageId: String = "home",
    ): List<PluginIssue> {
        val document = PluginPageParser.parse(json).getOrThrow()
        return PluginPageValidator.validate(
            document = document,
            expectedPageId = expectedPageId,
            availablePageIds = setOf("home", "about"),
        )
    }

    private fun pageJson(
        schemaVersion: Int = 1,
        pageId: String = "home",
        title: String = "首页",
        nodes: String = """[{"type":"text","text":"内容"}]""",
        topBarActions: String = "[]",
    ): String = """
        {
          "schemaVersion": $schemaVersion,
          "pageId": "$pageId",
          "title": "$title",
          "topBarActions": $topBarActions,
          "nodes": $nodes
        }
    """.trimIndent()
}
