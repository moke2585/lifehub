package com.lifehub.app.qr

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.BitMatrix
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/**
 * 宿主本地的二维码编解码实现（ZXing core，纯 JVM，不依赖 Google Play 服务）。
 *
 * 编码只生成模块矩阵（含静区），由渲染器按 Composable 像素尺寸绘制；
 * 解码直接消费相机 Y 平面的亮度数组，供 [com.lifehub.app.host.HostQrScanActivity] 使用。
 */
internal fun encodeQrMatrix(payload: String): BitMatrix? {
    val text = payload.trim()
    if (text.isEmpty()) return null
    return runCatching {
        QRCodeWriter().encode(
            text,
            BarcodeFormat.QR_CODE,
            1,
            1,
            mapOf(
                EncodeHintType.CHARACTER_SET to "UTF-8",
                EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
                EncodeHintType.MARGIN to 2,
            ),
        )
    }.getOrNull()
}

internal fun decodeQrLuma(luma: ByteArray, width: Int, height: Int): String? {
    if (width <= 0 || height <= 0 || luma.size < width * height) return null
    val text = runCatching {
        val source = PlanarYUVLuminanceSource(luma, width, height, 0, 0, width, height, false)
        val reader = MultiFormatReader().apply {
            setHints(
                mapOf(
                    DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
                    DecodeHintType.TRY_HARDER to true,
                ),
            )
        }
        reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).text
    }.getOrNull()
    return text?.trim()?.takeIf { it.isNotEmpty() }
}
