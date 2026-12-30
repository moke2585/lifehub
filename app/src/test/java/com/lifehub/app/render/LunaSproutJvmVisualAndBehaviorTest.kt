package com.lifehub.app.render

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.lifehub.pluginapi.PluginArt
import com.lifehub.pluginapi.PluginDataResult
import java.io.File
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 月芽原生 Kotlin/Compose 插件的无真机 JVM 视觉预览、布局审计与交互回归测试。
 *
 * 直接加载同级 `lifehub-plugin-lunasprout` 仓库中的真实页面 JSON、真实水彩美术资源与
 * `LunaSproutFixtureExportTest` 导出的真实业务数据快照，在本地电脑端完成：
 * 1. 多视口（手机竖屏/平板横屏）与深浅色模式的真实 Compose 像素截图；
 * 2. 语义树布局溢出、触控热区、读屏语义与脏文案自动审计；
 * 3. 核心交互（快捷填入结束日、清空数据二次确认弹窗）端到端断言。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w1280dp-h1720dp-xxhdpi")
class LunaSproutJvmVisualAndBehaviorTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val json = Json { ignoreUnknownKeys = true }

    private val lunaRepoDir: File = File("../../lifehub-plugin-lunasprout").canonicalFile
    private val assetDir: File = File(lunaRepoDir, "src/main/assets/plugins/com.lifehub.plugin.lunasprout")
    private val fixturesDir: File = File(lunaRepoDir, "build/reports/lunasprout-fixtures")

    private val headerArt = PluginArt(
        iconAsset = "art/icon.png",
        headerBgLight = "art/header_bg_light.webp",
        headerBgDark = "art/header_bg_dark.webp",
    )

    private fun requireLunaWorkspace() {
        assumeTrue(
            "跳过：未检测到同级 lifehub-plugin-lunasprout 仓库或未先导出数据快照",
            assetDir.isDirectory && File(fixturesDir, "rich.json").isFile,
        )
    }

    private fun loadFixture(name: String): Map<String, PluginDataResult> {
        val raw = File(fixturesDir, "$name.json").readText(Charsets.UTF_8)
        return json.decodeFromString(raw)
    }

    @Test
    fun auditsAndCapturesHomeRichPhoneLightAndDark() {
        requireLunaWorkspace()
        val homeDoc = PluginPageJvmTestHarness.loadPageDocument(File(assetDir, "pages/home.json"))
        val data = loadFixture("rich")

        val lightEvents = PluginPageJvmTestHarness.render(
            rule = composeRule,
            document = homeDoc,
            pluginId = "com.lifehub.plugin.lunasprout",
            pluginVersion = "1.4.0",
            artAssetDir = assetDir,
            headerArt = headerArt,
            pageData = data,
            viewport = PluginPageJvmTestHarness.Viewport.PHONE_TALL,
            darkTheme = false,
        )
        val lightAudit = lightEvents.auditLayoutAndA11y(composeRule, PluginPageJvmTestHarness.Viewport.PHONE_TALL)
        assertTrue("浅色首页布局审计失败: ${lightAudit.errors}", lightAudit.errors.isEmpty())
        assertTrue("应渲染真实业务节点", lightAudit.totalNodes >= 30)
        composeRule.onNodeWithText("温馨提示").assertIsDisplayed()
        composeRule.onNodeWithText("周期趋势").assertIsDisplayed()
        composeRule.onNodeWithText("经期记录").assertIsDisplayed()

        val lightPng = lightEvents.capturePreviewPng(composeRule, "lunasprout_home_rich_phone_light")
        assertTrue(lightPng.isFile && lightPng.length() > 10_000L)
    }

    @Test
    fun auditsAndCapturesHomeRichPhoneDark() {
        requireLunaWorkspace()
        val homeDoc = PluginPageJvmTestHarness.loadPageDocument(File(assetDir, "pages/home.json"))
        val data = loadFixture("rich")

        val darkEvents = PluginPageJvmTestHarness.render(
            rule = composeRule,
            document = homeDoc,
            pluginId = "com.lifehub.plugin.lunasprout",
            pluginVersion = "1.4.0",
            artAssetDir = assetDir,
            headerArt = headerArt,
            pageData = data,
            viewport = PluginPageJvmTestHarness.Viewport.PHONE_TALL,
            darkTheme = true,
        )
        val audit = darkEvents.auditLayoutAndA11y(composeRule, PluginPageJvmTestHarness.Viewport.PHONE_TALL)
        assertTrue("深色首页布局审计失败: ${audit.errors}", audit.errors.isEmpty())
        val png = darkEvents.capturePreviewPng(composeRule, "lunasprout_home_rich_phone_dark")
        assertTrue(png.isFile && png.length() > 10_000L)
    }

    @Test
    fun auditsAndCapturesHomeRichTabletLandscape() {
        requireLunaWorkspace()
        val homeDoc = PluginPageJvmTestHarness.loadPageDocument(File(assetDir, "pages/home.json"))
        val data = loadFixture("rich")

        val events = PluginPageJvmTestHarness.render(
            rule = composeRule,
            document = homeDoc,
            pluginId = "com.lifehub.plugin.lunasprout",
            pluginVersion = "1.4.0",
            artAssetDir = assetDir,
            headerArt = headerArt,
            pageData = data,
            viewport = PluginPageJvmTestHarness.Viewport.TABLET_LANDSCAPE_TALL,
            darkTheme = false,
        )
        val audit = events.auditLayoutAndA11y(composeRule, PluginPageJvmTestHarness.Viewport.TABLET_LANDSCAPE_TALL)
        assertTrue("平板横屏布局审计失败: ${audit.errors}", audit.errors.isEmpty())
        val png = events.capturePreviewPng(composeRule, "lunasprout_home_rich_tablet_landscape")
        assertTrue(png.isFile && png.length() > 10_000L)
    }

    @Test
    fun auditsAndCapturesHomeOngoingPhoneLight() {
        requireLunaWorkspace()
        val homeDoc = PluginPageJvmTestHarness.loadPageDocument(File(assetDir, "pages/home.json"))
        val data = loadFixture("ongoing")

        val events = PluginPageJvmTestHarness.render(
            rule = composeRule,
            document = homeDoc,
            pluginId = "com.lifehub.plugin.lunasprout",
            pluginVersion = "1.4.0",
            artAssetDir = assetDir,
            headerArt = headerArt,
            pageData = data,
            viewport = PluginPageJvmTestHarness.Viewport.PHONE_TALL,
            darkTheme = false,
        )
        val audit = events.auditLayoutAndA11y(composeRule, PluginPageJvmTestHarness.Viewport.PHONE_TALL)
        assertTrue("经期进行中布局审计失败: ${audit.errors}", audit.errors.isEmpty())
        composeRule.onNodeWithText("经期结束了").assertIsDisplayed()
        composeRule.onNodeWithText("进行中").assertIsDisplayed()

        val png = events.capturePreviewPng(composeRule, "lunasprout_home_ongoing_phone_light")
        assertTrue(png.isFile && png.length() > 10_000L)
    }

    @Test
    fun verifiesEditAndSettingsFlowsAndCapturesPreviews() {
        requireLunaWorkspace()
        val editDoc = PluginPageJvmTestHarness.loadPageDocument(File(assetDir, "pages/edit.json"))
        val editEvents = PluginPageJvmTestHarness.render(
            rule = composeRule,
            document = editDoc,
            pluginId = "com.lifehub.plugin.lunasprout",
            pluginVersion = "1.4.0",
            artAssetDir = assetDir,
            headerArt = headerArt,
            initialParams = mapOf("startDate" to "2026-12-20", "endDate" to "", "note" to "轻度腹胀"),
            viewport = PluginPageJvmTestHarness.Viewport.PHONE_PORTRAIT,
        )
        val editAudit = editEvents.auditLayoutAndA11y(composeRule, PluginPageJvmTestHarness.Viewport.PHONE_PORTRAIT)
        assertTrue("编辑页布局审计失败: ${editAudit.errors}", editAudit.errors.isEmpty())
        composeRule.onNodeWithText("按默认经期填入结束日").performClick()
        composeRule.waitForIdle()
        assertEquals("com.lifehub.plugin.lunasprout.fill_default_end", editEvents.actions.last().actionId)
        editEvents.clearFocus(composeRule)
        editEvents.capturePreviewPng(composeRule, "lunasprout_edit_phone_light")
    }

    @Test
    fun verifiesSettingsPrivacyBannerAndClearConfirmAndCapturesPreview() {
        requireLunaWorkspace()
        val settingsDoc = PluginPageJvmTestHarness.loadPageDocument(File(assetDir, "pages/settings.json"))
        val events = PluginPageJvmTestHarness.render(
            rule = composeRule,
            document = settingsDoc,
            pluginId = "com.lifehub.plugin.lunasprout",
            pluginVersion = "1.4.0",
            artAssetDir = assetDir,
            headerArt = headerArt,
            initialParams = mapOf(
                "defaultCycleDays" to "28",
                "defaultPeriodDays" to "5",
                "remindEnabled" to "true",
                "remindTime" to "09:00",
                "remindMode" to "cycle",
            ),
            viewport = PluginPageJvmTestHarness.Viewport.PHONE_TALL,
        )
        val audit = events.auditLayoutAndA11y(composeRule, PluginPageJvmTestHarness.Viewport.PHONE_TALL)
        assertTrue("设置页布局审计失败: ${audit.errors}", audit.errors.isEmpty())
        composeRule.onNodeWithText("本机隐私保存").assertIsDisplayed()
        events.clearFocus(composeRule)
        events.capturePreviewPng(composeRule, "lunasprout_settings_phone_light")

        // 点击清空全部数据应先弹二次确认框，而不是直接执行删除动作
        composeRule.onNodeWithText("清空全部数据").performClick()
        composeRule.waitForIdle()
        assertTrue("二次确认前不应直接执行清空动作", events.actions.isEmpty())
        composeRule.onNodeWithText("清空全部月芽数据？").assertIsDisplayed()
        composeRule.onNodeWithText("确认清空").performClick()
        composeRule.waitForIdle()
        assertEquals("com.lifehub.plugin.lunasprout.clear_all_data", events.actions.single().actionId)
    }
}
