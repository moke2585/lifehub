package com.lifehub.app.plugin

import com.lifehub.pluginapi.PluginActionRequest
import com.lifehub.pluginapi.PluginActionResult
import com.lifehub.pluginapi.PluginQrScanContract
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QrScanActionRunnerTest {

    private val initial = PluginActionRequest(
        pluginId = "com.example.qr",
        pageId = "lobby",
        actionId = "scan",
        params = mapOf("gameId" to "2048"),
    )

    @Test
    fun scanSuccessCallsFollowUpActionWithPayloadAndOriginalParams() = runBlocking {
        val seen = mutableListOf<PluginActionRequest>()
        val scanRequests = mutableListOf<PluginActionResult.RequestQrScan>()
        var scans = 0
        val result = runActionWithQrScan(
            initial = initial,
            onAction = { request ->
                seen += request
                if (seen.size == 1) {
                    PluginActionResult.RequestQrScan(
                        onResultActionId = "scan_result",
                        title = "扫码",
                        hint = "对准二维码",
                    )
                } else {
                    PluginActionResult.Refresh(message = "ok", sourceIds = listOf("lobby_state"))
                }
            },
            requestQrScan = { request ->
                scans += 1
                scanRequests += request
                QrScanOutcome(payload = "lifehub://playfun/join?host=10.0.0.2&port=1234")
            },
        )

        assertEquals(1, scans)
        assertEquals("扫码", scanRequests.single().title)
        assertEquals(2, seen.size)
        assertEquals("scan_result", seen[1].actionId)
        assertEquals("lifehub://playfun/join?host=10.0.0.2&port=1234", seen[1].params[PluginQrScanContract.PARAM_PAYLOAD])
        assertEquals("2048", seen[1].params["gameId"])
        assertTrue(result is PluginActionResult.Refresh)
    }

    @Test
    fun cancelReturnsSuccessWithoutFollowUpAndErrorShowsMessage() = runBlocking {
        var calls = 0
        val cancelled = runActionWithQrScan(
            initial = initial,
            onAction = { calls += 1; PluginActionResult.RequestQrScan("scan_result") },
            requestQrScan = { QrScanOutcome() },
        )
        assertEquals(1, calls)
        assertEquals(PluginActionResult.Success, cancelled)

        val failed = runActionWithQrScan(
            initial = initial,
            onAction = { PluginActionResult.RequestQrScan("scan_result") },
            requestQrScan = { QrScanOutcome(error = "需要相机权限") },
        )
        assertEquals(PluginActionResult.ShowMessage("需要相机权限"), failed)
    }

    @Test
    fun secondScanRequestStopsWithFailure() = runBlocking {
        val result = runActionWithQrScan(
            initial = initial,
            onAction = { PluginActionResult.RequestQrScan("scan_again") },
            requestQrScan = { QrScanOutcome(payload = "payload") },
        )
        assertEquals(PluginActionResult.Failure("扫码回调异常"), result)
    }

    @Test
    fun normalActionResultPassesThroughWithoutScanning() = runBlocking {
        var scans = 0
        val expected = PluginActionResult.Navigate("play", mapOf("mode" to "lan"))
        val result = runActionWithQrScan(
            initial = initial,
            onAction = { expected },
            requestQrScan = { scans += 1; QrScanOutcome(payload = "x") },
        )
        assertEquals(0, scans)
        assertEquals(expected, result)
    }
}
