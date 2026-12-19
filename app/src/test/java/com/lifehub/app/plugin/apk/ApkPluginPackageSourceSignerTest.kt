package com.lifehub.app.plugin.apk

import android.content.ComponentName
import android.content.ContentProvider
import android.content.ContentValues
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.ProviderInfo
import android.content.pm.Signature
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import com.lifehub.pluginapi.PluginApkProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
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

    @Test
    fun legacyPluginReadAssetReturnsNullWithoutCallingProviderOrRestricting() {
        val context = RuntimeEnvironment.getApplication()
        val shadow = shadowOf(context.packageManager)
        shadow.addPackage(packageInfo(context.packageName, "shared-cert"))
        val plugin = packageInfo(pluginPackage, "shared-cert", withMetadata = false)
        shadow.addPackage(plugin)
        registerDiscoveryProvider(shadow, plugin)

        val provider = FakeLegacyProvider(
            manifestJson = legacyManifestJson(
                art = """{"iconAsset":"art/icon.png"}""",
            ),
        )
        ShadowContentResolver.registerProviderInternal("$pluginPackage.provider", provider)

        val logs = mutableListOf<String>()
        val source = ApkPluginPackageSource(context, log = { logs += it })

        assertEquals(listOf(pluginId), source.pluginIds())
        val callsAfterDiscovery = provider.callCount

        // 旧插件没有静态资产根目录：美术读取直接返回 null，不追加 provider 调用，也不标记受限。
        assertNull(source.readAsset(pluginId, "art/icon.png", 512))
        assertEquals(callsAfterDiscovery, provider.callCount)
        assertTrue(source.launchBlocks.value.isEmpty())
        assertFalse(logs.any { it.contains("method=${PluginApkProtocol.METHOD_PAGE}") })
        assertFalse(logs.any { it.startsWith("apk_plugin_assets") })
    }

    private fun legacyManifestJson(art: String? = null): String {
        val artField = art?.let { ",\"art\":$it" }.orEmpty()
        return """
            {
              "pluginId": "$pluginId",
              "name": "旧插件",
              "version": "1.0.0",
              "description": "无静态元数据的旧插件",
              "publisher": "LifeHub",
              "icon": "plugin",
              "minHostVersion": 1,
              "pluginSdkVersion": 1,
              "capabilities": [],
              "entryPage": "home",
              "pages": [{"id":"home","title":"首页","file":"pages/home.json"}],
              "dataSchemaVersion": 1$artField
            }
        """.trimIndent()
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

/** 模拟无静态元数据的旧版 APK 插件 provider。 */
private class FakeLegacyProvider(
    private val manifestJson: String,
) : ContentProvider() {

    var callCount = 0
        private set

    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        callCount++
        return when (method) {
            PluginApkProtocol.METHOD_VERSION -> Bundle().apply {
                putInt(PluginApkProtocol.KEY_VERSION, PluginApkProtocol.VERSION)
            }

            PluginApkProtocol.METHOD_MANIFEST -> Bundle().apply {
                putBoolean(PluginApkProtocol.KEY_OK, true)
                putString(PluginApkProtocol.KEY_JSON, manifestJson)
            }

            else -> null
        }
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0
}
