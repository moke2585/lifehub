package com.lifehub.app.render

import androidx.compose.ui.graphics.Color
import com.lifehub.pluginapi.PluginActionResult
import com.lifehub.pluginapi.PluginNode
import com.lifehub.pluginapi.PluginPageDocument
import com.lifehub.pluginapi.PluginPageValidator
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginWebStageHelpersTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun encodesAllActionResultVariantsForJsPromise() {
        val success = json.decodeFromString<WebActionCallbackPayload>(
            encodeWebActionResult(PluginActionResult.Success),
        )
        assertTrue(success.ok)
        assertEquals("success", success.kind)

        val refresh = json.decodeFromString<WebActionCallbackPayload>(
            encodeWebActionResult(
                PluginActionResult.Refresh(
                    message = "已保存",
                    sourceIds = listOf("board", "stats"),
                    append = false,
                ),
            ),
        )
        assertTrue(refresh.ok)
        assertEquals("refresh", refresh.kind)
        assertEquals("已保存", refresh.message)
        assertEquals(listOf("board", "stats"), refresh.sourceIds)

        val navigate = json.decodeFromString<WebActionCallbackPayload>(
            encodeWebActionResult(PluginActionResult.Navigate("detail")),
        )
        assertTrue(navigate.ok)
        assertEquals("navigate", navigate.kind)
        assertEquals("detail", navigate.pageId)

        val failure = json.decodeFromString<WebActionCallbackPayload>(
            encodeWebActionResult(PluginActionResult.Failure("权限不足")),
        )
        assertFalse(failure.ok)
        assertEquals("failure", failure.kind)
        assertEquals("权限不足", failure.message)
    }

    @Test
    fun formatsComposeColorToHexRgb() {
        assertEquals("#14110F", Color(0xFF14110F).toHexRgb())
        assertEquals("#FFFFFF", Color(0xFFFFFFFF).toHexRgb())
        assertEquals("#000000", Color(0xFF000000).toHexRgb())
        assertEquals("#D4A64A", Color(0x80D4A64A).toHexRgb())
    }

    @Test
    fun validatesWebStageBackgroundColorFormat() {
        val validDoc = PluginPageDocument(
            schemaVersion = 2,
            pageId = "stage",
            title = "舞台",
            nodes = listOf(
                PluginNode.WebStage(
                    entryAsset = "web/demo/index.html",
                    backgroundColor = "#F7F3EA",
                ),
            ),
        )
        assertTrue(PluginPageValidator.validate(validDoc, "stage", setOf("stage")).isEmpty())

        val validArgbDoc = validDoc.copy(
            nodes = listOf(
                PluginNode.WebStage(
                    entryAsset = "web/demo/index.html",
                    backgroundColor = "#FF14110F",
                ),
            ),
        )
        assertTrue(PluginPageValidator.validate(validArgbDoc, "stage", setOf("stage")).isEmpty())

        val invalidDoc = validDoc.copy(
            nodes = listOf(
                PluginNode.WebStage(
                    entryAsset = "web/demo/index.html",
                    backgroundColor = "red",
                ),
            ),
        )
        val issues = PluginPageValidator.validate(invalidDoc, "stage", setOf("stage"))
        assertTrue("应拒绝非法颜色值", issues.any { it.message.contains("背景色") })
    }

    @Test
    fun hotReloadOnlyAllowsLoopbackHttpEndpoints() {
        assertEquals(
            "http://127.0.0.1:18421",
            DebugWebStageHotReload.sanitizeLoopbackBaseUrl("http://127.0.0.1:18421/"),
        )
        assertEquals(
            "http://localhost:8080",
            DebugWebStageHotReload.sanitizeLoopbackBaseUrl("http://localhost:8080"),
        )
        assertEquals(null, DebugWebStageHotReload.sanitizeLoopbackBaseUrl("http://192.168.1.10:18421"))
        assertEquals(null, DebugWebStageHotReload.sanitizeLoopbackBaseUrl("https://evil.com:443"))
        assertEquals(null, DebugWebStageHotReload.sanitizeLoopbackBaseUrl("http://127.0.0.1:80"))
        assertEquals(null, DebugWebStageHotReload.sanitizeLoopbackBaseUrl("file:///etc/passwd"))
    }
}
