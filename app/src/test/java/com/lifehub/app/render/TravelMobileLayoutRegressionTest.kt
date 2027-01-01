package com.lifehub.app.render

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import com.lifehub.pluginapi.PluginAction
import com.lifehub.pluginapi.PluginButtonEmphasis
import com.lifehub.pluginapi.PluginDataAction
import com.lifehub.pluginapi.PluginDataItem
import com.lifehub.pluginapi.PluginDataResult
import com.lifehub.pluginapi.PluginDataTone
import com.lifehub.pluginapi.PluginGeoLevel
import com.lifehub.pluginapi.PluginGeoMapData
import com.lifehub.pluginapi.PluginGeoPoint
import com.lifehub.pluginapi.PluginGeoRegion
import com.lifehub.pluginapi.PluginMetric
import com.lifehub.pluginapi.PluginPageParser
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * 旅迹插件 v2 页面在 390dp 手机视口下的真实渲染、自动布局审计与截图验证。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w390dp-h1680dp-xxhdpi")
class TravelMobileLayoutRegressionTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun loadTravelPage(fileName: String): com.lifehub.pluginapi.PluginPageDocument {
        val relative = "lifehub-plugin-travel/src/main/assets/plugins/com.lifehub.plugin.travel/pages/$fileName"
        val file = listOf(File("../../$relative"), File("../$relative")).firstOrNull { it.isFile }
        org.junit.Assume.assumeTrue("未检出同级 lifehub-plugin-travel 仓库，跳过旅迹页面渲染自检", file != null)
        return PluginPageParser.parse(file!!.readText()).getOrThrow()
    }

    @Test
    fun travelPlacePageRendersCleanlyWithDynamicLightRatingTagsAndCommentsOnPhone() {
        val doc = loadTravelPage("place.json")
        val headerData = PluginDataResult(
            metrics = listOf(
                PluginMetric(label = "浙江省 · 杭州市", value = "西湖区", tone = PluginDataTone.POSITIVE),
            ),
            periodLabel = "已点亮 · 评分 5.0 · 1 条评论",
            primaryAction = PluginDataAction(
                label = "已点亮 · 点击取消点亮",
                action = PluginAction.Host("com.lifehub.plugin.travel.unlight"),
                emphasis = PluginButtonEmphasis.SECONDARY,
            ),
            fieldValues = mapOf("rating" to "5"),
        )
        val reviewsData = PluginDataResult(
            items = listOf(
                PluginDataItem(
                    id = "r1",
                    title = "沿着苏堤散步，清晨湖面微风很舒服，周边小吃和茶馆也很值得逛。",
                    subtitle = "2027年1月1日 · #风景 #美食",
                    titleMaxLines = 5,
                    subtitleMaxLines = 2,
                    roomy = true,
                    actionsInMenu = true,
                    actions = listOf(
                        PluginDataAction("删除", PluginAction.Host("com.lifehub.plugin.travel.delete_comment")),
                    ),
                ),
            ),
        )

        val events = PluginPageJvmTestHarness.render(
            rule = composeRule,
            document = doc,
            pageData = mapOf(
                "travel_place_header" to headerData,
                "travel_place_reviews" to reviewsData,
            ),
            viewport = PluginPageJvmTestHarness.Viewport.PHONE_TALL,
            darkTheme = false,
        )
        composeRule.onNodeWithText("已点亮 · 点击取消点亮").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("保存评分").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("清除评分").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("发布评论").performScrollTo().assertIsDisplayed()

        val audit = events.auditLayoutAndA11y(composeRule, PluginPageJvmTestHarness.Viewport.PHONE_TALL)
        assertTrue("地区详情页不应有布局错误: ${audit.errors}", audit.errors.isEmpty())
        val png = events.capturePreviewPng(composeRule, "travel_mobile_place")
        assertTrue(png.isFile && png.length() > 1_000L)
    }

    @Test
    fun travelCityAndReviewsPagesRenderCleanlyOnPhone() {
        val cityDoc = loadTravelPage("city.json")
        val cityMapData = PluginDataResult(
            geo = PluginGeoMapData(
                title = "杭州市",
                subtitle = "浙江省 · 已点亮 1/2 个区县 · 平均评分 5.0",
                aspectRatio = 1.25f,
                regions = listOf(
                    PluginGeoRegion(
                        id = "330106",
                        name = "西湖区",
                        level = PluginGeoLevel.COUNTY,
                        lit = true,
                        interactive = true,
                        label = "西湖区 5.0",
                        labelX = 0.35f,
                        labelY = 0.5f,
                        rings = listOf(
                            listOf(
                                PluginGeoPoint(0.12f, 0.2f),
                                PluginGeoPoint(0.55f, 0.2f),
                                PluginGeoPoint(0.55f, 0.8f),
                                PluginGeoPoint(0.12f, 0.8f),
                            ),
                        ),
                    ),
                    PluginGeoRegion(
                        id = "330102",
                        name = "上城区",
                        level = PluginGeoLevel.COUNTY,
                        lit = false,
                        interactive = true,
                        label = "上城区",
                        labelX = 0.72f,
                        labelY = 0.5f,
                        rings = listOf(
                            listOf(
                                PluginGeoPoint(0.56f, 0.25f),
                                PluginGeoPoint(0.88f, 0.25f),
                                PluginGeoPoint(0.88f, 0.75f),
                                PluginGeoPoint(0.56f, 0.75f),
                            ),
                        ),
                    ),
                ),
            ),
        )
        val cityPlacesData = PluginDataResult(
            items = listOf(
                PluginDataItem(
                    id = "city-place-330106",
                    title = "西湖区",
                    subtitle = "已点亮 · 5.0 星 · 1 条评论",
                    subtitleMaxLines = 2,
                    leadingText = "✨",
                    trailing = "5.0★",
                    groupTitle = "已点亮",
                    tone = PluginDataTone.POSITIVE,
                    clickAction = PluginAction.Navigate("place"),
                    actions = listOf(
                        PluginDataAction("取消点亮", PluginAction.Host("com.lifehub.plugin.travel.unlight")),
                    ),
                ),
                PluginDataItem(
                    id = "city-place-330102",
                    title = "上城区",
                    subtitle = "未点亮",
                    subtitleMaxLines = 2,
                    leadingText = "📍",
                    groupTitle = "未点亮",
                    clickAction = PluginAction.Navigate("place"),
                    actions = listOf(
                        PluginDataAction("点亮", PluginAction.Host("com.lifehub.plugin.travel.light")),
                    ),
                ),
            ),
        )

        val events = PluginPageJvmTestHarness.render(
            rule = composeRule,
            document = cityDoc,
            pageData = mapOf(
                "travel_city_map" to cityMapData,
                "travel_city_places" to cityPlacesData,
            ),
            viewport = PluginPageJvmTestHarness.Viewport.PHONE_TALL,
            darkTheme = false,
        )
        composeRule.onNodeWithText("下属区域").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("取消点亮").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("点亮").performScrollTo().assertIsDisplayed()

        val audit = events.auditLayoutAndA11y(composeRule, PluginPageJvmTestHarness.Viewport.PHONE_TALL)
        assertTrue("城市足迹页不应有布局错误: ${audit.errors}", audit.errors.isEmpty())
        val png = events.capturePreviewPng(composeRule, "travel_mobile_city")
        assertTrue(png.isFile && png.length() > 1_000L)
    }

    @Test
    fun travelReviewsAndRankingPagesRenderCleanlyOnPhone() {
        val reviewsDoc = loadTravelPage("reviews.json")
        val reviewsData = PluginDataResult(
            periodLabel = "共 2 条评论",
            items = listOf(
                PluginDataItem(
                    id = "rev1",
                    title = "浙江省 · 杭州市 · 西湖区",
                    subtitle = "沿着湖边散步非常惬意，清晨空气很好，推荐顺路去龙井村喝茶。",
                    leadingText = "📍",
                    footer = "2027年1月1日 · 地区评分 5 星 · #风景 #美食",
                    titleMaxLines = 2,
                    subtitleMaxLines = 3,
                    actionsInMenu = true,
                    actions = listOf(
                        PluginDataAction("查看地区", PluginAction.Navigate("place")),
                        PluginDataAction("删除", PluginAction.Host("com.lifehub.plugin.travel.delete_comment")),
                    ),
                ),
            ),
        )
        val events = PluginPageJvmTestHarness.render(
            rule = composeRule,
            document = reviewsDoc,
            pageData = mapOf("travel_reviews" to reviewsData),
            viewport = PluginPageJvmTestHarness.Viewport.PHONE_TALL,
            darkTheme = false,
        )
        composeRule.onNodeWithText("应用筛选").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("重置筛选").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("≤3 星").performScrollTo().assertIsDisplayed()

        val audit = events.auditLayoutAndA11y(composeRule, PluginPageJvmTestHarness.Viewport.PHONE_TALL)
        assertTrue("我的评论页不应有布局错误: ${audit.errors}", audit.errors.isEmpty())
        val png = events.capturePreviewPng(composeRule, "travel_mobile_reviews")
        assertTrue(png.isFile && png.length() > 1_000L)
    }
}
