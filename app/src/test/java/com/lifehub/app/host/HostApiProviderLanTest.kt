package com.lifehub.app.host

import com.lifehub.app.LifeHubApplication
import com.lifehub.app.plugin.PluginRegistry
import com.lifehub.app.plugin.PluginRegistryState
import com.lifehub.app.testDescriptor
import com.lifehub.pluginapi.PluginCapabilities
import com.lifehub.pluginapi.PluginCapability
import com.lifehub.pluginapi.PluginHostProtocol
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** 宿主 LAN 能力鉴权：未授权 network.lan 的插件调用会被 HostApiProvider 拒绝。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class HostApiProviderLanTest {

    @Test
    fun rejectsPluginWithoutNetworkLanGrant() {
        val app = RuntimeEnvironment.getApplication() as LifeHubApplication
        val pluginId = "com.lifehub.plugin.duel"
        val descriptor = testDescriptor(
            pluginId = pluginId,
            capabilities = listOf(
                PluginCapability(PluginCapabilities.NETWORK_LAN, "创建或加入局域网联机会话"),
            ),
        )
        // Robolectric 不加载 APK assets：先等应用启动时的首次加载结束，再注入 Ready 状态，
        // 让能力代理按真实流程校验 manifest 与授权。
        val registry = app.pluginRegistry
        runBlocking { registry.load() }
        val stateField = PluginRegistry::class.java.getDeclaredField("_state").apply {
            isAccessible = true
        }
        @Suppress("UNCHECKED_CAST")
        (stateField.get(registry) as MutableStateFlow<PluginRegistryState>).value =
            PluginRegistryState.Ready(listOf(descriptor))
        app.capabilityGrants.revokeAll(pluginId)
        org.junit.Assert.assertNotNull("注入后的插件应存在", registry.plugin(pluginId))

        val provider = Robolectric.setupContentProvider(
            HostApiProvider::class.java,
            "com.lifehub.app.debug.hostapi",
        )
        provider.callingPackageOverride = "com.example.plugin"
        provider.callerPluginResolver = { pluginId }

        listOf(
            PluginHostProtocol.METHOD_LAN_HOST_START to """{"port":0}""",
            PluginHostProtocol.METHOD_LAN_CLIENT_JOIN to """{"host":"192.168.43.1","port":45678}""",
            PluginHostProtocol.METHOD_LAN_SEND to """{"payloadJson":"{}"}""",
            PluginHostProtocol.METHOD_LAN_STATUS to "{}",
        ).forEach { (method, payload) ->
            val result = provider.call(method, payload, null)
            assertFalse("$method 应被拒绝", result.getBoolean(PluginHostProtocol.KEY_OK, true))
            val error = result.getString(PluginHostProtocol.KEY_ERROR).orEmpty()
            assertTrue("$method 错误信息应说明未授权能力，实际：$error", error.contains("未授权能力"))
        }
    }
}
