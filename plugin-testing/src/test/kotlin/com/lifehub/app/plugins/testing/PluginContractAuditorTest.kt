package com.lifehub.app.plugins.testing

import com.lifehub.pluginapi.PluginDataLimits
import com.lifehub.pluginapi.PluginDataResult
import com.lifehub.pluginapi.PluginPageDataHandler
import com.lifehub.pluginapi.PluginSegment
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginContractAuditorTest {

    @Test
    fun passesHealthyWebStagePluginAndExportsFixture() {
        val root = createSamplePluginDir(includeHtml = true)
        val report = PluginContractAuditor.audit(
            assetsRoot = root,
            dataHandlers = mapOf(
                "stage_state" to PluginPageDataHandler {
                    PluginDataResult(
                        fieldValues = mapOf("turn" to "red"),
                        webPayload = """{"board":[1,2,3],"note":"ok"}""",
                    )
                },
            ),
            actionIds = setOf("reset_game"),
        )
        report.assertPassed()
        assertEquals(listOf("home"), report.auditedPages)
        assertEquals(listOf("stage_state"), report.auditedSources)

        val outDir = Files.createTempDirectory("fixture-out").toFile()
        val exported = report.exportFixtures(outDir)
        val file = exported["stage_state"]!!
        assertTrue(file.isFile)
        assertTrue(file.readText(Charsets.UTF_8).contains("webPayload"))
    }

    @Test
    fun catchesFieldValueOver500CharsAndMissingWebAsset() {
        val root = createSamplePluginDir(includeHtml = false)
        val report = PluginContractAuditor.audit(
            assetsRoot = root,
            dataHandlers = mapOf(
                "stage_state" to PluginPageDataHandler {
                    PluginDataResult(
                        fieldValues = mapOf("blob" to "x".repeat(PluginDataLimits.MAX_TEXT_LENGTH + 1)),
                    )
                },
            ),
            actionIds = emptySet(),
        )
        assertFalse(report.passed)
        assertTrue(report.issues.any { it.category == "asset" && it.message.contains("web/demo/index.html") })
        assertTrue(report.issues.any { it.category == "data-limit" && it.message.contains("500") })
    }

    @Test
    fun catchesTooManySegmentsAndUnregisteredSource() {
        val root = createSamplePluginDir(includeHtml = true)
        val report = PluginContractAuditor.audit(
            assetsRoot = root,
            dataHandlers = mapOf(
                "other_source" to PluginPageDataHandler {
                    PluginDataResult(
                        segments = (1..PluginDataLimits.MAX_SEGMENTS + 1).map {
                            PluginSegment("tag$it", "10", 0.1f)
                        },
                    )
                },
            ),
        )
        assertFalse(report.passed)
        assertTrue(report.issues.any { it.category == "binding" && it.target == "stage_state" })
        assertTrue(report.issues.any { it.category == "data-limit" && it.message.contains("环图分类数量") })
    }

    private fun createSamplePluginDir(includeHtml: Boolean): File {
        val dir = Files.createTempDirectory("contract-audit-sample").toFile()
        File(dir, "manifest.json").writeText(
            """
            {
              "pluginId": "com.example.demo_stage",
              "name": "示例舞台",
              "version": "1.0.0",
              "description": "契约体检测试插件",
              "publisher": "LifeHub",
              "icon": "plugin",
              "minHostVersion": 1,
              "pluginSdkVersion": 1,
              "capabilities": [],
              "entryPage": "home",
              "pages": [{"id":"home","title":"首页","file":"pages/home.json"}],
              "dataSchemaVersion": 1
            }
            """.trimIndent(),
            Charsets.UTF_8,
        )
        File(dir, "pages").mkdirs()
        File(dir, "pages/home.json").writeText(
            """
            {
              "schemaVersion": 2,
              "pageId": "home",
              "title": "首页",
              "nodes": [
                {
                  "type": "webStage",
                  "entryAsset": "web/demo/index.html",
                  "sourceId": "stage_state",
                  "backgroundColor": "#F7F3EA"
                }
              ],
              "topBarActions": [
                {
                  "icon": "settings",
                  "contentDescription": "重置",
                  "action": {"type": "host", "actionId": "reset_game"}
                }
              ]
            }
            """.trimIndent(),
            Charsets.UTF_8,
        )
        if (includeHtml) {
            File(dir, "web/demo").mkdirs()
            File(dir, "web/demo/index.html").writeText("<html><head></head><body>OK</body></html>", Charsets.UTF_8)
        }
        return dir
    }
}
