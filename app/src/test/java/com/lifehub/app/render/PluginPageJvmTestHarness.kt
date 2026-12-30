package com.lifehub.app.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.lifehub.app.ui.theme.LifeHubTheme
import com.lifehub.pluginapi.PluginActionRequest
import com.lifehub.pluginapi.PluginActionResult
import com.lifehub.pluginapi.PluginDataResult
import com.lifehub.pluginapi.PluginPageDocument
import com.lifehub.pluginapi.PluginPageParser
import java.io.File
import java.io.FileOutputStream
import org.robolectric.shadows.ShadowLooper

/**
 * 原生 Compose 插件页的电脑端 JVM 行为测试与 PNG 截图预览基座。
 *
 * 无需连接真机、无需启动 Android 模拟器，直接在 JVM（Robolectric NATIVE 图形模式）中：
 * 1. 按手机/平板视口尺寸渲染任意真实 `PluginPageDocument` + `PluginDataResult`；
 * 2. 验证表单必填/格式校验、三点菜单展开、对话框内容、动作回调与导航参数；
 * 3. 将渲染结果直接导出为高清 PNG 截图到 `app/build/reports/compose-previews/` 供视觉审查。
 */
object PluginPageJvmTestHarness {

    enum class Viewport(val widthDp: Dp, val heightDp: Dp, val wideLayout: Boolean) {
        PHONE_PORTRAIT(390.dp, 844.dp, false),
        TABLET_PORTRAIT(800.dp, 1280.dp, true),
        TABLET_LANDSCAPE(1280.dp, 800.dp, true),
    }

    data class RecordedEvents(
        val actions: MutableList<PluginActionRequest> = mutableListOf(),
        val navigations: MutableList<Pair<String, Map<String, String>>> = mutableListOf(),
        val messages: MutableList<String> = mutableListOf(),
        internal var focusManager: FocusManager? = null,
        internal var rootView: View? = null,
    ) {
        /** 清除输入框焦点（停止光标闪烁无限动画，避免测试干扰）。 */
        fun clearFocus(rule: ComposeContentTestRule) {
            rule.runOnUiThread { focusManager?.clearFocus(force = true) }
            rule.waitForIdle()
        }

        /**
         * 通过 Robolectric Native Skia Canvas 将当前渲染的 Compose 视图直接导出为 PNG。
         * 相比 `captureToImage()` 不依赖 PixelCopy/OnDraw 同步等待，零超时且极速稳定。
         */
        fun capturePreviewPng(rule: ComposeContentTestRule, fileName: String): File {
            rule.waitForIdle()
            ShadowLooper.idleMainLooper()
            val outDir = File("build/reports/compose-previews").apply { mkdirs() }
            val cleanName = if (fileName.endsWith(".png")) fileName else "$fileName.png"
            val outFile = File(outDir, cleanName)
            lateinit var bitmap: Bitmap
            rule.runOnUiThread {
                val view = requireNotNull(rootView) { "rootView 尚未挂载，请先调用 render()" }
                val w = view.width.coerceAtLeast(1)
                val h = view.height.coerceAtLeast(1)
                bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmap)
                view.draw(canvas)
            }
            FileOutputStream(outFile).use { stream ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
            }
            bitmap.recycle()
            return outFile
        }
    }

    fun loadPageDocument(file: File): PluginPageDocument =
        PluginPageParser.parse(file.readText(Charsets.UTF_8)).getOrThrow()

    fun render(
        rule: ComposeContentTestRule,
        document: PluginPageDocument,
        pluginId: String = "com.lifehub.plugin.preview",
        initialParams: Map<String, String> = emptyMap(),
        pageData: Map<String, PluginDataResult> = emptyMap(),
        viewport: Viewport = Viewport.PHONE_PORTRAIT,
        darkTheme: Boolean = false,
        actionHandler: suspend (PluginActionRequest) -> PluginActionResult = { PluginActionResult.Success },
    ): RecordedEvents {
        val events = RecordedEvents()
        rule.setContent {
            events.focusManager = LocalFocusManager.current
            events.rootView = LocalView.current
            LifeHubTheme(darkTheme = darkTheme) {
                Surface(modifier = Modifier.size(viewport.widthDp, viewport.heightDp)) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(16.dp),
                        ) {
                            PluginPageRenderer(
                                pluginId = pluginId,
                                document = document,
                                initialParams = initialParams,
                                pageData = pageData,
                                wideLayout = viewport.wideLayout,
                                onAction = { req ->
                                    events.actions += req
                                    actionHandler(req)
                                },
                                onNavigate = { pageId, params ->
                                    events.navigations += pageId to params
                                },
                                onShowMessage = { msg, _, _ ->
                                    events.messages += msg
                                },
                            )
                        }
                    }
                }
            }
        }
        rule.waitForIdle()
        return events
    }
}
