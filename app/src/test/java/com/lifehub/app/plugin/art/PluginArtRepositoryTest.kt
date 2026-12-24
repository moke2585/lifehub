package com.lifehub.app.plugin.art

import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.lifehub.pluginapi.PluginArt
import com.lifehub.pluginapi.PluginArtLimits
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [27])
class PluginArtRepositoryTest {

    private class FakeDecoder(
        private val dims: (String) -> Pair<Int, Int> = { 16 to 16 },
    ) : PluginArtDecoding {
        val decodedPaths = mutableListOf<String>()

        override fun decode(
            bytes: ByteArray,
            kind: PluginArtLimits.Kind,
            path: String,
        ): ImageBitmap? {
            decodedPaths += path
            val (width, height) = dims(path)
            return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).asImageBitmap()
        }
    }

    @Test
    fun loadsIconAndCachesByPluginVersionAndPath() = runBlocking {
        val reads = mutableListOf<String>()
        val decoder = FakeDecoder()
        val repository = PluginArtRepository(
            readAsset = { _, path, _ ->
                reads += path
                byteArrayOf(1, 2, 3)
            },
            decoder = decoder,
            ioDispatcher = Dispatchers.Unconfined,
        )
        val art = PluginArt(iconAsset = "art/icon.png")

        val first = repository.loadIcon(PLUGIN_ID, "1.0.0", art)
        val second = repository.loadIcon(PLUGIN_ID, "1.0.0", art)

        assertNotNull(first)
        assertSame(first, second)
        assertEquals(listOf("art/icon.png"), reads)
        assertEquals(1, decoder.decodedPaths.size)

        // 版本变化后重新读取
        repository.loadIcon(PLUGIN_ID, "2.0.0", art)
        assertEquals(2, reads.size)
        // 不同插件互不复用
        repository.loadIcon("com.example.other", "1.0.0", art)
        assertEquals(3, reads.size)
    }

    @Test
    fun motionAssetUsesSafePathCheckAndCachesByPluginVersion() = runBlocking {
        val reads = mutableListOf<String>()
        val decoder = FakeDecoder()
        val repository = PluginArtRepository(
            readAsset = { _, path, _ ->
                reads += path
                byteArrayOf(1, 2, 3)
            },
            decoder = decoder,
            ioDispatcher = Dispatchers.Unconfined,
        )

        assertNull(repository.loadMotionAsset(PLUGIN_ID, "1.0.0", null))
        assertNull(repository.loadMotionAsset(PLUGIN_ID, "1.0.0", " "))
        assertNull(repository.loadMotionAsset(PLUGIN_ID, "1.0.0", "../evil.png"))
        assertNull(repository.loadMotionAsset(PLUGIN_ID, "1.0.0", "art/tile.svg"))
        assertNull(repository.loadMotionAsset(PLUGIN_ID, "1.0.0", "art/tile.PNG"))
        assertEquals(0, reads.size)

        val first = repository.loadMotionAsset(PLUGIN_ID, "1.0.0", "art/tile.png")
        val second = repository.loadMotionAsset(PLUGIN_ID, "1.0.0", "art/tile.png")
        assertNotNull(first)
        assertSame(first, second)
        assertEquals(listOf("art/tile.png"), reads)

        repository.loadMotionAsset(PLUGIN_ID, "1.1.0", "art/tile.webp")
        assertEquals(2, reads.size)
    }

    @Test
    fun returnsNullForMissingArtOrUnsafePathWithoutReading() = runBlocking {
        var reads = 0
        val repository = PluginArtRepository(
            readAsset = { _, _, _ ->
                reads++
                byteArrayOf(1)
            },
            decoder = FakeDecoder(),
            ioDispatcher = Dispatchers.Unconfined,
        )

        assertNull(repository.loadIcon(PLUGIN_ID, "1.0.0", null))
        assertNull(repository.loadIcon(PLUGIN_ID, "1.0.0", PluginArt(iconAsset = "  ")))
        assertNull(repository.loadIcon(PLUGIN_ID, "1.0.0", PluginArt(iconAsset = "../evil.png")))
        assertNull(repository.loadIcon(PLUGIN_ID, "1.0.0", PluginArt(iconAsset = "art/icon.svg")))
        assertNull(repository.loadHeader(PLUGIN_ID, "1.0.0", null, dark = false))
        assertEquals(0, reads)
    }

    @Test
    fun returnsNullAndDoesNotThrowWhenReadDecodeOrSizeFails() = runBlocking {
        val art = PluginArt(iconAsset = "art/icon.png")
        val nullReader = PluginArtRepository(
            readAsset = { _, _, _ -> null },
            decoder = FakeDecoder(),
            ioDispatcher = Dispatchers.Unconfined,
        )
        assertNull(nullReader.loadIcon(PLUGIN_ID, "1.0.0", art))

        val throwingReader = PluginArtRepository(
            readAsset = { _, _, _ -> error("read failed") },
            decoder = FakeDecoder(),
            ioDispatcher = Dispatchers.Unconfined,
        )
        assertNull(throwingReader.loadIcon(PLUGIN_ID, "1.0.0", art))

        val oversizedReader = PluginArtRepository(
            readAsset = { _, _, _ -> ByteArray(PluginArtLimits.MAX_ASSET_BYTES + 1) },
            decoder = FakeDecoder(),
            ioDispatcher = Dispatchers.Unconfined,
        )
        assertNull(oversizedReader.loadIcon(PLUGIN_ID, "1.0.0", art))

        val throwingDecoder = PluginArtRepository(
            readAsset = { _, _, _ -> byteArrayOf(1, 2, 3) },
            decoder = object : PluginArtDecoding {
                override fun decode(
                    bytes: ByteArray,
                    kind: PluginArtLimits.Kind,
                    path: String,
                ): ImageBitmap? = throw OutOfMemoryError("boom")
            },
            ioDispatcher = Dispatchers.Unconfined,
        )
        assertNull(throwingDecoder.loadIcon(PLUGIN_ID, "1.0.0", art))
    }

    @Test
    fun headerFallsBackToOtherThemeWhenCurrentUnavailable() = runBlocking {
        val reads = mutableListOf<String>()
        val repository = PluginArtRepository(
            readAsset = { _, path, _ ->
                reads += path
                if (path == "art/light.png") byteArrayOf(1) else null
            },
            decoder = FakeDecoder(),
            ioDispatcher = Dispatchers.Unconfined,
        )
        val both = PluginArt(headerBgLight = "art/light.png", headerBgDark = "art/dark.png")

        // 深色模式缺失或损坏时回退浅色图
        val darkFallback = repository.loadHeader(PLUGIN_ID, "1.0.0", both, dark = true)
        assertNotNull(darkFallback)
        assertEquals(listOf("art/dark.png", "art/light.png"), reads)

        // 只声明浅色时，深色模式直接使用浅色，不尝试读取深色路径
        val lightOnlyReads = mutableListOf<String>()
        val lightOnlyRepo = PluginArtRepository(
            readAsset = { _, path, _ ->
                lightOnlyReads += path
                byteArrayOf(1)
            },
            decoder = FakeDecoder(),
            ioDispatcher = Dispatchers.Unconfined,
        )
        val lightOnly = PluginArt(headerBgLight = "art/light.png")
        assertNotNull(lightOnlyRepo.loadHeader(PLUGIN_ID, "1.0.0", lightOnly, dark = true))
        assertEquals(listOf("art/light.png"), lightOnlyReads)

        // 只声明深色时，浅色模式回退深色
        val darkOnlyRepo = PluginArtRepository(
            readAsset = { _, _, _ -> byteArrayOf(1) },
            decoder = FakeDecoder(),
            ioDispatcher = Dispatchers.Unconfined,
        )
        assertNotNull(
            darkOnlyRepo.loadHeader(PLUGIN_ID, "1.0.0", PluginArt(headerBgDark = "art/dark.png"), dark = false),
        )
    }

    @Test
    fun deduplicatesConcurrentLoadsOfSameKey() = runBlocking {
        val reads = AtomicInteger()
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val repository = PluginArtRepository(
            readAsset = { _, _, _ ->
                reads.incrementAndGet()
                started.countDown()
                release.await(5, TimeUnit.SECONDS)
                byteArrayOf(1, 2, 3)
            },
            decoder = FakeDecoder(),
            ioDispatcher = Dispatchers.IO,
        )
        val art = PluginArt(iconAsset = "art/icon.png")

        val first = async(Dispatchers.Default) { repository.loadIcon(PLUGIN_ID, "1.0.0", art) }
        assertTrue(started.await(5, TimeUnit.SECONDS))
        val second = async(Dispatchers.Default) { repository.loadIcon(PLUGIN_ID, "1.0.0", art) }
        delay(200)
        release.countDown()

        val a = first.await()
        val b = second.await()
        assertNotNull(a)
        assertSame(a, b)
        assertEquals(1, reads.get())
    }

    @Test
    fun invalidateDropsOnlyMatchingPluginAndPruneDropsStaleVersions() = runBlocking {
        val reads = mutableMapOf<String, Int>()
        val repository = PluginArtRepository(
            readAsset = { pluginId, _, _ ->
                reads[pluginId] = (reads[pluginId] ?: 0) + 1
                byteArrayOf(1)
            },
            decoder = FakeDecoder(),
            ioDispatcher = Dispatchers.Unconfined,
        )
        val art = PluginArt(iconAsset = "art/icon.png")

        repository.loadIcon("com.example.a", "1.0.0", art)
        repository.loadIcon("com.example.b", "1.0.0", art)
        repository.invalidate("com.example.a")

        repository.loadIcon("com.example.a", "1.0.0", art)
        repository.loadIcon("com.example.b", "1.0.0", art)
        assertEquals(2, reads["com.example.a"])
        assertEquals(1, reads["com.example.b"])

        // prune 保留版本一致的条目，清理旧版本
        repository.loadIcon("com.example.a", "2.0.0", art)
        repository.prune(mapOf("com.example.a" to "2.0.0", "com.example.b" to "1.0.0"))
        repository.loadIcon("com.example.a", "1.0.0", art)
        repository.loadIcon("com.example.a", "2.0.0", art)
        repository.loadIcon("com.example.b", "1.0.0", art)
        assertEquals(4, reads["com.example.a"])
        assertEquals(1, reads["com.example.b"])

        // prune 移除已卸载插件的全部条目
        repository.prune(mapOf("com.example.a" to "2.0.0"))
        repository.loadIcon("com.example.b", "1.0.0", art)
        assertEquals(2, reads["com.example.b"])
    }

    @Test
    fun clearEvictsAllEntries() = runBlocking {
        val reads = AtomicInteger()
        val repository = PluginArtRepository(
            readAsset = { _, _, _ ->
                reads.incrementAndGet()
                byteArrayOf(1)
            },
            decoder = FakeDecoder(),
            ioDispatcher = Dispatchers.Unconfined,
        )
        val art = PluginArt(iconAsset = "art/icon.png")

        repository.loadIcon(PLUGIN_ID, "1.0.0", art)
        repository.clear()
        repository.loadIcon(PLUGIN_ID, "1.0.0", art)

        assertEquals(2, reads.get())
    }

    @Test
    fun lruCacheEvictsByByteSize() = runBlocking {
        val reads = mutableMapOf<String, Int>()
        val repository = PluginArtRepository(
            readAsset = { _, path, _ ->
                reads[path] = (reads[path] ?: 0) + 1
                byteArrayOf(1)
            },
            decoder = FakeDecoder { 16 to 16 },
            ioDispatcher = Dispatchers.Unconfined,
            // 每张 16×16 ARGB_8888 位图为 1024 字节，上限只容得下一张
            maxCacheBytes = 16 * 16 * 4,
        )

        repository.loadIcon(PLUGIN_ID, "1.0.0", PluginArt(iconAsset = "art/a.png"))
        repository.loadIcon(PLUGIN_ID, "1.0.0", PluginArt(iconAsset = "art/b.png"))
        repository.loadIcon(PLUGIN_ID, "1.0.0", PluginArt(iconAsset = "art/a.png"))

        assertEquals(2, reads["art/a.png"])
        assertEquals(1, reads["art/b.png"])
    }

    @Test
    fun invalidatedInFlightLoadIsNotCached() = runBlocking {
        val reads = AtomicInteger()
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val repository = PluginArtRepository(
            readAsset = { _, _, _ ->
                if (reads.incrementAndGet() == 1) {
                    started.countDown()
                    release.await(5, TimeUnit.SECONDS)
                }
                byteArrayOf(1)
            },
            decoder = FakeDecoder(),
            ioDispatcher = Dispatchers.IO,
        )
        val art = PluginArt(iconAsset = "art/icon.png")

        val job = launch(Dispatchers.Default) {
            repository.loadIcon(PLUGIN_ID, "1.0.0", art)
        }
        assertTrue(started.await(5, TimeUnit.SECONDS))
        repository.invalidate(PLUGIN_ID)
        release.countDown()
        job.join()

        // 加载期间被失效：结果不写缓存，下次加载重新读取
        repository.loadIcon(PLUGIN_ID, "1.0.0", art)
        assertEquals(2, reads.get())
    }

    private companion object {
        const val PLUGIN_ID = "com.lifehub.plugin.mindtrace"
    }
}
