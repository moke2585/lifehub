package com.lifehub.app.render

import android.annotation.SuppressLint
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.lifehub.app.plugin.art.LocalPluginArtRepository
import com.lifehub.pluginapi.PluginAction
import com.lifehub.pluginapi.PluginDataResult
import com.lifehub.pluginapi.PluginNode
import java.io.ByteArrayInputStream
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

private const val WEB_STAGE_HOST = "plugin.lifehub.local"
private const val WEB_STAGE_ORIGIN = "https://$WEB_STAGE_HOST/"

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
    onRegionTrigger: (PluginAction, Map<String, String>) -> Unit,
) {
    val artRepository = LocalPluginArtRepository.current
    val identity = LocalPluginRenderIdentity.current
    val pluginId = identity?.pluginId.orEmpty()
    val currentTrigger by rememberUpdatedState(onRegionTrigger)
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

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

    // 页面加载完成后略作一帧缓冲再平滑淡出加载遮罩，避免黑屏或闪烁。
    LaunchedEffect(pageLoaded, loadProgress) {
        if (pageLoaded && loadProgress >= 100) {
            kotlinx.coroutines.delay(90)
            showLoadingOverlay = false
        }
    }

    // 数据源每次刷新时主动推送最新快照给前端页面。
    LaunchedEffect(serializedData, pageLoaded, webViewRef) {
        val wv = webViewRef ?: return@LaunchedEffect
        if (!pageLoaded) return@LaunchedEffect
        val escaped = webStageJson.encodeToString(serializedData)
        wv.evaluateJavascript(
            "window.__lifehubReceiveData && window.__lifehubReceiveData(JSON.parse($escaped));",
            null,
        )
    }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.apply {
                stopLoading()
                removeJavascriptInterface("_LifeHubNative")
                destroy()
            }
            webViewRef = null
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
                WebView(context).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                    setBackgroundColor(Color.parseColor("#14110F"))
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
                                currentTrigger(PluginAction.Host(actionId = actionId), params)
                            }
                        }

                        @JavascriptInterface
                        fun navigate(pageId: String, paramsJson: String?) {
                            if (pageId.isBlank()) return
                            val params = parseJsStringMap(paramsJson)
                            mainHandler.post {
                                currentTrigger(PluginAction.Navigate(pageId = pageId), params)
                            }
                        }

                        @JavascriptInterface
                        fun getDataJson(): String = latestDataRef.json

                        @JavascriptInterface
                        fun haptic(style: String?) {
                            mainHandler.post {
                                val flag = when (style?.lowercase()) {
                                    "heavy", "confirm" -> HapticFeedbackConstants.LONG_PRESS
                                    "reject", "error" -> HapticFeedbackConstants.REJECT
                                    else -> HapticFeedbackConstants.KEYBOARD_TAP
                                }
                                performHapticFeedback(flag)
                            }
                        }
                    }
                    addJavascriptInterface(bridge, "_LifeHubNative")

                    webChromeClient = object : WebChromeClient() {
                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                            super.onProgressChanged(view, newProgress)
                            mainHandler.post {
                                loadProgress = newProgress.coerceIn(10, 100)
                            }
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
                            val bytes = artRepository.readWebAssetSync(pluginId, relPath)
                                ?: return notFoundWebResponse()
                            val mime = guessWebMimeType(relPath)
                            val encoding = if (mime.startsWith("text/") || mime.contains("javascript") || mime.contains("json") || mime.contains("svg")) {
                                "UTF-8"
                            } else {
                                null
                            }
                            return WebResourceResponse(mime, encoding, ByteArrayInputStream(bytes))
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            super.onPageFinished(view, url)
                            view?.evaluateJavascript(BRIDGE_BOOTSTRAP_JS, null)
                            pageLoaded = true
                            loadProgress = 100
                            val escaped = webStageJson.encodeToString(latestDataRef.json)
                            view?.evaluateJavascript(
                                "window.__lifehubReceiveData && window.__lifehubReceiveData(JSON.parse($escaped));",
                                null,
                            )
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
                    .background(ComposeColor(0xFF14110F)),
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
                        color = ComposeColor(0xFFF3E7CE),
                    )
                    LinearProgressIndicator(
                        progress = { animatedProgress },
                        modifier = Modifier
                            .width(200.dp)
                            .height(5.dp)
                            .clip(RoundedCornerShape(999.dp)),
                        color = ComposeColor(0xFFD4A64A),
                        trackColor = ComposeColor(0x33D4A64A),
                        strokeCap = StrokeCap.Round,
                    )
                    Text(
                        text = "${loadProgress.coerceIn(0, 100)}%",
                        style = MaterialTheme.typography.labelSmall,
                        color = ComposeColor(0xFFAFA291),
                    )
                }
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
    "woff2" -> "font/woff2"
    "wav" -> "audio/wav"
    "ogg" -> "audio/ogg"
    "mp3" -> "audio/mpeg"
    else -> "application/octet-stream"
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

private const val BRIDGE_BOOTSTRAP_JS = """
(function() {
  if (window.LifeHub && window.LifeHub.__ready) return;
  const listeners = [];
  window.LifeHub = {
    __ready: true,
    callAction: function(actionId, params) {
      if (!window._LifeHubNative) return;
      window._LifeHubNative.callAction(String(actionId || ''), JSON.stringify(params || {}));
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
      try { return JSON.parse(window._LifeHubNative.getDataJson()); } catch (e) { return null; }
    },
    onData: function(fn) {
      if (typeof fn === 'function') listeners.push(fn);
    }
  };
  window.__lifehubReceiveData = function(data) {
    listeners.forEach(function(fn) { try { fn(data); } catch (e) {} });
    window.dispatchEvent(new CustomEvent('lifehub:data', { detail: data }));
  };
})();
"""
