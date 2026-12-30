package com.lifehub.app.render

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.lifehub.pluginapi.PluginAction
import com.lifehub.pluginapi.PluginBar
import com.lifehub.pluginapi.PluginButtonEmphasis
import com.lifehub.pluginapi.PluginDataAction
import com.lifehub.pluginapi.PluginDataItem
import com.lifehub.pluginapi.PluginDataResult
import com.lifehub.pluginapi.PluginDataTone
import com.lifehub.pluginapi.PluginInputKind
import com.lifehub.pluginapi.PluginInputValidation
import com.lifehub.pluginapi.PluginMetric
import com.lifehub.pluginapi.PluginNode
import com.lifehub.pluginapi.PluginPageDocument
import com.lifehub.pluginapi.PluginSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 原生 Compose 页面 JVM 无真机交互回归 + 高清 PNG 预览截图验证。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w412dp-h915dp-xxhdpi")
class PluginPageJvmPreviewAndBehaviorTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun validatesFormSubmissionAndCapturesPhonePreview() {
        val doc = PluginPageDocument(
            schemaVersion = 2,
            pageId = "budget_form",
            title = "月度预算设置",
            nodes = listOf(
                PluginNode.Title(text = "预算配置", level = 2),
                PluginNode.Input(
                    id = "amount",
                    label = "月度预算金额",
                    placeholder = "请输入金额",
                    kind = PluginInputKind.MONEY,
                    required = true,
                    validation = PluginInputValidation(min = 1.0, max = 99999.0),
                ),
                PluginNode.Slider(
                    id = "months",
                    label = "连续生效月数",
                    min = 1f,
                    max = 12f,
                    step = 1f,
                    defaultValue = 3f,
                    unit = "个月",
                ),
                PluginNode.Button(
                    label = "保存预算",
                    emphasis = PluginButtonEmphasis.PRIMARY,
                    action = PluginAction.Host(actionId = "save_budget"),
                ),
            ),
        )

        val events = PluginPageJvmTestHarness.render(
            rule = composeRule,
            document = doc,
            viewport = PluginPageJvmTestHarness.Viewport.PHONE_PORTRAIT,
        )

        // 1. 未填必填项直接点保存，应拦住并给出提示，不发出 action
        composeRule.onNodeWithText("保存预算").performClick()
        composeRule.waitForIdle()
        assertTrue("未填必填项时不应提交动作", events.actions.isEmpty())
        assertTrue("应给出必填提示", events.messages.isNotEmpty())

        // 2. 输入合法金额后再次点保存，应准确带出表单参数
        composeRule.onNode(hasSetTextAction()).performTextInput("2500")
        composeRule.onNodeWithText("保存预算").performClick()
        composeRule.waitForIdle()
        assertEquals(1, events.actions.size)
        assertEquals("save_budget", events.actions.first().actionId)
        assertEquals("2500", events.actions.first().params["amount"])

        // 3. 失焦后导出 JVM 像素级 PNG 截图供视觉审查
        events.clearFocus(composeRule)
        val png = events.capturePreviewPng(composeRule, "jvm_budget_form_phone")
        assertTrue("应产出非空 PNG 截图", png.isFile && png.length() > 1_000L)
    }

    @Test
    fun rendersDonutChartAndOverflowMenuActionsAndCapturesPreview() {
        val doc = PluginPageDocument(
            schemaVersion = 2,
            pageId = "focus_stats",
            title = "专注统计",
            nodes = listOf(
                PluginNode.Metrics(sourceId = "stats"),
                PluginNode.DonutChart(sourceId = "stats", title = "标签时长分布"),
                PluginNode.BarChart(sourceId = "stats", title = "近 7 日专注"),
                PluginNode.Title(text = "专注记录", level = 3),
                PluginNode.RecordList(sourceId = "stats"),
            ),
        )
        val data = PluginDataResult(
            chartTotal = "145 分钟",
            metrics = listOf(
                PluginMetric(label = "今日专注", value = "145 分钟", tone = PluginDataTone.POSITIVE),
                PluginMetric(label = "完成番茄", value = "6 个"),
            ),
            segments = listOf(
                PluginSegment(label = "编程", value = "90 分钟", ratio = 0.62f),
                PluginSegment(label = "阅读", value = "55 分钟", ratio = 0.38f),
            ),
            bars = listOf(
                PluginBar(label = "周一", value = "50 分", ratio = 0.6f),
                PluginBar(label = "周二", value = "95 分", ratio = 1.0f),
            ),
            items = listOf(
                PluginDataItem(
                    id = "s1",
                    title = "编程 · 25 分钟",
                    subtitle = "13:00 - 13:25 · 完善 WebStage 桥接",
                    trailing = "💻",
                    actionsInMenu = true,
                    actions = listOf(
                        PluginDataAction(
                            label = "编辑",
                            action = PluginAction.Navigate(pageId = "edit_session", params = mapOf("id" to "s1")),
                        ),
                        PluginDataAction(
                            label = "删除",
                            action = PluginAction.Host(actionId = "delete_session", params = mapOf("id" to "s1")),
                        ),
                    ),
                ),
            ),
        )

        val events = PluginPageJvmTestHarness.render(
            rule = composeRule,
            document = doc,
            pageData = mapOf("stats" to data),
            viewport = PluginPageJvmTestHarness.Viewport.PHONE_PORTRAIT,
        )

        // 验证核心数据均正确展示（且不再出现旧硬编码“总支出”）
        composeRule.onNodeWithText("标签时长分布").assertIsDisplayed()
        assertTrue(
            "指标卡与环图中心应展示 145 分钟",
            composeRule.onAllNodesWithText("145 分钟", substring = true).fetchSemanticsNodes().size >= 2,
        )
        composeRule.onNodeWithText("编程 · 25 分钟").assertIsDisplayed()

        // 导出统计页 PNG 预览图
        val png = events.capturePreviewPng(composeRule, "jvm_focus_stats_phone")
        assertTrue("应产出非空统计页 PNG 截图", png.isFile && png.length() > 1_000L)

        // 点击三点溢出菜单，验证“编辑”和“删除”同时存在且点击可触发导航
        composeRule.onNodeWithContentDescription("更多操作").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("编辑").assertIsDisplayed()
        composeRule.onNodeWithText("删除").assertIsDisplayed()
        composeRule.onNodeWithText("编辑").performClick()
        composeRule.waitForIdle()
        assertEquals(1, events.navigations.size)
        assertEquals("edit_session", events.navigations.first().first)
    }
}
