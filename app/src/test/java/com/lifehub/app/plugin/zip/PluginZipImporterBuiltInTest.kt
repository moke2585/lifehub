package com.lifehub.app.plugin.zip

import com.lifehub.app.LifeHubApplication
import com.lifehub.app.plugins.testing.PluginArchiveTestBuilder
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** 宿主应用装配的导入器必须拒绝覆盖内置声明式插件。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [27])
class PluginZipImporterBuiltInTest {

    @Test
    fun rejectsBundledBuiltInPluginId() {
        val app = RuntimeEnvironment.getApplication() as LifeHubApplication
        val archive = PluginArchiveTestBuilder.archive(pluginId = "com.lifehub.plugin.hello")

        val result = app.pluginZipImporter.inspect(archive.inputStream())

        assertTrue(result is PluginImportResult.Failure)
        assertTrue((result as PluginImportResult.Failure).message.contains("内置插件"))
    }
}
