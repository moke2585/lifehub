package com.lifehub.app.plugin.apk

import android.content.ComponentName
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.ProviderInfo
import android.content.pm.Signature
import android.os.Bundle
import com.lifehub.pluginapi.PluginApkProtocol
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowPackageManager

/**
 * 已安装 APK 插件的签名校验：异签名包在读取它的资产之前就被拒绝。
 *
 * 用 API 27 走 `GET_SIGNATURES` 分支，便于在测试里直接给出证书字节。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [27])
class ApkPluginPackageSourceSignerTest {

    private val pluginId = "com.lifehub.plugin.memo"
    private val pluginPackage = "com.lifehub.plugin.memo"

    @Test
    fun foreignSignerIsRejectedBeforeReadingAssets() {
        val context = RuntimeEnvironment.getApplication()
        val shadow = shadowOf(context.packageManager)
        shadow.addPackage(packageInfo(context.packageName, "host-cert"))
        shadow.addPackage(packageInfo(pluginPackage, "other-cert", withMetadata = true))

        val logs = mutableListOf<String>()
        val source = ApkPluginPackageSource(context, log = { logs += it })

        assertNull(source.resolvePluginIdForCaller(pluginPackage))
        assertTrue(logs.any { it.startsWith("apk_plugin_signer_untrusted") })
    }

    @Test
    fun hostSignedPluginPassesSignerCheck() {
        val context = RuntimeEnvironment.getApplication()
        val shadow = shadowOf(context.packageManager)
        shadow.addPackage(packageInfo(context.packageName, "shared-cert"))
        shadow.addPackage(packageInfo(pluginPackage, "shared-cert", withMetadata = true))

        val logs = mutableListOf<String>()
        val source = ApkPluginPackageSource(context, log = { logs += it })

        // 签名这一关通过；Robolectric 下没有真实 APK，manifest 资产读取会失败，但不应出现签名拒绝日志。
        assertNull(source.resolvePluginIdForCaller(pluginPackage))
        assertFalse(logs.any { it.startsWith("apk_plugin_signer_untrusted") })
    }

    @Test
    fun packageWithoutStaticMetadataIsRejected() {
        val context = RuntimeEnvironment.getApplication()
        val shadow = shadowOf(context.packageManager)
        shadow.addPackage(packageInfo(context.packageName, "shared-cert"))
        shadow.addPackage(packageInfo(pluginPackage, "shared-cert", withMetadata = false))

        val source = ApkPluginPackageSource(context, log = {})

        assertNull(source.resolvePluginIdForCaller(pluginPackage))
    }

    @Test
    fun unknownPackageIsRejected() {
        val context = RuntimeEnvironment.getApplication()
        val source = ApkPluginPackageSource(context, log = {})

        assertNull(source.resolvePluginIdForCaller("com.example.not.installed"))
    }

    @Test
    fun foreignSignedStaticPluginIsRejectedBeforeReadingAssets() {
        val context = RuntimeEnvironment.getApplication()
        val shadow = shadowOf(context.packageManager)
        shadow.addPackage(packageInfo(context.packageName, "host-cert"))
        val plugin = packageInfo(pluginPackage, "other-cert", withMetadata = true)
        shadow.addPackage(plugin)
        registerDiscoveryProvider(shadow, plugin)

        val logs = mutableListOf<String>()
        val source = ApkPluginPackageSource(context, log = { logs += it })

        assertTrue(source.pluginIds().isEmpty())
        assertNull(source.installedHandle(pluginId))
        assertTrue(logs.any { it.startsWith("apk_plugin_signer_untrusted") })
        assertFalse(logs.any { it.startsWith("apk_plugin_assets") })
    }

    @Test
    fun foreignSignedLegacyProviderIsNotContacted() {
        val context = RuntimeEnvironment.getApplication()
        val shadow = shadowOf(context.packageManager)
        shadow.addPackage(packageInfo(context.packageName, "host-cert"))
        val plugin = packageInfo(pluginPackage, "other-cert", withMetadata = false)
        shadow.addPackage(plugin)
        registerDiscoveryProvider(shadow, plugin)

        val logs = mutableListOf<String>()
        val source = ApkPluginPackageSource(context, log = { logs += it })

        assertTrue(source.pluginIds().isEmpty())
        assertTrue(logs.any { it.startsWith("apk_plugin_signer_untrusted") })
        assertFalse(logs.any { it.startsWith("apk_plugin_start_blocked") })
        assertFalse(logs.any { it.startsWith("apk_plugin_call") })
    }

    @Test
    fun hostSignedStaticPluginProceedsToReadAssets() {
        val context = RuntimeEnvironment.getApplication()
        val shadow = shadowOf(context.packageManager)
        shadow.addPackage(packageInfo(context.packageName, "shared-cert"))
        val plugin = packageInfo(pluginPackage, "shared-cert", withMetadata = true)
        shadow.addPackage(plugin)
        registerDiscoveryProvider(shadow, plugin)

        val logs = mutableListOf<String>()
        val source = ApkPluginPackageSource(context, log = { logs += it })

        assertTrue(source.pluginIds().isEmpty())
        assertFalse(logs.any { it.startsWith("apk_plugin_signer_untrusted") })
        assertTrue(logs.any { it.startsWith("apk_plugin_assets") })
    }

    private fun registerDiscoveryProvider(
        shadow: ShadowPackageManager,
        info: PackageInfo,
    ) {
        val packageName = info.packageName
        val providerInfo = ProviderInfo().apply {
            this.packageName = packageName
            name = "$packageName.DiscoverProvider"
            authority = "$packageName.provider"
            exported = true
            applicationInfo = info.applicationInfo
        }
        shadow.addOrUpdateProvider(providerInfo)
        shadow.addIntentFilterForProvider(
            ComponentName(packageName, providerInfo.name),
            IntentFilter(PluginApkProtocol.ACTION_DISCOVER),
        )
    }

    private fun packageInfo(
        packageName: String,
        certificate: String,
        withMetadata: Boolean = false,
    ): PackageInfo {
        val info = PackageInfo()
        info.packageName = packageName
        @Suppress("DEPRECATION")
        info.signatures = arrayOf(Signature(certificate.toByteArray()))
        val application = ApplicationInfo()
        application.packageName = packageName
        application.sourceDir = "/data/app/$packageName/base.apk"
        if (withMetadata) {
            application.metaData = Bundle().apply {
                putString(PluginApkProtocol.META_PLUGIN_ID, pluginId)
                putString(PluginApkProtocol.META_PROTOCOL_VERSION, "1")
                putString(PluginApkProtocol.META_ASSETS_ROOT, "plugins/$pluginId")
            }
        }
        info.applicationInfo = application
        return info
    }
}
