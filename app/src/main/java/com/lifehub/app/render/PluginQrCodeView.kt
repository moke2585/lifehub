package com.lifehub.app.render

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.lifehub.app.R
import com.lifehub.app.qr.encodeQrMatrix
import com.lifehub.pluginapi.PluginDataLimits
import com.lifehub.pluginapi.PluginDataResult
import com.lifehub.pluginapi.PluginNode

/**
 * qrCode 节点：把数据源中的文本在宿主本地渲染为二维码。
 *
 * 颜色固定黑白以保证深/浅色主题下都能被相机识别；payload 为空时不渲染。
 */
@Composable
internal fun PluginQrCodeView(node: PluginNode.QrCode, data: PluginDataResult?) {
    val qr = data?.takeIf { !it.isError }?.qrCode ?: return
    val payload = qr.payload.trim()
    if (payload.isEmpty()) return
    val sizeDp = node.sizeDp.coerceIn(96, 320)
    val matrix = remember(payload) { encodeQrMatrix(payload) }
    val label = qr.label.trim().take(PluginDataLimits.MAX_QR_LABEL_LENGTH)
    val hint = qr.hint.trim().take(PluginDataLimits.MAX_QR_HINT_LENGTH)
    val description = listOf(label, hint)
        .filter { it.isNotBlank() }
        .joinToString("，")
        .ifBlank { "二维码" }
    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (label.isNotBlank()) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                if (matrix == null) {
                    Text(
                        text = stringResource(R.string.qr_generate_failed),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .background(Color.White, RoundedCornerShape(12.dp))
                            .padding(10.dp),
                    ) {
                        Canvas(
                            modifier = Modifier
                                .size(sizeDp.dp)
                                .semantics { contentDescription = description },
                        ) {
                            val cols = matrix.width
                            val rows = matrix.height
                            val cell = minOf(size.width / cols, size.height / rows)
                            val offsetX = (size.width - cell * cols) / 2f
                            val offsetY = (size.height - cell * rows) / 2f
                            drawRect(Color.White, Offset.Zero, size)
                            for (y in 0 until rows) {
                                for (x in 0 until cols) {
                                    if (matrix.get(x, y)) {
                                        drawRect(
                                            color = Color.Black,
                                            topLeft = Offset(offsetX + x * cell, offsetY + y * cell),
                                            size = Size(cell + 0.5f, cell + 0.5f),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                if (hint.isNotBlank()) {
                    Text(
                        text = hint,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}
