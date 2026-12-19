package com.lifehub.app.plugin

import java.io.File
import java.io.InputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ZipPluginPackageSourceTest {

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun readsPluginFilesFromPrivateDirectory() {
        val root = temp.newFolder("plugins")
        val pluginDir = File(root, PLUGIN_ID).apply { mkdirs() }
        File(pluginDir, "manifest.json").writeText("{\"pluginId\":\"$PLUGIN_ID\"}")

        val source = ZipPluginPackageSource(root)

        assertEquals(listOf(PLUGIN_ID), source.pluginIds())
        assertEquals(
            "{\"pluginId\":\"$PLUGIN_ID\"}",
            source.open(PLUGIN_ID, "manifest.json")!!.bufferedReader().use { it.readText() },
        )
        assertEquals(PluginPackageTrust.ZIP_SIGNED, source.trustFor(PLUGIN_ID))
    }

    @Test
    fun rejectsPathTraversal() {
        val root = temp.newFolder("plugins")
        val pluginDir = File(root, PLUGIN_ID).apply { mkdirs() }
        File(pluginDir, "manifest.json").writeText("{}")
        File(root, "secret.txt").writeText("secret")
        val source = ZipPluginPackageSource(root)

        assertNull(source.open(PLUGIN_ID, "../secret.txt"))
        assertNull(source.open(PLUGIN_ID, "pages/../../secret.txt"))
    }

    @Test
    fun removeDeletesPluginDirectory() {
        val root = temp.newFolder("plugins")
        val pluginDir = File(root, PLUGIN_ID).apply { mkdirs() }
        File(pluginDir, "manifest.json").writeText("{}")
        val source = ZipPluginPackageSource(root)

        assertTrue(source.remove(PLUGIN_ID))

        assertTrue(!pluginDir.exists())
        assertTrue(source.pluginIds().isEmpty())
        assertTrue(!source.remove("../../etc"))
    }

    @Test
    fun missingRootHasNoPlugins() {
        val source = ZipPluginPackageSource(File(temp.root, "missing"))

        assertTrue(source.pluginIds().isEmpty())
        assertNull(source.open(PLUGIN_ID, "manifest.json"))
    }

    @Test
    fun readsBinaryAssetWithByteLimit() {
        val root = temp.newFolder("plugins")
        val pluginDir = File(root, PLUGIN_ID).apply { mkdirs() }
        File(pluginDir, "manifest.json").writeText("{}")
        val artDir = File(pluginDir, "art").apply { mkdirs() }
        val bytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 1, 2, 3)
        File(artDir, "icon.png").writeBytes(bytes)
        val source = ZipPluginPackageSource(root)

        assertEquals(
            bytes.toList(),
            source.readAsset(PLUGIN_ID, "art/icon.png", 1024)?.toList(),
        )
        // 超过字节上限返回 null
        assertNull(source.readAsset(PLUGIN_ID, "art/icon.png", bytes.size - 1))
        // 非法上限与路径穿越均返回 null
        assertNull(source.readAsset(PLUGIN_ID, "art/icon.png", 0))
        assertNull(source.readAsset(PLUGIN_ID, "art/../../secret.png", 1024))
        assertNull(source.readAsset(PLUGIN_ID, "../secret.png", 1024))
    }

    @Test
    fun compositeDelegatesReadAssetToOwnerSource() {
        val owner = AssetOverrideSource(PLUGIN_ID, byteArrayOf(1, 2, 3))
        val composite = CompositePluginPackageSource(
            listOf(MemorySource(emptyMap(), PluginPackageTrust.APK_SIGNED), owner),
        )

        assertEquals(
            listOf<Byte>(1, 2, 3),
            composite.readAsset(PLUGIN_ID, "art/icon.png", 16)?.toList(),
        )
        assertEquals(1, owner.readAssetCalls)
        assertEquals(0, owner.openCalls)
        assertNull(composite.readAsset("com.example.missing", "art/icon.png", 16))
    }

    @Test
    fun compositePrefersFirstSourceAndKeepsPerPluginTrust() {
        val builtIn = MemorySource(mapOf(PLUGIN_ID to "built-in"), PluginPackageTrust.APK_SIGNED)
        val external = MemorySource(
            mapOf(PLUGIN_ID to "external", "com.example.external" to "zip"),
            PluginPackageTrust.ZIP_SIGNED,
        )
        val composite = CompositePluginPackageSource(listOf(builtIn, external))

        assertEquals(setOf(PLUGIN_ID, "com.example.external"), composite.pluginIds().toSet())
        assertEquals(
            "built-in",
            composite.open(PLUGIN_ID, "manifest.json")!!.bufferedReader().use { it.readText() },
        )
        assertEquals(PluginPackageTrust.APK_SIGNED, composite.trustFor(PLUGIN_ID))
        assertEquals(
            PluginPackageTrust.ZIP_SIGNED,
            composite.trustFor("com.example.external"),
        )
        assertEquals(
            PluginPackageTrust.UNTRUSTED,
            composite.trustFor("com.example.missing"),
        )
    }

    private companion object {
        const val PLUGIN_ID = "com.lifehub.plugin.hello"
    }
}

private class MemorySource(
    private val plugins: Map<String, String>,
    private val trust: PluginPackageTrust,
) : PluginPackageSource {

    override fun pluginIds(): List<String> = plugins.keys.toList()

    override fun open(pluginId: String, relativePath: String): InputStream? =
        plugins[pluginId]?.byteInputStream()

    override fun trustFor(pluginId: String): PluginPackageTrust = trust
}

/** 刻意让 readAsset 与 open 返回不同内容，用于验证组合包源不会走默认 open 实现。 */
private class AssetOverrideSource(
    private val pluginId: String,
    private val assetBytes: ByteArray,
) : PluginPackageSource {

    var readAssetCalls = 0
        private set
    var openCalls = 0
        private set

    override fun pluginIds(): List<String> = listOf(pluginId)

    override fun open(pluginId: String, relativePath: String): InputStream? {
        openCalls++
        return "from-open".byteInputStream()
    }

    override fun readAsset(pluginId: String, relativePath: String, limit: Int): ByteArray? {
        readAssetCalls++
        return assetBytes
    }

    override fun trustFor(pluginId: String): PluginPackageTrust = PluginPackageTrust.APK_PLUGIN_SIGNED
}
