package com.lifehub.app.host.schedule

import com.lifehub.app.InMemoryGrantStore
import com.lifehub.app.capability.PluginCapabilityBroker
import com.lifehub.app.plugin.PluginPackageSource
import com.lifehub.app.plugin.PluginPackageTrust
import com.lifehub.app.plugin.PluginRegistry
import com.lifehub.app.plugin.PluginStateStore
import com.lifehub.app.plugin.apk.ApkPluginPackageSource
import com.lifehub.pluginapi.HostInfo
import com.lifehub.pluginapi.PluginStatus
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * 注册表尚未加载完成时，排程协程必须等待注册表就绪而不是直接跳过。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [27])
class PluginScheduleManagerTest {

    @Test
    fun syncAllWaitsUntilRegistryReady() = runBlocking {
        val gate = CountDownLatch(1)
        val source = GatedSource(gate)
        val registry = PluginRegistry(
            packages = source,
            stateStore = object : PluginStateStore {
                override fun read(pluginId: String): PluginStatus? = null

                override fun write(pluginId: String, status: PluginStatus) = Unit

                override fun clear(pluginId: String) = Unit
            },
            hostInfo = HostInfo(versionCode = 1, versionName = "0.1.0"),
            ioDispatcher = Dispatchers.IO,
        )
        val context = RuntimeEnvironment.getApplication()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val manager = PluginScheduleManager(
            context = context,
            apkPluginSource = ApkPluginPackageSource(context),
            registry = registry,
            capabilityBroker = PluginCapabilityBroker({ null }, InMemoryGrantStore()),
            scope = scope,
            log = {},
        )
        try {
            val done = CompletableDeferred<Unit>()
            manager.syncAllAsync { done.complete(Unit) }

            delay(150)
            assertFalse(done.isCompleted)

            gate.countDown()
            withTimeout(3_000) { done.await() }
        } finally {
            gate.countDown()
            scope.cancel()
        }
    }

    private class GatedSource(private val gate: CountDownLatch) : PluginPackageSource {
        override fun pluginIds(): List<String> {
            gate.await(3, TimeUnit.SECONDS)
            return emptyList()
        }

        override fun open(pluginId: String, relativePath: String): InputStream? = null

        override fun trustFor(pluginId: String): PluginPackageTrust = PluginPackageTrust.UNTRUSTED
    }
}
