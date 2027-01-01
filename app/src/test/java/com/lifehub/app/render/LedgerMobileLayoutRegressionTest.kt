package com.lifehub.app.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import com.lifehub.app.ui.PluginPageScreen
import com.lifehub.app.ui.theme.LifeHubTheme
import com.lifehub.pluginapi.PluginAction
import com.lifehub.pluginapi.PluginActionResult
import com.lifehub.pluginapi.PluginButtonEmphasis
import com.lifehub.pluginapi.PluginChipOption
import com.lifehub.pluginapi.PluginDataAction
import com.lifehub.pluginapi.PluginDataItem
import com.lifehub.pluginapi.PluginDataResult
import com.lifehub.pluginapi.PluginDataTone
import com.lifehub.pluginapi.PluginDescriptor
import com.lifehub.pluginapi.PluginManifest
import com.lifehub.pluginapi.PluginMetric
import com.lifehub.pluginapi.PluginNode
import com.lifehub.pluginapi.PluginPage
import com.lifehub.pluginapi.PluginPageDocument
import com.lifehub.pluginapi.PluginSegment
import com.lifehub.pluginapi.PluginSource
import com.lifehub.pluginapi.PluginStatus
import com.lifehub.pluginapi.PluginTopBarAction
import com.lifehub.pluginapi.PluginTopBarIcons
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.io.FileOutputStream

/**
 * 记账插件手机端窄屏文字防截断回归测试（390dp 手机视口 + 高清 PNG 预览）。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w390dp-h844dp-xxhdpi")
class LedgerMobileLayoutRegressionTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun ledgerTopBarCollapsesOverflowActionsSoTitleIsNeverTruncatedOnPhone() {
        val listDoc = PluginPageDocument(
            schemaVersion = 2,
            pageId = "list",
            title = "日常账本",
            topBarActions = listOf(
                PluginTopBarAction(PluginTopBarIcons.SEARCH, "搜索账目", PluginAction.Navigate("search")),
                PluginTopBarAction(PluginTopBarIcons.CHART, "查看统计", PluginAction.Navigate("stats")),
                PluginTopBarAction(PluginTopBarIcons.SAVINGS, "存钱罐", PluginAction.Navigate("savings")),
                PluginTopBarAction(PluginTopBarIcons.LOANS, "特殊账单", PluginAction.Navigate("loans")),
                PluginTopBarAction(PluginTopBarIcons.SETTINGS, "设置", PluginAction.Navigate("settings")),
                PluginTopBarAction(PluginTopBarIcons.ADD, "记一笔", PluginAction.Navigate("edit")),
            ),
            nodes = listOf(
                PluginNode.Metrics(sourceId = "ledger_entries"),
                PluginNode.RecordList(sourceId = "ledger_entries"),
            ),
        )
        val descriptor = PluginDescriptor(
            pluginId = "com.lifehub.plugin.ledger",
            displayName = "记账",
            status = PluginStatus.ENABLED,
            source = PluginSource.BUILT_IN,
            manifest = PluginManifest(
                pluginId = "com.lifehub.plugin.ledger",
                name = "记账",
                version = "1.12.1",
                description = "记账",
                publisher = "LifeHub",
                minHostVersion = 17,
                pluginSdkVersion = 1,
                entryPage = "list",
                pages = listOf(PluginPage(id = "list", title = "日常账本", file = "pages/list.json")),
            ),
            pages = mapOf("list" to listDoc),
        )
        val listData = PluginDataResult(
            periodLabel = "2027年1月",
            metrics = listOf(
                PluginMetric(label = "结余", value = "+¥0.00"),
                PluginMetric(label = "支出", value = "¥0.00", ratio = 0f, tone = PluginDataTone.NEGATIVE),
                PluginMetric(label = "收入", value = "¥0.00", ratio = 0f, tone = PluginDataTone.POSITIVE),
                PluginMetric(label = "预算剩余", value = "+¥1159.43", ratio = 0f, tone = PluginDataTone.POSITIVE),
            ),
            items = listOf(
                PluginDataItem(
                    id = "e1",
                    title = "午餐",
                    subtitle = "公司楼下黄焖鸡米饭加饮料（补记测试长备注）",
                    subtitleMaxLines = 2,
                    trailing = "-¥28.50",
                    leadingText = "🍜",
                    groupTitle = "1月1日 周五",
                    groupTotal = "-¥28.50",
                    tone = PluginDataTone.NEGATIVE,
                    actionsInMenu = true,
                ),
            ),
        )

        var rootView: View? = null
        val navigated = mutableListOf<String>()
        composeRule.setContent {
            LifeHubTheme(darkTheme = true) {
                Box(modifier = Modifier.size(390.dp, 844.dp)) {
                    rootView = LocalView.current
                    PluginPageScreen(
                        plugin = descriptor,
                        document = listDoc,
                        initialParams = emptyMap(),
                        onBack = {},
                        onAction = { PluginActionResult.Success },
                        onNavigate = { pageId, _ -> navigated += pageId },
                        loadData = { _, _ -> listData },
                        initialPageData = mapOf("ledger_entries" to listData),
                        wideLayout = false,
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("日常账本").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("搜索账目").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("查看统计").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("更多功能").assertIsDisplayed()

        // 导出手机端顶栏与首页截图
        captureViewPng(rootView!!, "ledger_mobile_list_topbar.png")

        // 展开“更多功能”菜单，验证存钱罐/特殊账单/设置完整可读且可跳转
        composeRule.onNodeWithContentDescription("更多功能").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("存钱罐").assertIsDisplayed()
        composeRule.onNodeWithText("特殊账单").assertIsDisplayed()
        composeRule.onNodeWithText("设置").assertIsDisplayed()
        composeRule.onNodeWithText("特殊账单").performClick()
        composeRule.waitForIdle()
        assertTrue(navigated.contains("loans"))
    }

    @Test
    @Config(sdk = [33], qualifiers = "w390dp-h1680dp-xxhdpi")
    fun ledgerBudgetEditLoansAndSavingsRenderWithoutTextCrushingOnPhone() {
        val doc = PluginPageDocument(
            schemaVersion = 2,
            pageId = "ledger_mobile_showcase",
            title = "记账手机端排版",
            nodes = listOf(
                PluginNode.Title(text = "记一笔窄排控件", level = 3),
                PluginNode.Row(
                    children = listOf(
                        PluginNode.Segmented(
                            id = "direction",
                            options = listOf(
                                PluginChipOption("支出", "支出"),
                                PluginChipOption("收入", "收入"),
                            ),
                            defaultValue = "支出",
                        ),
                        PluginNode.DatePicker(id = "date", placeholder = "选择日期", defaultToday = true),
                    ),
                ),
                PluginNode.Row(
                    children = listOf(
                        PluginNode.Button(
                            label = "保存并再记一笔",
                            emphasis = PluginButtonEmphasis.SECONDARY,
                            action = PluginAction.Host("save_continue"),
                        ),
                        PluginNode.Button(
                            label = "保存",
                            emphasis = PluginButtonEmphasis.PRIMARY,
                            action = PluginAction.Host("save"),
                        ),
                    ),
                ),
                PluginNode.Title(text = "存钱罐三段操作", level = 3),
                PluginNode.Segmented(
                    id = "opMode",
                    options = listOf(
                        PluginChipOption("存入", "in"),
                        PluginChipOption("取出", "out"),
                        PluginChipOption("用存款消费", "spend"),
                    ),
                    defaultValue = "spend",
                ),
                PluginNode.Title(text = "特殊账单三按钮与列表", level = 3),
                PluginNode.Row(
                    children = listOf(
                        PluginNode.Button("我借出", PluginAction.Host("lend"), emphasis = PluginButtonEmphasis.SECONDARY),
                        PluginNode.Button("我借入", PluginAction.Host("borrow"), emphasis = PluginButtonEmphasis.SECONDARY),
                        PluginNode.Button("我垫付", PluginAction.Host("adv"), emphasis = PluginButtonEmphasis.SECONDARY),
                    ),
                ),
                PluginNode.RecordList(sourceId = "rows"),
                PluginNode.DonutChart(sourceId = "stats", title = "支出分类"),
            ),
        )
        val rowsData = PluginDataResult(
            items = listOf(
                PluginDataItem(
                    id = "budget-close",
                    title = "上月预算结余",
                    subtitle = "2026-12 · 预算 ¥1500.00（含结转 -¥311.67）· 结余 -¥340.57",
                    subtitleMaxLines = 3,
                    trailing = "-¥340.57",
                    leadingText = "🐷",
                    groupTitle = "预算结转",
                    tone = PluginDataTone.NEGATIVE,
                    actionsInMenu = true,
                    actions = listOf(PluginDataAction("完成结算", PluginAction.Host("close"))),
                ),
                PluginDataItem(
                    id = "budget-destination",
                    title = "结余去向",
                    subtitle = "结转到下月预算",
                    subtitleMaxLines = 2,
                    trailing = "下月预算",
                    leadingText = "🎯",
                    groupTitle = "预算设置",
                    actions = listOf(
                        PluginDataAction("结转到预算", PluginAction.Host("dest_budget")),
                        PluginDataAction("选择存钱罐", PluginAction.Navigate("savings")),
                    ),
                ),
                PluginDataItem(
                    id = "loan-1",
                    title = "为 某某科技有限公司 垫付差旅费",
                    subtitle = "2026-12-10 · 总额 ¥1528.90 · 已报销 ¥500.00 · 剩余 ¥1028.90",
                    titleMaxLines = 2,
                    subtitleMaxLines = 3,
                    trailing = "待报销 ¥1028.90",
                    leadingText = "🧾",
                    groupTitle = "借还与垫付",
                    tone = PluginDataTone.POSITIVE,
                    actions = listOf(
                        PluginDataAction("一键报销", PluginAction.Host("quick_settle")),
                        PluginDataAction("记报销", PluginAction.Navigate("edit")),
                    ),
                ),
            ),
        )
        val statsData = PluginDataResult(
            chartTotal = "¥1528.90",
            segments = listOf(
                PluginSegment(label = "餐饮美食", value = "¥820.50", ratio = 0.54f),
                PluginSegment(label = "交通出行", value = "¥408.40", ratio = 0.27f),
                PluginSegment(label = "日用百货", value = "¥300.00", ratio = 0.19f),
            ),
        )

        val events = PluginPageJvmTestHarness.render(
            rule = composeRule,
            document = doc,
            pageData = mapOf("rows" to rowsData, "stats" to statsData),
            viewport = PluginPageJvmTestHarness.Viewport.PHONE_TALL,
            darkTheme = true,
        )
        composeRule.onNodeWithText("保存并再记一笔").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("用存款消费").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("我垫付").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("结余去向").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("一键报销").performScrollTo().assertIsDisplayed()

        val audit = events.auditLayoutAndA11y(composeRule, PluginPageJvmTestHarness.Viewport.PHONE_TALL)
        assertTrue("手机端不应有水平溢出或布局错误: ${audit.errors}", audit.errors.isEmpty())

        val png = events.capturePreviewPng(composeRule, "ledger_mobile_controls_rows")
        assertTrue(png.isFile && png.length() > 1_000L)
    }

    private fun captureViewPng(view: View, fileName: String): File {
        composeRule.waitForIdle()
        ShadowLooper.idleMainLooper()
        val outDir = File("build/reports/compose-previews").apply { mkdirs() }
        val outFile = File(outDir, fileName)
        lateinit var bitmap: Bitmap
        composeRule.runOnUiThread {
            val w = view.width.coerceAtLeast(1)
            val h = view.height.coerceAtLeast(1)
            bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            view.draw(canvas)
        }
        FileOutputStream(outFile).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        return outFile
    }
}
