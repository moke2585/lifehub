package com.lifehub.app

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import com.lifehub.app.core.AppLog
import com.lifehub.app.host.HostNotificationSender
import com.lifehub.app.plugin.art.LocalPluginArtRepository
import com.lifehub.app.ui.LifeHubApp
import com.lifehub.app.ui.theme.LifeHubTheme
import com.lifehub.app.ui.theme.LocalReduceMotion
import com.lifehub.app.ui.theme.LocalThemePreferenceStore
import com.lifehub.app.ui.theme.ThemeMode
import com.lifehub.app.ui.theme.ThemePreferenceStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    /** 通知点击带来的待打开插件；Compose 侧消费后清空。 */
    private val pendingPluginOpen: MutableState<String?> = mutableStateOf(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        consumeOpenPluginIntent(intent)
        AppLog.event(AppLog.Category.STARTUP, "main_activity_created")
        val app = application as LifeHubApplication
        setContent {
            val context = LocalContext.current
            val artRepository = remember { app.pluginArtRepository }
            val themeStore = remember { ThemePreferenceStore(context) }
            val darkTheme = when (themeStore.mode) {
                ThemeMode.DARK -> true
                ThemeMode.LIGHT -> false
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
            }
            val systemReduceMotion = remember(context) {
                Settings.Global.getFloat(
                    context.contentResolver,
                    Settings.Global.ANIMATOR_DURATION_SCALE,
                    1f,
                ) == 0f
            }
            val reduceMotion = systemReduceMotion || themeStore.reduceMotion
            val dynamicScheme = if (
                themeStore.dynamicColor &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
            ) {
                if (darkTheme) {
                    dynamicDarkColorScheme(context)
                } else {
                    dynamicLightColorScheme(context)
                }
            } else {
                null
            }
            // 顶栏已改为表面色，系统栏图标明暗直接跟随主题，不再取反。
            val view = LocalView.current
            SideEffect {
                WindowCompat.getInsetsController(window, view).apply {
                    isAppearanceLightStatusBars = !darkTheme
                    isAppearanceLightNavigationBars = !darkTheme
                }
            }
            LifeHubTheme(darkTheme = darkTheme, colorScheme = dynamicScheme) {
                CompositionLocalProvider(
                    LocalThemePreferenceStore provides themeStore,
                    LocalReduceMotion provides reduceMotion,
                    LocalPluginArtRepository provides artRepository,
                ) {
                    LifeHubApp(
                        openPluginRequest = pendingPluginOpen.value,
                        onOpenPluginHandled = { pendingPluginOpen.value = null },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeOpenPluginIntent(intent)
    }

    /** 取出并移除「打开插件」附加参数，避免配置变更重建时重复触发。 */
    private fun consumeOpenPluginIntent(intent: Intent?) {
        if (intent == null) return
        val pluginId = intent.getStringExtra(HostNotificationSender.EXTRA_OPEN_PLUGIN_ID)
            ?.takeIf { it.isNotBlank() }
            ?: return
        intent.removeExtra(HostNotificationSender.EXTRA_OPEN_PLUGIN_ID)
        pendingPluginOpen.value = pluginId
    }

    override fun onResume() {
        super.onResume()
        // 仅在系统已安装插件 APK 集合变化（安装/卸载/升级）时才重新发现，避免每次切回前台全量重扫。
        val app = application as LifeHubApplication
        lifecycleScope.launch {
            val changed = withContext(Dispatchers.IO) {
                app.apkPluginSource.refreshIfPackagesChanged()
            }
            if (changed) {
                app.pluginRegistry.reload()
            }
        }
    }
}
