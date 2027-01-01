package com.lifehub.app.render

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.lifehub.app.BuildConfig
import com.lifehub.app.host.focus.HostFocusGuard
import com.lifehub.app.host.media.HostAmbientAudioManager
import com.lifehub.app.host.media.PluginUserMediaStore
import com.lifehub.app.host.overlay.HostOverlayManager
import com.lifehub.app.plugin.art.LocalPluginArtRepository
import com.lifehub.pluginapi.PluginAction
import com.lifehub.pluginapi.PluginActionResult
import com.lifehub.pluginapi.PluginDataResult
import com.lifehub.pluginapi.PluginNode
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.io.RandomAccessFile
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

private const val WEB_STAGE_HOST = "plugin.lifehub.local"
private const val WEB_STAGE_ORIGIN = "https://$WEB_STAGE_HOST/"
private const val WEB_STAGE_LOG_TAG = "LifeHubWebStage"

private val webStageJson = Json {
    encodeDefaults = true
    ignoreUnknownKeys = true
}

/**
 * schema v2 离线沙箱 WebStage 舞台。
 *
 * - 严格离线沙箱：禁止外网加载、禁止 `file://` / `content://` 访问、禁止跨插件读取；
 * - 仅允许加载 `https://plugin.lifehub.local/<asset>` 并映射到当前插件包内安全相对路径；
 * - 通过 `window.LifeHub` JSBridge 暴露 `callAction`、`navigate`、`haptic` 与实时数据流，
 *   所有状态持久化、权限审批与联机同步仍由插件 Kotlin 引擎与宿主统一把控。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun PluginWebStageView(
    node: PluginNode.WebStage,
    data: PluginDataResult?,
    onRegionTrigger: suspend (PluginAction, Map<String, String>) -> PluginActionResult,
) {
    val artRepository = LocalPluginArtRepository.current
    val identity = LocalPluginRenderIdentity.current
    val pluginId = identity?.pluginId.orEmpty()
    val currentTrigger by rememberUpdatedState(onRegionTrigger)
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val coroutineScope = rememberCoroutineScope()
    val localContext = LocalContext.current
    val hostActivity = remember(localContext) { localContext.findActivity() }
    val lifecycleOwner = LocalLifecycleOwner.current
    val backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    val density = LocalDensity.current
    val colorScheme = MaterialTheme.colorScheme

    val stageBgColor = remember(node.backgroundColor, colorScheme.surface) {
        resolveStageBackgroundColor(node.backgroundColor, colorScheme.surface)
    }
    val stageBgIsDark = stageBgColor.luminance() < 0.45f
    val overlayTitleColor = if (stageBgIsDark) ComposeColor(0xFFF3E7CE) else colorScheme.onSurface
    val overlaySubtitleColor = if (stageBgIsDark) ComposeColor(0xFFAFA291) else colorScheme.onSurfaceVariant
    val overlayProgressColor = if (stageBgIsDark) ComposeColor(0xFFD4A64A) else colorScheme.primary
    val overlayTrackColor = overlayProgressColor.copy(alpha = 0.22f)

    val safeTopDp = with(density) { WindowInsets.statusBars.getTop(this).toDp().value.toInt() }
    val safeBottomDp = with(density) { WindowInsets.navigationBars.getBottom(this).toDp().value.toInt() }
    val imeBottomDp = with(density) { WindowInsets.ime.getBottom(this).toDp().value.toInt() }
    val envModel = remember(
        safeTopDp,
        safeBottomDp,
        imeBottomDp,
        density.fontScale,
        colorScheme,
    ) {
        WebStageEnv(
            isDark = colorScheme.background.luminance() < 0.5f,
            safeTop = safeTopDp,
            safeBottom = safeBottomDp,
            imeBottom = imeBottomDp,
            fontScale = density.fontScale,
            bg = colorScheme.background.toHexRgb(),
            surface = colorScheme.surface.toHexRgb(),
            surfaceVariant = colorScheme.surfaceVariant.toHexRgb(),
            primary = colorScheme.primary.toHexRgb(),
            onPrimary = colorScheme.onPrimary.toHexRgb(),
            onSurface = colorScheme.onSurface.toHexRgb(),
            outline = colorScheme.outline.toHexRgb(),
        )
    }
    val serializedEnv = remember(envModel) {
        runCatching { webStageJson.encodeToString(envModel) }.getOrDefault("{}")
    }
    val latestEnvRef = remember {
        object {
            @Volatile
            var json: String = "{}"
        }
    }
    latestEnvRef.json = serializedEnv

    if (artRepository == null || pluginId.isBlank()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(220.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "WebStage 沙箱资源仓库未就绪",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }

    val serializedData = remember(data) {
        if (data == null) "null" else runCatching { webStageJson.encodeToString(data) }.getOrDefault("null")
    }
    val latestDataRef = remember {
        object {
            @Volatile
            var json: String = "null"
        }
    }
    latestDataRef.json = serializedData

    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var pageLoaded by remember { mutableStateOf(false) }
    var loadProgress by remember { mutableIntStateOf(12) }
    var showLoadingOverlay by remember { mutableStateOf(true) }
    var backInterceptEnabled by remember { mutableStateOf(false) }

    BackHandler(enabled = backInterceptEnabled) {
        val wv = webViewRef
        if (wv == null) {
            backInterceptEnabled = false
            backDispatcher?.onBackPressed()
        } else {
            wv.evaluateJavascript(
                "window.__lifehubDispatchBack && window.__lifehubDispatchBack();",
                null,
            )
        }
    }

    val mediaPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        val wv = webViewRef
        if (uri == null) {
            wv?.evaluateJavascript(
                "window.__lifehubReceiveMediaEvent && window.__lifehubReceiveMediaEvent({event:'cancelled'});",
                null,
            )
            return@rememberLauncherForActivityResult
        }
        Thread {
            val result = PluginUserMediaStore.importFromUri(localContext, pluginId, uri)
            val payloadJson = result.fold(
                onSuccess = { item ->
                    val itemJson = webStageJson.encodeToString(item)
                    """{"event":"picked","item":$itemJson}"""
                },
                onFailure = { err ->
                    val msg = webStageJson.encodeToString(err.message ?: "导入失败")
                    """{"event":"error","message":$msg}"""
                },
            )
            val escaped = webStageJson.encodeToString(payloadJson)
            mainHandler.post {
                webViewRef?.evaluateJavascript(
                    "window.__lifehubReceiveMediaEvent && window.__lifehubReceiveMediaEvent(JSON.parse($escaped));",
                    null,
                )
            }
        }.start()
    }

    // 页面加载完成后略作一帧缓冲再平滑淡出加载遮罩，避免黑屏或闪烁。
    LaunchedEffect(pageLoaded, loadProgress) {
        if (pageLoaded && loadProgress >= 100) {
            kotlinx.coroutines.delay(90)
            showLoadingOverlay = false
        }
    }

    // 超时兜底：即便异常/脚本慢加载，最多 3.5 秒自动撤掉遮罩，杜绝永久卡死。
    LaunchedEffect(pluginId, node.entryAsset) {
        kotlinx.coroutines.delay(3500)
        if (showLoadingOverlay) {
            showLoadingOverlay = false
        }
    }

    // 数据源每次刷新时主动推送最新快照给前端页面（唯一推送点，避免首屏重复推送）。
    LaunchedEffect(serializedData, pageLoaded, webViewRef) {
        val wv = webViewRef ?: return@LaunchedEffect
        if (!pageLoaded) return@LaunchedEffect
        val escaped = webStageJson.encodeToString(serializedData)
        wv.evaluateJavascript(
            "window.__lifehubReceiveData && window.__lifehubReceiveData(JSON.parse($escaped));",
            null,
        )
    }

    // 环境信息（安全区、软键盘高度、主题色、深浅色、字体缩放）变化时自动注入 CSS 变量并通知前端。
    LaunchedEffect(serializedEnv, pageLoaded, webViewRef) {
        val wv = webViewRef ?: return@LaunchedEffect
        if (!pageLoaded) return@LaunchedEffect
        val escaped = webStageJson.encodeToString(serializedEnv)
        wv.evaluateJavascript(
            "window.__lifehubReceiveEnv && window.__lifehubReceiveEnv(JSON.parse($escaped));",
            null,
        )
    }

    // 同步 WebView 底色（主题切换或页面底色变化时避免露白/闪黑）。
    LaunchedEffect(stageBgColor, webViewRef) {
        webViewRef?.setBackgroundColor(stageBgColor.toArgb())
    }

    // 仅 Debug 构建：监听本机 adb reverse 秒级热重载信号，触发 WebView 无感秒刷。
    val hotReloadConfig by DebugWebStageHotReload.config.collectAsState()
    val hotReloadNonce by DebugWebStageHotReload.reloadNonce.collectAsState()
    val hotReloadActive = BuildConfig.DEBUG && hotReloadConfig.matches(pluginId)
    var lastAppliedReloadNonce by remember { mutableIntStateOf(hotReloadNonce) }
    LaunchedEffect(hotReloadNonce, webViewRef) {
        if (!BuildConfig.DEBUG) return@LaunchedEffect
        val wv = webViewRef ?: return@LaunchedEffect
        if (hotReloadNonce != lastAppliedReloadNonce) {
            lastAppliedReloadNonce = hotReloadNonce
            pageLoaded = false
            wv.reload()
        }
    }

    // 联动宿主生命周期：退后台暂停 WebView 动画/定时器省电，回前台恢复并同步最新专注权限状态。
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            val wv = webViewRef ?: return@LifecycleEventObserver
            when (event) {
                Lifecycle.Event.ON_PAUSE -> wv.onPause()
                Lifecycle.Event.ON_RESUME -> {
                    wv.onResume()
                    val statusJson = HostFocusGuard.getStatusJson(localContext)
                    val escaped = webStageJson.encodeToString(statusJson)
                    wv.evaluateJavascript(
                        "window.__lifehubReceiveFocusEvent && window.__lifehubReceiveFocusEvent(JSON.parse($escaped));",
                        null,
                    )
                    val overlayJson = HostOverlayManager.getStatusJson(localContext)
                    val escapedOverlay = webStageJson.encodeToString(overlayJson)
                    wv.evaluateJavascript(
                        "window.__lifehubReceiveOverlayEvent && window.__lifehubReceiveOverlayEvent(JSON.parse($escapedOverlay));",
                        null,
                    )
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            mainHandler.removeCallbacksAndMessages(null)
            HostFocusGuard.releaseOnExit(hostActivity)
            val wv = webViewRef
            webViewRef = null
            wv?.apply {
                (parent as? ViewGroup)?.removeView(this)
                stopLoading()
                webChromeClient = null
                webViewClient = WebViewClient()
                loadUrl("about:blank")
                removeJavascriptInterface("_LifeHubNative")
                destroy()
            }
        }
    }

    val stageModifier = if (node.fullScreen) {
        Modifier.fillMaxSize()
    } else {
        val ratio = (node.aspectRatio ?: 1.1f).coerceIn(0.4f, 2.5f)
        Modifier
            .fillMaxWidth()
            .aspectRatio(ratio)
            .clip(RoundedCornerShape(18.dp))
    }

    Box(modifier = stageModifier) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context ->
                if (BuildConfig.DEBUG) {
                    runCatching { WebView.setWebContentsDebuggingEnabled(true) }
                }
                WebView(context).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                    setBackgroundColor(stageBgColor.toArgb())
                    overScrollMode = WebView.OVER_SCROLL_NEVER
                    settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = false
                        databaseEnabled = false
                        allowFileAccess = false
                        allowContentAccess = false
                        @Suppress("DEPRECATION")
                        allowFileAccessFromFileURLs = false
                        @Suppress("DEPRECATION")
                        allowUniversalAccessFromFileURLs = false
                        blockNetworkLoads = true
                        blockNetworkImage = false
                        cacheMode = WebSettings.LOAD_NO_CACHE
                        mediaPlaybackRequiresUserGesture = false
                        builtInZoomControls = false
                        displayZoomControls = false
                    }

                    val bridge = object {
                        @JavascriptInterface
                        fun callAction(actionId: String, paramsJson: String?) {
                            if (actionId.isBlank()) return
                            val params = parseJsStringMap(paramsJson)
                            mainHandler.post {
                                coroutineScope.launch {
                                    runCatching {
                                        currentTrigger(PluginAction.Host(actionId = actionId), params)
                                    }.onFailure { err ->
                                        Log.e(WEB_STAGE_LOG_TAG, "[$pluginId/${node.entryAsset}] callAction($actionId) failed", err)
                                    }
                                }
                            }
                        }

                        @JavascriptInterface
                        fun callActionWithCallback(requestId: Int, actionId: String, paramsJson: String?) {
                            if (actionId.isBlank()) {
                                val errPayload = encodeWebActionResult(PluginActionResult.Failure("动作名不能为空"))
                                val escaped = webStageJson.encodeToString(errPayload)
                                mainHandler.post {
                                    webViewRef?.evaluateJavascript(
                                        "window.__lifehubResolveAction && window.__lifehubResolveAction($requestId, JSON.parse($escaped));",
                                        null,
                                    )
                                }
                                return
                            }
                            val params = parseJsStringMap(paramsJson)
                            mainHandler.post {
                                coroutineScope.launch {
                                    val result = runCatching {
                                        currentTrigger(PluginAction.Host(actionId = actionId), params)
                                    }.getOrElse { err ->
                                        Log.e(WEB_STAGE_LOG_TAG, "[$pluginId/${node.entryAsset}] callActionAsync($actionId) failed", err)
                                        PluginActionResult.Failure(err.message ?: "动作执行失败")
                                    }
                                    val payloadJson = encodeWebActionResult(result)
                                    val escaped = webStageJson.encodeToString(payloadJson)
                                    webViewRef?.evaluateJavascript(
                                        "window.__lifehubResolveAction && window.__lifehubResolveAction($requestId, JSON.parse($escaped));",
                                        null,
                                    )
                                }
                            }
                        }

                        @JavascriptInterface
                        fun navigate(pageId: String, paramsJson: String?) {
                            if (pageId.isBlank()) return
                            val params = parseJsStringMap(paramsJson)
                            mainHandler.post {
                                coroutineScope.launch {
                                    runCatching {
                                        currentTrigger(PluginAction.Navigate(pageId = pageId), params)
                                    }.onFailure { err ->
                                        Log.e(WEB_STAGE_LOG_TAG, "[$pluginId/${node.entryAsset}] navigate($pageId) failed", err)
                                    }
                                }
                            }
                        }

                        @JavascriptInterface
                        fun getDataJson(): String = latestDataRef.json

                        @JavascriptInterface
                        fun getEnvJson(): String = latestEnvRef.json

                        @JavascriptInterface
                        fun setBackIntercept(enabled: Boolean) {
                            mainHandler.post {
                                backInterceptEnabled = enabled
                            }
                        }

                        @JavascriptInterface
                        fun onBackNotConsumed() {
                            mainHandler.post {
                                backInterceptEnabled = false
                                mainHandler.post {
                                    backDispatcher?.onBackPressed()
                                }
                            }
                        }

                        @JavascriptInterface
                        fun reportError(
                            kind: String?,
                            message: String?,
                            source: String?,
                            line: Int,
                            col: Int,
                            stack: String?,
                        ) {
                            val tagKind = kind?.ifBlank { "error" } ?: "error"
                            val src = source?.ifBlank { node.entryAsset } ?: node.entryAsset
                            val msg = message.orEmpty()
                            val detail = buildString {
                                append("[$pluginId/${node.entryAsset}] JS $tagKind at $src:$line:$col - $msg")
                                if (!stack.isNullOrBlank()) {
                                    append('\n')
                                    append(stack.take(1500))
                                }
                            }
                            Log.e(WEB_STAGE_LOG_TAG, detail)
                        }

                        @JavascriptInterface
                        fun haptic(style: String?) {
                            mainHandler.post {
                                val flag = when (style?.lowercase()) {
                                    "heavy", "confirm" -> HapticFeedbackConstants.LONG_PRESS
                                    "reject", "error" -> HapticFeedbackConstants.REJECT
                                    else -> HapticFeedbackConstants.KEYBOARD_TAP
                                }
                                webViewRef?.performHapticFeedback(flag)
                            }
                        }

                        @JavascriptInterface
                        fun pickMedia(mimeType: String?) {
                            val mime = mimeType?.takeIf { it.isNotBlank() } ?: "audio/*"
                            mainHandler.post {
                                runCatching { mediaPickerLauncher.launch(arrayOf(mime)) }
                            }
                        }

                        @JavascriptInterface
                        fun listMedia(): String = PluginUserMediaStore.listJson(localContext, pluginId)

                        @JavascriptInterface
                        fun deleteMedia(id: String?): Boolean {
                            val clean = id?.trim().orEmpty()
                            if (clean.isBlank()) return false
                            val deleted = PluginUserMediaStore.delete(localContext, pluginId, clean)
                            if (deleted) {
                                HostAmbientAudioManager.stopCustomTrack(localContext, pluginId, clean)
                            }
                            return deleted
                        }

                        @JavascriptInterface
                        fun renameMedia(id: String?, newName: String?): Boolean {
                            val cleanId = id?.trim().orEmpty()
                            val cleanName = newName?.trim().orEmpty()
                            if (cleanId.isBlank() || cleanName.isBlank()) return false
                            return PluginUserMediaStore.rename(localContext, pluginId, cleanId, cleanName)
                        }

                        @JavascriptInterface
                        fun audioSetMix(mixJson: String?) {
                            if (mixJson.isNullOrBlank()) return
                            HostAmbientAudioManager.updateMix(localContext, pluginId, mixJson)
                        }

                        @JavascriptInterface
                        fun audioPlayChime(kind: String?) {
                            HostAmbientAudioManager.playChime(localContext, kind?.ifBlank { "bell" } ?: "bell")
                        }

                        @JavascriptInterface
                        fun timerSync(timerJson: String?) {
                            if (timerJson.isNullOrBlank()) return
                            HostAmbientAudioManager.syncTimer(localContext, pluginId, timerJson)
                        }

                        @JavascriptInterface
                        fun audioGetState(): String = HostAmbientAudioManager.getStateJson()

                        @JavascriptInterface
                        fun focusGetStatus(): String = HostFocusGuard.getStatusJson(localContext)

                        @JavascriptInterface
                        fun focusRequestDndPermission() {
                            val act = hostActivity ?: return
                            mainHandler.post { HostFocusGuard.requestDndPermission(act) }
                        }

                        @JavascriptInterface
                        fun focusSetStrictMode(enabled: Boolean) {
                            val act = hostActivity ?: return
                            mainHandler.post {
                                val status = HostFocusGuard.setStrictMode(act, enabled)
                                val statusJson = webStageJson.encodeToString(status)
                                val escaped = webStageJson.encodeToString(statusJson)
                                webViewRef?.evaluateJavascript(
                                    "window.__lifehubReceiveFocusEvent && window.__lifehubReceiveFocusEvent(JSON.parse($escaped));",
                                    null,
                                )
                            }
                        }

                        @JavascriptInterface
                        fun setKeepScreenOn(enabled: Boolean) {
                            val act = hostActivity ?: return
                            mainHandler.post { HostFocusGuard.setKeepScreenOn(act, enabled) }
                        }

                        @JavascriptInterface
                        fun overlayGetStatus(): String = HostOverlayManager.getStatusJson(localContext)

                        @JavascriptInterface
                        fun overlayRequestPermission() {
                            val act = hostActivity ?: return
                            mainHandler.post { HostOverlayManager.requestPermission(act) }
                        }

                        @JavascriptInterface
                        fun overlayUpdate(specJson: String?) {
                            if (specJson.isNullOrBlank()) return
                            HostOverlayManager.update(localContext, pluginId, specJson)
                        }

                        @JavascriptInterface
                        fun overlayHide() {
                            HostOverlayManager.hide(pluginId)
                        }
                    }
                    addJavascriptInterface(bridge, "_LifeHubNative")

                    webChromeClient = object : WebChromeClient() {
                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                            super.onProgressChanged(view, newProgress)
                            // onProgressChanged 已在主线程，且单调递增，避免把旧进度 post 到 onPageFinished 之后导致遮罩卡死。
                            if (!pageLoaded) {
                                loadProgress = maxOf(loadProgress, newProgress.coerceIn(10, 100))
                            }
                        }

                        override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                            if (consoleMessage == null) return super.onConsoleMessage(null)
                            val line = "[$pluginId/${node.entryAsset}] ${consoleMessage.sourceId()}:${consoleMessage.lineNumber()} ${consoleMessage.message()}"
                            when (consoleMessage.messageLevel()) {
                                ConsoleMessage.MessageLevel.ERROR -> Log.e(WEB_STAGE_LOG_TAG, line)
                                ConsoleMessage.MessageLevel.WARNING -> Log.w(WEB_STAGE_LOG_TAG, line)
                                ConsoleMessage.MessageLevel.LOG -> Log.i(WEB_STAGE_LOG_TAG, line)
                                else -> Log.d(WEB_STAGE_LOG_TAG, line)
                            }
                            return true
                        }
                    }

                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: WebResourceRequest?,
                        ): Boolean {
                            val host = request?.url?.host
                            // 拦截一切外部导航，防止跳出离线沙箱。
                            return host != WEB_STAGE_HOST
                        }

                        override fun shouldInterceptRequest(
                            view: WebView?,
                            request: WebResourceRequest?,
                        ): WebResourceResponse {
                            val uri = request?.url
                            if (uri == null || uri.scheme != "https" || uri.host != WEB_STAGE_HOST) {
                                return forbiddenWebResponse()
                            }
                            val relPath = uri.path?.trimStart('/').orEmpty()
                            if (relPath.startsWith("_user/")) {
                                val fileName = relPath.removePrefix("_user/")
                                val file = PluginUserMediaStore.resolveFile(localContext, pluginId, fileName)
                                    ?: return notFoundWebResponse()
                                val mime = guessWebMimeType(fileName)
                                val rangeHeader = request.requestHeaders?.entries
                                    ?.firstOrNull { it.key.equals("Range", ignoreCase = true) }
                                    ?.value
                                return runCatching {
                                    buildRangeFileResponse(file, mime, rangeHeader)
                                }.getOrElse { notFoundWebResponse() }
                            }
                            val bytes = (
                                if (BuildConfig.DEBUG) {
                                    DebugWebStageHotReload.fetchAssetBytesIfEnabled(pluginId, relPath)
                                } else {
                                    null
                                }
                                ) ?: artRepository.readWebAssetSync(pluginId, relPath)
                                ?: return notFoundWebResponse()
                            val mime = guessWebMimeType(relPath)
                            val encoding = if (mime.startsWith("text/") || mime.contains("javascript") || mime.contains("json") || mime.contains("svg")) {
                                "UTF-8"
                            } else {
                                null
                            }
                            // 对主文档 HTML 在 <head> 最前注入 Bridge 引导脚本，确保页面内联脚本执行时 window.LifeHub 已就绪。
                            val finalBytes = if (mime == "text/html") {
                                injectBridgeIntoHtml(bytes)
                            } else {
                                bytes
                            }
                            return WebResourceResponse(mime, encoding, ByteArrayInputStream(finalBytes))
                        }

                        override fun onReceivedError(
                            view: WebView?,
                            request: WebResourceRequest?,
                            error: WebResourceError?,
                        ) {
                            super.onReceivedError(view, request, error)
                            if (request?.isForMainFrame == true) {
                                pageLoaded = true
                                loadProgress = 100
                                showLoadingOverlay = false
                            }
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            super.onPageFinished(view, url)
                            view?.evaluateJavascript(BRIDGE_BOOTSTRAP_JS, null)
                            pageLoaded = true
                            loadProgress = 100
                        }
                    }

                    val cleanEntry = node.entryAsset.trimStart('/')
                    loadUrl("$WEB_STAGE_ORIGIN$cleanEntry")
                    webViewRef = this
                }
            },
        )

        val animatedProgress by animateFloatAsState(
            targetValue = (loadProgress / 100f).coerceIn(0.08f, 1f),
            animationSpec = tween(durationMillis = 180),
            label = "webStageLoadProgress",
        )
        AnimatedVisibility(
            visible = showLoadingOverlay,
            exit = fadeOut(animationSpec = tween(durationMillis = 220)),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(stageBgColor),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier.padding(horizontal = 32.dp),
                ) {
                    Text(
                        text = "正在展开场景…",
                        style = MaterialTheme.typography.titleSmall,
                        color = overlayTitleColor,
                    )
                    LinearProgressIndicator(
                        progress = { animatedProgress },
                        modifier = Modifier
                            .width(200.dp)
                            .height(5.dp)
                            .clip(RoundedCornerShape(999.dp)),
                        color = overlayProgressColor,
                        trackColor = overlayTrackColor,
                        strokeCap = StrokeCap.Round,
                    )
                    Text(
                        text = "${loadProgress.coerceIn(0, 100)}%",
                        style = MaterialTheme.typography.labelSmall,
                        color = overlaySubtitleColor,
                    )
                }
            }
        }

        if (hotReloadActive) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(10.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(ComposeColor(0xCC1B1815))
                    .clickable { DebugWebStageHotReload.triggerReload() }
                    .padding(horizontal = 10.dp, vertical = 5.dp),
            ) {
                Text(
                    text = "HOT RELOAD · 点此刷新",
                    style = MaterialTheme.typography.labelSmall,
                    color = ComposeColor(0xFFF3D27A),
                )
            }
        }
    }
}

private fun parseJsStringMap(raw: String?): Map<String, String> {
    if (raw.isNullOrBlank()) return emptyMap()
    return runCatching {
        val obj = webStageJson.parseToJsonElement(raw).jsonObject
        buildMap {
            obj.forEach { (k, v) ->
                if (v is JsonPrimitive) {
                    v.contentOrNull?.let { put(k, it) }
                } else {
                    put(k, v.toString())
                }
            }
        }
    }.getOrDefault(emptyMap())
}

private fun guessWebMimeType(path: String): String = when (path.substringAfterLast('.', "").lowercase()) {
    "html" -> "text/html"
    "css" -> "text/css"
    "js" -> "application/javascript"
    "json" -> "application/json"
    "svg" -> "image/svg+xml"
    "png" -> "image/png"
    "webp" -> "image/webp"
    "jpg", "jpeg" -> "image/jpeg"
    "gif" -> "image/gif"
    "heic", "heif" -> "image/heic"
    "avif" -> "image/avif"
    "woff2" -> "font/woff2"
    "wav" -> "audio/wav"
    "ogg" -> "audio/ogg"
    "mp3" -> "audio/mpeg"
    "m4a" -> "audio/mp4"
    "aac" -> "audio/aac"
    "flac" -> "audio/flac"
    "opus" -> "audio/opus"
    else -> "application/octet-stream"
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private fun forbiddenWebResponse(): WebResourceResponse = WebResourceResponse(
    "text/plain",
    "UTF-8",
    403,
    "Forbidden",
    emptyMap(),
    ByteArrayInputStream(ByteArray(0)),
)

private fun notFoundWebResponse(): WebResourceResponse = WebResourceResponse(
    "text/plain",
    "UTF-8",
    404,
    "Not Found",
    emptyMap(),
    ByteArrayInputStream(ByteArray(0)),
)

@Serializable
internal data class WebStageEnv(
    val isDark: Boolean,
    val safeTop: Int,
    val safeBottom: Int,
    val imeBottom: Int,
    val fontScale: Float,
    val bg: String,
    val surface: String,
    val surfaceVariant: String,
    val primary: String,
    val onPrimary: String,
    val onSurface: String,
    val outline: String,
)

@Serializable
internal data class WebActionCallbackPayload(
    val ok: Boolean,
    val kind: String,
    val message: String? = null,
    val pageId: String? = null,
    val sourceIds: List<String> = emptyList(),
    val append: Boolean = false,
)

internal fun resolveStageBackgroundColor(
    hex: String?,
    fallback: ComposeColor,
): ComposeColor {
    if (hex.isNullOrBlank()) return fallback
    return runCatching { ComposeColor(Color.parseColor(hex.trim())) }.getOrDefault(fallback)
}

internal fun ComposeColor.toHexRgb(): String {
    val rgb = toArgb() and 0x00FFFFFF
    return String.format("#%06X", rgb)
}

internal fun encodeWebActionResult(result: PluginActionResult): String {
    val payload = when (result) {
        PluginActionResult.Success -> WebActionCallbackPayload(
            ok = true,
            kind = "success",
        )
        is PluginActionResult.ShowMessage -> WebActionCallbackPayload(
            ok = true,
            kind = "message",
            message = result.message,
        )
        is PluginActionResult.Navigate -> WebActionCallbackPayload(
            ok = true,
            kind = "navigate",
            pageId = result.pageId,
        )
        is PluginActionResult.Refresh -> WebActionCallbackPayload(
            ok = true,
            kind = "refresh",
            message = result.message,
            sourceIds = result.sourceIds,
            append = result.append,
        )
        is PluginActionResult.ExportImage -> WebActionCallbackPayload(
            ok = true,
            kind = "export_image",
        )
        is PluginActionResult.RequestQrScan -> WebActionCallbackPayload(
            ok = true,
            kind = "request_qr_scan",
        )
        is PluginActionResult.Failure -> WebActionCallbackPayload(
            ok = false,
            kind = "failure",
            message = result.message,
        )
    }
    return webStageJson.encodeToString(payload)
}

private const val BRIDGE_BOOTSTRAP_JS = """
(function() {
  if (window.LifeHub && window.LifeHub.__ready) return;
  const listeners = [];
  const mediaListeners = [];
  const focusListeners = [];
  const overlayListeners = [];
  const envListeners = [];
  const backListeners = [];
  const pendingActions = {};
  let nextActionReqId = 1;

  function reportJsError(kind, err, source, line, col) {
    try {
      if (!window._LifeHubNative || !window._LifeHubNative.reportError) return;
      const msg = (err && err.message) ? String(err.message) : String(err || '');
      const stack = (err && err.stack) ? String(err.stack) : '';
      window._LifeHubNative.reportError(
        String(kind || 'error'),
        msg,
        String(source || ''),
        Number(line || 0),
        Number(col || 0),
        stack
      );
    } catch (_) {}
  }

  function applyEnvCssVars(env) {
    if (!env || !document.documentElement) return;
    const root = document.documentElement;
    root.dataset.lhTheme = env.isDark ? 'dark' : 'light';
    const s = root.style;
    s.setProperty('--lh-safe-top', (env.safeTop || 0) + 'px');
    s.setProperty('--lh-safe-bottom', (env.safeBottom || 0) + 'px');
    s.setProperty('--lh-ime-bottom', (env.imeBottom || 0) + 'px');
    s.setProperty('--lh-font-scale', String(env.fontScale || 1));
    if (env.bg) s.setProperty('--lh-bg', env.bg);
    if (env.surface) s.setProperty('--lh-surface', env.surface);
    if (env.surfaceVariant) s.setProperty('--lh-surface-variant', env.surfaceVariant);
    if (env.primary) s.setProperty('--lh-primary', env.primary);
    if (env.onPrimary) s.setProperty('--lh-on-primary', env.onPrimary);
    if (env.onSurface) s.setProperty('--lh-on-surface', env.onSurface);
    if (env.outline) s.setProperty('--lh-outline', env.outline);
  }

  window.addEventListener('error', function(ev) {
    reportJsError('runtime', ev.error || ev.message, ev.filename, ev.lineno, ev.colno);
  });
  window.addEventListener('unhandledrejection', function(ev) {
    reportJsError('unhandledrejection', ev.reason, '', 0, 0);
  });

  window.LifeHub = {
    __ready: true,
    callAction: function(actionId, params) {
      if (!window._LifeHubNative) return;
      window._LifeHubNative.callAction(String(actionId || ''), JSON.stringify(params || {}));
    },
    callActionAsync: function(actionId, params) {
      return new Promise(function(resolve) {
        if (!window._LifeHubNative || !window._LifeHubNative.callActionWithCallback) {
          resolve({ ok: false, kind: 'unavailable', message: '桥接未就绪' });
          return;
        }
        const reqId = nextActionReqId++;
        const timer = setTimeout(function() {
          if (pendingActions[reqId]) {
            delete pendingActions[reqId];
            resolve({ ok: false, kind: 'timeout', message: '动作执行超时' });
          }
        }, 30000);
        pendingActions[reqId] = function(res) {
          clearTimeout(timer);
          resolve(res);
        };
        try {
          window._LifeHubNative.callActionWithCallback(
            reqId,
            String(actionId || ''),
            JSON.stringify(params || {})
          );
        } catch (e) {
          clearTimeout(timer);
          delete pendingActions[reqId];
          reportJsError('bridge', e, 'callActionAsync', 0, 0);
          resolve({ ok: false, kind: 'failure', message: String((e && e.message) || e || '调用失败') });
        }
      });
    },
    navigate: function(pageId, params) {
      if (!window._LifeHubNative) return;
      window._LifeHubNative.navigate(String(pageId || ''), JSON.stringify(params || {}));
    },
    haptic: function(style) {
      if (!window._LifeHubNative) return;
      window._LifeHubNative.haptic(String(style || 'light'));
    },
    getData: function() {
      if (!window._LifeHubNative) return null;
      try { return JSON.parse(window._LifeHubNative.getDataJson()); } catch (e) {
        reportJsError('parse', e, 'getData', 0, 0);
        return null;
      }
    },
    getWebPayload: function() {
      const d = window.LifeHub.getData();
      if (!d || d.webPayload == null) return null;
      if (typeof d.webPayload !== 'string') return d.webPayload;
      try { return JSON.parse(d.webPayload); } catch (_) { return d.webPayload; }
    },
    onData: function(fn) {
      if (typeof fn === 'function') listeners.push(fn);
    },
    getEnv: function() {
      if (!window._LifeHubNative || !window._LifeHubNative.getEnvJson) return null;
      try { return JSON.parse(window._LifeHubNative.getEnvJson()); } catch (e) {
        reportJsError('parse', e, 'getEnv', 0, 0);
        return null;
      }
    },
    onEnvChange: function(fn) {
      if (typeof fn === 'function') envListeners.push(fn);
    },
    setBackIntercept: function(enabled) {
      if (!window._LifeHubNative || !window._LifeHubNative.setBackIntercept) return;
      window._LifeHubNative.setBackIntercept(!!enabled);
    },
    onBackPress: function(fn) {
      if (typeof fn === 'function') backListeners.push(fn);
    },
    pickMedia: function(mimeType) {
      if (!window._LifeHubNative || !window._LifeHubNative.pickMedia) return;
      window._LifeHubNative.pickMedia(String(mimeType || 'audio/*'));
    },
    listMedia: function() {
      if (!window._LifeHubNative || !window._LifeHubNative.listMedia) return [];
      try { return JSON.parse(window._LifeHubNative.listMedia()); } catch (e) { return []; }
    },
    deleteMedia: function(id) {
      if (!window._LifeHubNative || !window._LifeHubNative.deleteMedia) return false;
      return !!window._LifeHubNative.deleteMedia(String(id || ''));
    },
    renameMedia: function(id, newName) {
      if (!window._LifeHubNative || !window._LifeHubNative.renameMedia) return false;
      return !!window._LifeHubNative.renameMedia(String(id || ''), String(newName || ''));
    },
    onMediaEvent: function(fn) {
      if (typeof fn === 'function') mediaListeners.push(fn);
    },
    audioSetMix: function(mix) {
      if (!window._LifeHubNative || !window._LifeHubNative.audioSetMix) return;
      window._LifeHubNative.audioSetMix(JSON.stringify(mix || {}));
    },
    audioPlayChime: function(kind) {
      if (!window._LifeHubNative || !window._LifeHubNative.audioPlayChime) return;
      window._LifeHubNative.audioPlayChime(String(kind || 'bell'));
    },
    timerSync: function(state) {
      if (!window._LifeHubNative || !window._LifeHubNative.timerSync) return;
      window._LifeHubNative.timerSync(JSON.stringify(state || {}));
    },
    audioGetState: function() {
      if (!window._LifeHubNative || !window._LifeHubNative.audioGetState) return null;
      try { return JSON.parse(window._LifeHubNative.audioGetState()); } catch (e) { return null; }
    },
    focusGetStatus: function() {
      if (!window._LifeHubNative || !window._LifeHubNative.focusGetStatus) return null;
      try { return JSON.parse(window._LifeHubNative.focusGetStatus()); } catch (e) { return null; }
    },
    focusRequestDndPermission: function() {
      if (!window._LifeHubNative || !window._LifeHubNative.focusRequestDndPermission) return;
      window._LifeHubNative.focusRequestDndPermission();
    },
    focusSetStrictMode: function(enabled) {
      if (!window._LifeHubNative || !window._LifeHubNative.focusSetStrictMode) return;
      window._LifeHubNative.focusSetStrictMode(!!enabled);
    },
    onFocusEvent: function(fn) {
      if (typeof fn === 'function') focusListeners.push(fn);
    },
    setKeepScreenOn: function(enabled) {
      if (!window._LifeHubNative || !window._LifeHubNative.setKeepScreenOn) return;
      window._LifeHubNative.setKeepScreenOn(!!enabled);
    },
    overlayGetStatus: function() {
      if (!window._LifeHubNative || !window._LifeHubNative.overlayGetStatus) return null;
      try { return JSON.parse(window._LifeHubNative.overlayGetStatus()); } catch (e) { return null; }
    },
    overlayRequestPermission: function() {
      if (!window._LifeHubNative || !window._LifeHubNative.overlayRequestPermission) return;
      window._LifeHubNative.overlayRequestPermission();
    },
    overlayUpdate: function(spec) {
      if (!window._LifeHubNative || !window._LifeHubNative.overlayUpdate) return;
      window._LifeHubNative.overlayUpdate(JSON.stringify(spec || {}));
    },
    overlayHide: function() {
      if (!window._LifeHubNative || !window._LifeHubNative.overlayHide) return;
      window._LifeHubNative.overlayHide();
    },
    onOverlayEvent: function(fn) {
      if (typeof fn === 'function') overlayListeners.push(fn);
    }
  };
  window.__lifehubResolveAction = function(reqId, res) {
    const cb = pendingActions[reqId];
    if (cb) {
      delete pendingActions[reqId];
      try { cb(res); } catch (e) { reportJsError('callback', e, 'callActionAsync', 0, 0); }
    }
  };
  window.__lifehubReceiveData = function(data) {
    listeners.forEach(function(fn) {
      try { fn(data); } catch (e) { reportJsError('listener', e, 'onData', 0, 0); }
    });
    window.dispatchEvent(new CustomEvent('lifehub:data', { detail: data }));
  };
  window.__lifehubReceiveEnv = function(env) {
    applyEnvCssVars(env);
    envListeners.forEach(function(fn) {
      try { fn(env); } catch (e) { reportJsError('listener', e, 'onEnvChange', 0, 0); }
    });
    window.dispatchEvent(new CustomEvent('lifehub:env', { detail: env }));
  };
  window.__lifehubDispatchBack = function() {
    let consumed = false;
    for (let i = backListeners.length - 1; i >= 0; i--) {
      try {
        if (backListeners[i]() === true) {
          consumed = true;
          break;
        }
      } catch (e) {
        reportJsError('listener', e, 'onBackPress', 0, 0);
      }
    }
    if (!consumed) {
      const ev = new CustomEvent('lifehub:back', { cancelable: true });
      window.dispatchEvent(ev);
      if (ev.defaultPrevented) consumed = true;
    }
    if (!consumed && window._LifeHubNative && window._LifeHubNative.onBackNotConsumed) {
      window._LifeHubNative.onBackNotConsumed();
    }
  };
  window.__lifehubReceiveMediaEvent = function(ev) {
    mediaListeners.forEach(function(fn) {
      try { fn(ev); } catch (e) { reportJsError('listener', e, 'onMediaEvent', 0, 0); }
    });
    window.dispatchEvent(new CustomEvent('lifehub:media', { detail: ev }));
  };
  window.__lifehubReceiveFocusEvent = function(st) {
    focusListeners.forEach(function(fn) {
      try { fn(st); } catch (e) { reportJsError('listener', e, 'onFocusEvent', 0, 0); }
    });
    window.dispatchEvent(new CustomEvent('lifehub:focus', { detail: st }));
  };
  window.__lifehubReceiveOverlayEvent = function(st) {
    overlayListeners.forEach(function(fn) {
      try { fn(st); } catch (e) { reportJsError('listener', e, 'onOverlayEvent', 0, 0); }
    });
    window.dispatchEvent(new CustomEvent('lifehub:overlay', { detail: st }));
  };

  // 立即尝试应用初始环境 CSS 变量，减少首帧主题/安全区跳变。
  try {
    const initialEnv = window.LifeHub.getEnv();
    if (initialEnv) applyEnvCssVars(initialEnv);
  } catch (_) {}
})();
"""

private fun injectBridgeIntoHtml(bytes: ByteArray): ByteArray {
    val html = bytes.toString(Charsets.UTF_8)
    val scriptTag = "<script>$BRIDGE_BOOTSTRAP_JS</script>"
    val headIdx = html.indexOf("<head>", ignoreCase = true)
    val injected = when {
        headIdx >= 0 -> {
            val insertAt = headIdx + "<head>".length
            html.substring(0, insertAt) + scriptTag + html.substring(insertAt)
        }
        else -> scriptTag + html
    }
    return injected.toByteArray(Charsets.UTF_8)
}

/** 支持 HTTP Range 字节分段读取，确保 WebView 内 <audio> 标签可准确读取总时长并自由拖动进度。 */
private fun buildRangeFileResponse(
    file: File,
    mimeType: String,
    rangeHeader: String?,
): WebResourceResponse {
    val totalLength = file.length()
    if (rangeHeader.isNullOrBlank() || !rangeHeader.startsWith("bytes=") || totalLength <= 0L) {
        return WebResourceResponse(
            mimeType,
            null,
            200,
            "OK",
            mapOf(
                "Accept-Ranges" to "bytes",
                "Content-Length" to totalLength.toString(),
            ),
            FileInputStream(file),
        )
    }
    val rangeSpec = rangeHeader.removePrefix("bytes=").substringBefore(',').trim()
    val parts = rangeSpec.split('-', limit = 2)
    val start = parts.getOrNull(0)?.toLongOrNull()?.coerceIn(0L, totalLength - 1L) ?: 0L
    val end = parts.getOrNull(1)?.toLongOrNull()?.coerceIn(start, totalLength - 1L) ?: (totalLength - 1L)
    val contentLength = (end - start + 1L).coerceAtLeast(0L)
    val raf = RandomAccessFile(file, "r")
    raf.seek(start)
    val boundedStream = object : InputStream() {
        private var remaining = contentLength
        override fun read(): Int {
            if (remaining <= 0L) return -1
            val b = raf.read()
            if (b >= 0) remaining--
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (remaining <= 0L) return -1
            val toRead = minOf(len.toLong(), remaining).toInt()
            val n = raf.read(b, off, toRead)
            if (n > 0) remaining -= n
            return n
        }

        override fun close() {
            raf.close()
        }
    }
    return WebResourceResponse(
        mimeType,
        null,
        206,
        "Partial Content",
        mapOf(
            "Accept-Ranges" to "bytes",
            "Content-Range" to "bytes $start-$end/$totalLength",
            "Content-Length" to contentLength.toString(),
        ),
        boundedStream,
    )
}
