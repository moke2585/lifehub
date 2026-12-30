package com.lifehub.app.host.overlay

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.lifehub.app.MainActivity
import com.lifehub.app.core.AppLog
import com.lifehub.app.host.HostNotificationSender
import kotlin.math.abs
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * 宿主通用悬浮窗胶囊控制器（完全插件无关）。
 *
 * 供番茄钟、倒计时、快捷工具等任意插件调用：
 * - 支持「切后台自动浮出 / 全局常驻」两种模式；
 * - 支持原生每秒倒计时走表（即使插件 WebView 已退后台暂停，倒计时仍精准更新）；
 * - 支持自由拖动、松手自动贴边、轻点一键回到对应插件页、点关闭按钮隐藏。
 */
object HostOverlayManager {

    @Serializable
    data class OverlaySpec(
        val visible: Boolean = false,
        val pluginId: String = "",
        val title: String = "",
        val subtitle: String = "",
        val emoji: String = "",
        val endEpochMs: Long = 0L,
        val running: Boolean = false,
        val accentColor: String = "#D94C38",
        val bgColor: String = "#FBE1AC",
        val borderColor: String = "#3C1B0C",
        val textColor: String = "#3C1B0C",
        val autoOnBackground: Boolean = true,
    )

    @Serializable
    data class OverlayStatus(
        val granted: Boolean,
        val showing: Boolean,
        val enabled: Boolean,
        val autoOnBackground: Boolean,
    )

    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var appInForeground: Boolean = true

    @Volatile
    private var currentSpec: OverlaySpec = OverlaySpec()

    @Volatile
    private var dismissedForCurrentSession: Boolean = false

    private var startedActivities = 0
    private var lifecycleRegistered = false

    // 以下字段仅在主线程访问
    private var overlayView: View? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var emojiView: TextView? = null
    private var titleView: TextView? = null
    private var subtitleView: TextView? = null
    private var dotView: View? = null
    private var tickerScheduled = false

    private val tickerRunnable = object : Runnable {
        override fun run() {
            if (overlayView == null) {
                tickerScheduled = false
                return
            }
            refreshOverlayTexts()
            val spec = currentSpec
            if (spec.running && spec.endEpochMs > System.currentTimeMillis()) {
                mainHandler.postDelayed(this, 500L)
            } else {
                tickerScheduled = false
            }
        }
    }

    fun init(application: Application) {
        appContext = application.applicationContext
        if (lifecycleRegistered) return
        lifecycleRegistered = true
        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                startedActivities++
                if (!appInForeground) {
                    appInForeground = true
                    mainHandler.post { reconcileVisibility() }
                }
            }

            override fun onActivityStopped(activity: Activity) {
                startedActivities = (startedActivities - 1).coerceAtLeast(0)
                if (startedActivities == 0 && appInForeground) {
                    appInForeground = false
                    dismissedForCurrentSession = false
                    mainHandler.post { reconcileVisibility() }
                }
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }

    fun isPermissionGranted(context: Context): Boolean =
        runCatching { Settings.canDrawOverlays(context) }.getOrDefault(false)

    fun requestPermission(activity: Activity) {
        runCatching {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${activity.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            activity.startActivity(intent)
        }
    }

    fun getStatus(context: Context): OverlayStatus = OverlayStatus(
        granted = isPermissionGranted(context),
        showing = overlayView != null,
        enabled = currentSpec.visible,
        autoOnBackground = currentSpec.autoOnBackground,
    )

    fun getStatusJson(context: Context): String =
        runCatching { json.encodeToString(getStatus(context)) }.getOrDefault("{}")

    fun update(context: Context, pluginId: String, specJson: String) {
        val ctx = context.applicationContext
        appContext = ctx
        val parsed = runCatching { json.decodeFromString<OverlaySpec>(specJson) }.getOrNull() ?: return
        val normalized = parsed.copy(pluginId = parsed.pluginId.ifBlank { pluginId })
        mainHandler.post {
            if (normalized.visible && !currentSpec.visible) {
                dismissedForCurrentSession = false
            }
            currentSpec = normalized
            reconcileVisibility()
        }
    }

    fun hide(pluginId: String? = null) {
        mainHandler.post {
            if (pluginId != null && currentSpec.pluginId.isNotBlank() && currentSpec.pluginId != pluginId) {
                return@post
            }
            currentSpec = OverlaySpec()
            dismissedForCurrentSession = false
            removeOverlayView()
        }
    }

    /** 后台计时器到点自动衔接下一阶段（如专注结束自动进入休息）时，无缝更新悬浮窗内容。 */
    internal fun applyAutoTransition(
        pluginId: String,
        emoji: String,
        subtitle: String,
        endEpochMs: Long,
        running: Boolean,
        accentColor: String,
        bgColor: String,
    ) {
        mainHandler.post {
            val cur = currentSpec
            if (!cur.visible) return@post
            if (cur.pluginId.isNotBlank() && cur.pluginId != pluginId) return@post
            currentSpec = cur.copy(
                emoji = emoji.ifBlank { cur.emoji },
                subtitle = subtitle.ifBlank { cur.subtitle },
                endEpochMs = endEpochMs,
                running = running,
                accentColor = accentColor.ifBlank { cur.accentColor },
                bgColor = bgColor.ifBlank { cur.bgColor },
            )
            reconcileVisibility()
        }
    }

    private fun reconcileVisibility() {
        val ctx = appContext ?: return
        val spec = currentSpec
        val shouldShow = spec.visible &&
            !dismissedForCurrentSession &&
            isPermissionGranted(ctx) &&
            (!spec.autoOnBackground || !appInForeground)

        if (shouldShow) {
            ensureOverlayView(ctx)
            applyStyleAndTexts()
            ensureTicker()
        } else {
            removeOverlayView()
        }
    }

    private fun ensureOverlayView(context: Context) {
        if (overlayView != null) return
        val wm = context.getSystemService(WindowManager::class.java) ?: return
        val density = context.resources.displayMetrics.density
        val dp = { v: Float -> (v * density + 0.5f).toInt() }

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(11f), dp(7f), dp(8f), dp(7f))
            elevation = dp(8f).toFloat()
        }

        val dot = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(8f), dp(8f)).apply {
                marginEnd = dp(6f)
            }
        }
        dotView = dot

        val emoji = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginEnd = dp(5f)
            }
        }
        emojiView = emoji

        val textCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val title = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            includeFontPadding = false
        }
        titleView = title

        val subtitle = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.DEFAULT_BOLD
            includeFontPadding = false
        }
        subtitleView = subtitle

        textCol.addView(title)
        textCol.addView(subtitle)

        val closeBtn = TextView(context).apply {
            text = "×"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(7f), dp(2f), dp(4f), dp(2f))
            setOnClickListener {
                dismissedForCurrentSession = true
                removeOverlayView()
            }
        }

        root.addView(dot)
        root.addView(emoji)
        root.addView(textCol)
        root.addView(closeBtn)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(14f)
            y = dp(120f)
        }

        // 支持自由拖动 + 松手自动贴边 + 轻点直达对应插件页
        root.setOnTouchListener(object : View.OnTouchListener {
            private var downRawX = 0f
            private var downRawY = 0f
            private var startX = 0
            private var startY = 0
            private var moved = false
            private val touchSlop = dp(6f)

            override fun onTouch(v: View, event: MotionEvent): Boolean {
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        downRawX = event.rawX
                        downRawY = event.rawY
                        startX = params.x
                        startY = params.y
                        moved = false
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (event.rawX - downRawX).toInt()
                        val dy = (event.rawY - downRawY).toInt()
                        if (!moved && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                            moved = true
                        }
                        if (moved) {
                            val dm = context.resources.displayMetrics
                            params.x = (startX + dx).coerceIn(0, (dm.widthPixels - v.width).coerceAtLeast(0))
                            params.y = (startY + dy).coerceIn(dp(28f), (dm.heightPixels - v.height - dp(24f)).coerceAtLeast(0))
                            runCatching { wm.updateViewLayout(v, params) }
                        }
                        return true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (!moved) {
                            openTargetPlugin(context)
                        } else {
                            val dm = context.resources.displayMetrics
                            val midX = dm.widthPixels / 2
                            val snapX = if (params.x + v.width / 2 < midX) {
                                dp(10f)
                            } else {
                                (dm.widthPixels - v.width - dp(10f)).coerceAtLeast(0)
                            }
                            params.x = snapX
                            runCatching { wm.updateViewLayout(v, params) }
                        }
                        return true
                    }
                }
                return false
            }
        })

        runCatching {
            wm.addView(root, params)
            overlayView = root
            layoutParams = params
        }.onFailure { err ->
            AppLog.event(
                AppLog.Category.PLUGIN,
                "overlay_add_failed error=${err.javaClass.simpleName}",
            )
            overlayView = null
            layoutParams = null
        }
    }

    private fun applyStyleAndTexts() {
        val root = overlayView ?: return
        val ctx = appContext ?: return
        val spec = currentSpec
        val density = ctx.resources.displayMetrics.density
        val dp = { v: Float -> (v * density + 0.5f).toInt() }

        val bg = parseColorSafe(spec.bgColor, Color.parseColor("#FBE1AC"))
        val border = parseColorSafe(spec.borderColor, Color.parseColor("#3C1B0C"))
        val textCol = parseColorSafe(spec.textColor, Color.parseColor("#3C1B0C"))
        val accent = parseColorSafe(spec.accentColor, Color.parseColor("#D94C38"))

        root.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(12f).toFloat()
            setColor(bg)
            setStroke(dp(2.5f), border)
        }
        dotView?.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(accent)
        }
        titleView?.setTextColor(textCol)
        subtitleView?.setTextColor(Color.argb(196, Color.red(textCol), Color.green(textCol), Color.blue(textCol)))
        // 关闭按钮颜色同步
        val close = (root as? LinearLayout)?.getChildAt(3) as? TextView
        close?.setTextColor(Color.argb(170, Color.red(textCol), Color.green(textCol), Color.blue(textCol)))

        refreshOverlayTexts()
    }

    private fun refreshOverlayTexts() {
        val spec = currentSpec
        val emoji = spec.emoji.trim()
        emojiView?.apply {
            text = emoji
            visibility = if (emoji.isNotEmpty()) View.VISIBLE else View.GONE
        }
        dotView?.visibility = if (emoji.isEmpty()) View.VISIBLE else View.GONE

        val displayTitle = if (spec.running && spec.endEpochMs > 0L) {
            val remSec = ((spec.endEpochMs - System.currentTimeMillis() + 500L) / 1000L).coerceAtLeast(0L)
            "%02d:%02d".format(remSec / 60L, remSec % 60L)
        } else {
            spec.title.ifBlank { "LifeHub" }
        }
        titleView?.text = displayTitle

        val sub = spec.subtitle.trim()
        subtitleView?.apply {
            text = sub
            visibility = if (sub.isNotEmpty()) View.VISIBLE else View.GONE
        }
    }

    private fun ensureTicker() {
        val spec = currentSpec
        if (spec.running && spec.endEpochMs > System.currentTimeMillis()) {
            if (!tickerScheduled) {
                tickerScheduled = true
                mainHandler.postDelayed(tickerRunnable, 500L)
            }
        } else {
            mainHandler.removeCallbacks(tickerRunnable)
            tickerScheduled = false
        }
    }

    private fun removeOverlayView() {
        mainHandler.removeCallbacks(tickerRunnable)
        tickerScheduled = false
        val view = overlayView ?: return
        overlayView = null
        layoutParams = null
        emojiView = null
        titleView = null
        subtitleView = null
        dotView = null
        val ctx = appContext ?: return
        val wm = ctx.getSystemService(WindowManager::class.java) ?: return
        runCatching { wm.removeViewImmediate(view) }
    }

    private fun openTargetPlugin(context: Context) {
        val pluginId = currentSpec.pluginId
        val intent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (pluginId.isNotBlank()) {
                putExtra(HostNotificationSender.EXTRA_OPEN_PLUGIN_ID, pluginId)
            }
        }
        runCatching { context.startActivity(intent) }
    }

    private fun parseColorSafe(raw: String, fallback: Int): Int =
        runCatching { Color.parseColor(raw.trim()) }.getOrDefault(fallback)
}
