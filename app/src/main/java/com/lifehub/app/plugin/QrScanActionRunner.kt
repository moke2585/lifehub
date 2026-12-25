package com.lifehub.app.plugin

import com.lifehub.pluginapi.PluginActionRequest
import com.lifehub.pluginapi.PluginActionResult
import com.lifehub.pluginapi.PluginQrScanContract

/** 宿主扫码页的返回：识别到的二维码文本，或权限/相机错误说明。 */
internal data class QrScanOutcome(
    val payload: String? = null,
    val error: String? = null,
)

/**
 * 执行插件动作，并在插件返回 [PluginActionResult.RequestQrScan] 时插入宿主扫码流程：
 *
 * 1. 用 [requestQrScan] 打开扫码页并等待结果；
 * 2. 用户取消且无错误 → 返回 Success，不再回调插件；
 * 3. 权限/相机错误 → 返回 ShowMessage 展示错误；
 * 4. 识别成功 → 以 `onResultActionId` 和 `qr_payload` 再调用插件一次，返回其最终结果。
 *
 * 只允许插入一次扫码，避免插件返回重复的扫码请求造成循环。
 */
internal suspend fun runActionWithQrScan(
    initial: PluginActionRequest,
    onAction: suspend (PluginActionRequest) -> PluginActionResult,
    requestQrScan: suspend (PluginActionResult.RequestQrScan) -> QrScanOutcome,
): PluginActionResult {
    var current = initial
    var scanned = false
    while (true) {
        val result = onAction(current)
        if (result is PluginActionResult.RequestQrScan) {
            if (scanned) return PluginActionResult.Failure("扫码回调异常")
            scanned = true
            val outcome = requestQrScan(result)
            val payload = outcome.payload
            if (payload == null) {
                val error = outcome.error
                return if (error.isNullOrBlank()) {
                    PluginActionResult.Success
                } else {
                    PluginActionResult.ShowMessage(error)
                }
            }
            current = current.copy(
                actionId = result.onResultActionId,
                params = current.params + (PluginQrScanContract.PARAM_PAYLOAD to payload),
            )
            continue
        }
        return result
    }
}
