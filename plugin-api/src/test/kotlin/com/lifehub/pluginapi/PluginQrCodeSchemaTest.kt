package com.lifehub.pluginapi

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginQrCodeSchemaTest {

    @Test
    fun parsesAndValidatesQrCodeNodeInV2() {
        val json = pageJson(
            schemaVersion = 2,
            nodes = """[{"type":"qrCode","sourceId":"lobby_state","sizeDp":200}]""",
        )

        val document = PluginPageParser.parse(json).getOrThrow()
        val issues = validate(document)

        assertTrue(issues.toString(), issues.isEmpty())
        val node = document.nodes.single() as PluginNode.QrCode
        assertEquals("lobby_state", node.sourceId)
        assertEquals(200, node.sizeDp)
        assertEquals(listOf("lobby_state"), document.dataSourceIds())
        assertTrue("qrCode" in PluginNodeTypes.V2_ONLY)
        assertFalse("qrCode" in PluginNodeTypes.V1)
    }

    @Test
    fun defaultsSizeAndRejectsQrCodeInV1() {
        val v2 = PluginPageParser.parse(
            pageJson(2, """[{"type":"qrCode","sourceId":"room"}]"""),
        ).getOrThrow()
        assertEquals(180, (v2.nodes.single() as PluginNode.QrCode).sizeDp)
        assertTrue(validate(v2).isEmpty())

        val v1 = PluginPageParser.parse(
            pageJson(1, """[{"type":"qrCode","sourceId":"room"}]"""),
        ).getOrThrow()
        assertTrue(validate(v1).isNotEmpty())
    }

    @Test
    fun rejectsInvalidSourceIdAndSize() {
        val badSource = PluginPageParser.parse(
            pageJson(2, """[{"type":"qrCode","sourceId":"Bad-Id"}]"""),
        ).getOrThrow()
        assertTrue(validate(badSource).any { it.code == PluginIssueCode.INVALID_DATA_SOURCE })

        val tooSmall = PluginPageParser.parse(
            pageJson(2, """[{"type":"qrCode","sourceId":"room","sizeDp":64}]"""),
        ).getOrThrow()
        assertTrue(validate(tooSmall).any { it.code == PluginIssueCode.INVALID_SCHEMA })

        val tooLarge = PluginPageParser.parse(
            pageJson(2, """[{"type":"qrCode","sourceId":"room","sizeDp":480}]"""),
        ).getOrThrow()
        assertTrue(validate(tooLarge).any { it.code == PluginIssueCode.INVALID_SCHEMA })
    }

    @Test
    fun qrCodeDataAndRequestScanResultRoundTripThroughProtocolJson() {
        val data = PluginDataResult(
            qrCode = PluginQrCodeData(
                payload = "lifehub://playfun/join?host=10.142.8.240&port=46471&game=2048&size=5x5",
                label = "对手扫码加入房间",
                hint = "同一热点/局域网下扫码",
            ),
        )
        val encodedData = PluginApkProtocol.json.encodeToString(data)
        val decodedData = PluginApkProtocol.json.decodeFromString<PluginDataResult>(encodedData)
        assertEquals(data, decodedData)
        assertEquals(512, PluginDataLimits.MAX_QR_PAYLOAD_LENGTH)
        assertEquals(40, PluginDataLimits.MAX_QR_LABEL_LENGTH)
        assertEquals(120, PluginDataLimits.MAX_QR_HINT_LENGTH)

        val result: PluginActionResult = PluginActionResult.RequestQrScan(
            onResultActionId = "com.example.scan_result",
            title = "扫码加入房间",
            hint = "对准房主屏幕上的二维码",
        )
        val encodedResult = PluginApkProtocol.json.encodeToString<PluginActionResult>(result)
        assertTrue(encodedResult.contains("RequestQrScan"))
        assertEquals(result, PluginApkProtocol.json.decodeFromString<PluginActionResult>(encodedResult))
    }

    @Test
    fun deviceScanCapabilityIsSupported() {
        assertEquals("device.scan", PluginCapabilities.DEVICE_SCAN)
        assertTrue(PluginCapabilities.DEVICE_SCAN in PluginCapabilities.supported)
        assertEquals("qrScanSupported", PluginHostProtocol.METHOD_QR_SCAN_SUPPORTED)
        assertEquals("qr_payload", PluginQrScanContract.PARAM_PAYLOAD)
    }

    private fun validate(document: PluginPageDocument): List<PluginIssue> =
        PluginPageValidator.validate(
            document = document,
            expectedPageId = "home",
            availablePageIds = setOf("home"),
        )

    private fun pageJson(schemaVersion: Int, nodes: String): String = """
        {
          "schemaVersion": $schemaVersion,
          "pageId": "home",
          "title": "扫码",
          "nodes": $nodes
        }
    """.trimIndent()
}
