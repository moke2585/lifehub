package com.lifehub.pluginapi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginManifestParserTest {

    @Test
    fun parsesValidManifest() {
        val manifest = parseManifest()

        assertEquals("com.lifehub.plugin.hello", manifest.pluginId)
        assertEquals("示例插件", manifest.name)
        assertEquals(1, manifest.pages.size)
        assertEquals("pages/home.json", manifest.entryPageFile())
    }

    @Test
    fun ignoresUnknownFields() {
        val json = manifestJson().replaceFirst("{", """{"futureField":true,""")
        val manifest = PluginManifestParser.parse(json).getOrThrow()

        assertEquals("com.lifehub.plugin.hello", manifest.pluginId)
    }

    @Test
    fun rejectsMalformedJson() {
        val result = PluginManifestParser.parse("""{"pluginId":"com.example","name":""")

        assertTrue(result.isFailure)
    }

    @Test
    fun rejectsMissingRequiredField() {
        val json = manifestJson().replace(""""name": "示例插件",""", "")

        assertTrue(PluginManifestParser.parse(json).isFailure)
    }

    @Test
    fun parsesHomeWidgets() {
        val manifest = parseManifest(
            manifestJson(
                homeWidgets = """
                    [
                      {
                        "id":"today",
                        "type":"summary",
                        "title":"今日任务",
                        "size":"medium",
                        "sourceId":"memo_summary"
                      }
                    ]
                """.trimIndent(),
            ),
        )

        val widget = manifest.homeWidgets.single()
        assertEquals(PluginHomeWidgetSize.MEDIUM, widget.size)
        assertEquals(3, widget.maxItems)
        assertEquals(false, widget.sensitive)
    }

    @Test
    fun parsesArtDeclaration() {
        val manifest = parseManifest(
            manifestJson(
                art = """{"iconAsset":"art/icon.png","headerBgLight":"art/header_bg_light.png","headerBgDark":"art/header_bg_dark.webp"}""",
            ),
        )

        val art = manifest.art!!
        assertEquals("art/icon.png", art.iconAsset)
        assertEquals("art/header_bg_light.png", art.headerBgLight)
        assertEquals("art/header_bg_dark.webp", art.headerBgDark)
    }

    @Test
    fun manifestWithoutArtKeepsNullArt() {
        val manifest = parseManifest()

        val art = manifest.art
        assertTrue(art == null)
    }

    @Test
    fun ignoresUnknownArtSubFields() {
        val manifest = parseManifest(
            manifestJson(art = """{"iconAsset":"art/icon.png","futureSkin":"art/skin.png"}"""),
        )

        assertEquals("art/icon.png", manifest.art?.iconAsset)
    }

    private fun PluginManifest.entryPageFile(): String =
        pages.first { it.id == entryPage }.file
}
