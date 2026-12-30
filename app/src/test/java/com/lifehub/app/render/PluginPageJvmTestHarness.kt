package com.lifehub.app.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.lifehub.app.plugin.art.LocalPluginArtRepository
import com.lifehub.app.plugin.art.PluginArtRepository
import com.lifehub.app.ui.theme.LifeHubTheme
import com.lifehub.pluginapi.PluginActionRequest
import com.lifehub.pluginapi.PluginActionResult
import com.lifehub.pluginapi.PluginArt
import com.lifehub.pluginapi.PluginDataResult
import com.lifehub.pluginapi.PluginPageDocument
import com.lifehub.pluginapi.PluginPageParser
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.Dispatchers
import org.robolectric.shadows.ShadowLooper

/**
 * 原生 Compose 插件页的电脑端 JVM 行为测试、语义布局审计与 PNG 截图预览基座。
 *
 * 无需连接真机、无需启动 Android 模拟器，直接在 JVM（Robolectric NATIVE 图形模式）中：
 * 1. 按手机/平板视口尺寸与深浅色主题渲染任意真实 `PluginPageDocument` + `PluginDataResult`；
 * 2. 支持挂载插件真实本地 `art/` 资产目录（顶栏水彩图、分区底纹、卡片封面、手绘前置圆章）；
 * 3. 验证表单必填/格式校验、三点菜单展开、二次确认对话框、动作回调与导航参数；
 * 4. 遍历 Compose 语义树执行原生布局溢出、触控热区、读屏语义与脏文案自动审计；
 * 5. 将渲染结果直接导出为高清 PNG 截图到 `app/build/reports/compose-previews/` 供视觉审查。
 */
object PluginPageJvmTestHarness {

    enum class Viewport(val widthDp: Dp, val heightDp: Dp, val wideLayout: Boolean) {
        PHONE_PORTRAIT(390.dp, 844.dp, false),
        PHONE_TALL(390.dp, 1680.dp, false),
        TABLET_PORTRAIT(800.dp, 1280.dp, true),
        TABLET_LANDSCAPE(1280.dp, 800.dp, true),
        TABLET_LANDSCAPE_TALL(1280.dp, 1080.dp, true),
    }

    data class LayoutAuditReport(
        val totalNodes: Int,
        val clickableNodes: Int,
        val errors: List<String>,
        val warnings: List<String>,
    )

    data class RecordedEvents(
        val actions: MutableList<PluginActionRequest> = mutableListOf(),
        val navigations: MutableList<Pair<String, Map<String, String>>> = mutableListOf(),
        val messages: MutableList<String> = mutableListOf(),
        internal var focusManager: androidx.compose.ui.focus.FocusManager? = null,
        internal var rootView: View? = null,
        internal var densityValue: Float = 2f,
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

        /**
         * 原生 Compose 布局与无障碍自动审计（对应 WebStage 的 audit.mjs）：
         * 检查水平溢出、触控热区下限、无标签图标按钮与脏文案。
         */
        fun auditLayoutAndA11y(
            rule: ComposeContentTestRule,
            viewport: Viewport,
        ): LayoutAuditReport {
            rule.waitForIdle()
            val root = rule.onRoot(useUnmergedTree = false).fetchSemanticsNode()
            val density = densityValue.coerceAtLeast(1f)
            val maxRightPx = viewport.widthDp.value * density + 3f
            val errors = mutableListOf<String>()
            val warnings = mutableListOf<String>()
            var total = 0
            var clickable = 0

            fun visit(node: SemanticsNode) {
                total++
                val bounds = node.boundsInRoot
                // 使用节点真实布局尺寸评估触控热区（boundsInRoot 在滚动容器底边会被视口裁切）
                val widthDp = node.size.width / density
                val heightDp = node.size.height / density
                val texts = node.config.getOrNull(SemanticsProperties.Text)
                    .orEmpty()
                    .map { it.text }
                val editable = node.config.getOrNull(SemanticsProperties.EditableText)?.text
                    ?.takeIf { it.isNotBlank() }
                val desc = node.config.getOrNull(SemanticsProperties.ContentDescription)
                    .orEmpty()
                val stateDesc = node.config.getOrNull(SemanticsProperties.StateDescription)
                val isToggleable = node.config.getOrNull(SemanticsProperties.ToggleableState) != null
                val isTextField = node.config.getOrNull(SemanticsActions.SetText) != null
                val label = (texts + desc + listOfNotNull(editable, stateDesc))
                    .joinToString(" / ")
                    .take(48)

                // 1. 水平溢出检测（仅检查实际有宽度的可见节点）
                if (bounds.width > 1f && bounds.height > 1f) {
                    if (bounds.right > maxRightPx) {
                        errors += "水平溢出: [$label] right=${"%.1f".format(bounds.right)}px > max=${"%.1f".format(maxRightPx)}px"
                    }
                    if (bounds.left < -3f) {
                        errors += "左侧越界: [$label] left=${"%.1f".format(bounds.left)}px"
                    }
                }

                // 2. 脏文案检测
                texts.forEach { t ->
                    if (t.contains("null", ignoreCase = true) && t.trim().equals("null", ignoreCase = true)) {
                        errors += "疑似未格式化空值文案: \"$t\""
                    }
                    if (t.contains("NaN")) {
                        errors += "疑似 NaN 异常数值文案: \"$t\""
                    }
                }

                // 3. 可点击控件触控热区 & 读屏语义检测
                val isClickable = node.config.getOrNull(SemanticsActions.OnClick) != null
                if (isClickable && widthDp > 1f && heightDp > 1f) {
                    clickable++
                    if (label.isBlank() && !isToggleable && !isTextField) {
                        errors += "可点击节点缺少文字与 contentDescription (size=${"%.0f".format(widthDp)}x${"%.0f".format(heightDp)}dp)"
                    }
                    if (widthDp < 24f || heightDp < 24f) {
                        errors += "触控热区过小 (<24dp): [$label] ${"%.0f".format(widthDp)}x${"%.0f".format(heightDp)}dp"
                    } else if (widthDp < 36f || heightDp < 36f) {
                        warnings += "触控热区偏小 (<36dp): [$label] ${"%.0f".format(widthDp)}x${"%.0f".format(heightDp)}dp"
                    }
                }

                node.children.forEach { visit(it) }
            }

            visit(root)
            return LayoutAuditReport(
                totalNodes = total,
                clickableNodes = clickable,
                errors = errors,
                warnings = warnings,
            )
        }
    }

    fun loadPageDocument(file: File): PluginPageDocument =
        PluginPageParser.parse(file.readText(Charsets.UTF_8)).getOrThrow()

    fun createLocalArtRepository(assetRootDir: File): PluginArtRepository = PluginArtRepository(
        readAsset = { _, path, limit ->
            val target = File(assetRootDir, path)
            if (!target.isFile || target.length() > limit.toLong()) {
                null
            } else {
                target.readBytes()
            }
        },
        ioDispatcher = Dispatchers.Unconfined,
    )

    fun render(
        rule: ComposeContentTestRule,
        document: PluginPageDocument,
        pluginId: String = "com.lifehub.plugin.preview",
        pluginVersion: String = "1.0.0",
        artAssetDir: File? = null,
        headerArt: PluginArt? = null,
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
            events.densityValue = LocalDensity.current.density
            val artRepo = remember(artAssetDir) {
                artAssetDir?.let { createLocalArtRepository(it) }
            }
            LifeHubTheme(darkTheme = darkTheme) {
                CompositionLocalProvider(
                    LocalPluginArtRepository provides artRepo,
                ) {
                    Surface(modifier = Modifier.size(viewport.widthDp, viewport.heightDp)) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState()),
                            ) {
                                if (artRepo != null && headerArt != null) {
                                    val headerBitmap by produceState<ImageBitmap?>(
                                        initialValue = null,
                                        pluginId,
                                        pluginVersion,
                                        headerArt,
                                        darkTheme,
                                    ) {
                                        value = artRepo.loadHeader(pluginId, pluginVersion, headerArt, darkTheme)
                                    }
                                    val iconBitmap by produceState<ImageBitmap?>(
                                        initialValue = null,
                                        pluginId,
                                        pluginVersion,
                                        headerArt,
                                    ) {
                                        value = artRepo.loadIcon(pluginId, pluginVersion, headerArt)
                                    }
                                    if (headerBitmap != null) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(104.dp),
                                        ) {
                                            Image(
                                                bitmap = headerBitmap!!,
                                                contentDescription = null,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize(),
                                            )
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .background(
                                                        Brush.verticalGradient(
                                                            colors = listOf(
                                                                Color.Transparent,
                                                                MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                                                            ),
                                                        ),
                                                    ),
                                            )
                                            androidx.compose.foundation.layout.Row(
                                                modifier = Modifier
                                                    .align(Alignment.BottomStart)
                                                    .padding(horizontal = 20.dp, vertical = 14.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                iconBitmap?.let { icon ->
                                                    Image(
                                                        bitmap = icon,
                                                        contentDescription = document.title,
                                                        modifier = Modifier
                                                            .size(34.dp)
                                                            .padding(end = 8.dp),
                                                    )
                                                }
                                                Text(
                                                    text = document.title,
                                                    style = MaterialTheme.typography.headlineSmall,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                )
                                            }
                                        }
                                    }
                                }
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp),
                                ) {
                                    PluginPageRenderer(
                                        pluginId = pluginId,
                                        pluginVersion = pluginVersion,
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
            }
        }
        rule.waitForIdle()
        return events
    }
}
