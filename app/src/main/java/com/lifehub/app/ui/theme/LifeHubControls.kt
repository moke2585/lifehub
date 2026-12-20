package com.lifehub.app.ui.theme

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.lifehub.app.R

/**
 * 带水彩笔触与柔光层次的进度条：只负责视觉表现，语义与原 Material 进度条一致。
 * 深浅主题通过传入颜色自适应，纹理来自生成的无缝笔触素材。
 */
@Composable
fun LifeHubProgressBar(
    progress: () -> Float,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = MaterialTheme.colorScheme.surfaceVariant,
    height: Dp = 8.dp,
) {
    val target = progress().coerceIn(0f, 1f)
    val reduceMotion = LocalReduceMotion.current
    val animated by animateFloatAsState(
        targetValue = target,
        animationSpec = if (reduceMotion) {
            tween(0)
        } else {
            tween(LifeHubMotion.medium, easing = LifeHubMotion.emphasized)
        },
        label = "lifehub-progress",
    )
    val shown = if (reduceMotion) target else animated
    val outline = MaterialTheme.colorScheme.outlineVariant
    val texture = ImageBitmap.imageResource(R.drawable.progress_brush)
    val fillBrush = remember(color) {
        Brush.horizontalGradient(
            0f to lerp(color, Color.Black, 0.10f),
            0.45f to color,
            1f to lerp(color, Color.White, 0.22f),
        )
    }
    val trackBrush = remember(trackColor) {
        Brush.verticalGradient(
            0f to lerp(trackColor, Color.Black, 0.05f),
            1f to trackColor,
        )
    }
    Box(
        modifier = modifier
            .height(height)
            .clip(CircleShape)
            .semantics { progressBarRangeInfo = ProgressBarRangeInfo(target, 0f..1f) },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val radius = CornerRadius(size.height / 2f, size.height / 2f)
            drawRoundRect(brush = trackBrush, cornerRadius = radius)
            drawRoundRect(
                color = outline.copy(alpha = 0.45f),
                cornerRadius = radius,
                style = Stroke(width = 1.dp.toPx().coerceAtLeast(1f)),
            )
            val fillWidth = size.width * shown
            if (fillWidth > 0f) {
                clipRect(left = 0f, top = 0f, right = fillWidth, bottom = size.height) {
                    drawRoundRect(brush = fillBrush, cornerRadius = radius)
                    drawImage(
                        image = texture,
                        srcOffset = IntOffset.Zero,
                        srcSize = IntSize(texture.width, texture.height),
                        dstOffset = IntOffset.Zero,
                        dstSize = IntSize(
                            size.width.toInt().coerceAtLeast(1),
                            size.height.toInt().coerceAtLeast(1),
                        ),
                        alpha = 0.5f,
                    )
                    drawRoundRect(
                        brush = Brush.verticalGradient(
                            0f to Color.White.copy(alpha = 0.28f),
                            0.55f to Color.White.copy(alpha = 0f),
                        ),
                        cornerRadius = radius,
                    )
                }
            }
        }
    }
}

/** 不确定进度条：以柔和光带扫过轨道，仅用于备份等耗时操作的视觉反馈。 */
@Composable
fun LifeHubLoadingBar(
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    height: Dp = 6.dp,
) {
    val reduceMotion = LocalReduceMotion.current
    val transition = rememberInfiniteTransition(label = "lifehub-loading")
    val sweep by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1_400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "lifehub-loading-sweep",
    )
    val scheme = MaterialTheme.colorScheme
    val texture = ImageBitmap.imageResource(R.drawable.progress_brush)
    Box(
        modifier = modifier
            .height(height)
            .clip(CircleShape)
            .semantics { progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val radius = CornerRadius(size.height / 2f, size.height / 2f)
            drawRoundRect(color = scheme.surfaceVariant, cornerRadius = radius)
            drawRoundRect(
                color = scheme.outlineVariant.copy(alpha = 0.45f),
                cornerRadius = radius,
                style = Stroke(width = 1.dp.toPx().coerceAtLeast(1f)),
            )
            if (reduceMotion) {
                drawRoundRect(color = color.copy(alpha = 0.45f), cornerRadius = radius)
            } else {
                val bandWidth = size.width * 0.34f
                val bandLeft = -bandWidth + (size.width + bandWidth) * sweep
                val bandRight = bandLeft + bandWidth
                clipRect(
                    left = bandLeft.coerceAtLeast(0f),
                    top = 0f,
                    right = bandRight.coerceAtMost(size.width),
                    bottom = size.height,
                ) {
                    drawRect(
                        brush = Brush.horizontalGradient(
                            0f to Color.Transparent,
                            0.5f to color,
                            1f to Color.Transparent,
                            startX = bandLeft,
                            endX = bandRight,
                        ),
                    )
                    drawImage(
                        image = texture,
                        srcOffset = IntOffset.Zero,
                        srcSize = IntSize(texture.width, texture.height),
                        dstOffset = IntOffset.Zero,
                        dstSize = IntSize(
                            size.width.toInt().coerceAtLeast(1),
                            size.height.toInt().coerceAtLeast(1),
                        ),
                        alpha = 0.4f,
                    )
                }
            }
        }
    }
}

/** 统一的开关注释：保留 Material Switch 行为，选中态拇指加入小勾与水彩同系的配色。 */
@Composable
fun LifeHubSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val scheme = MaterialTheme.colorScheme
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier,
        enabled = enabled,
        colors = SwitchDefaults.colors(
            checkedThumbColor = scheme.onPrimary,
            checkedTrackColor = scheme.primary,
            checkedBorderColor = scheme.primary,
            checkedIconColor = scheme.primary,
            uncheckedThumbColor = scheme.outline,
            uncheckedTrackColor = scheme.surfaceContainerHighest,
            uncheckedBorderColor = scheme.outline,
        ),
        thumbContent = if (checked) {
            {
                Icon(
                    painter = painterResource(R.drawable.ic_check),
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = scheme.primary,
                )
            }
        } else {
            null
        },
    )
}

/** 主行动按钮：保留 Material Button 的语义、涟漪与触控尺寸，仅叠加渐变底色与顶部柔光。 */
@Composable
fun LifeHubPrimaryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    interactionSource: MutableInteractionSource? = null,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    content: @Composable RowScope.() -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val fill = remember(scheme.primary, scheme.secondary, scheme.tertiary, enabled) {
        if (enabled) {
            Brush.linearGradient(
                colors = listOf(
                    lerp(scheme.primary, scheme.secondary, 0.30f),
                    scheme.primary,
                    lerp(scheme.primary, scheme.tertiary, 0.30f),
                ),
            )
        } else {
            SolidColor(scheme.onSurface.copy(alpha = 0.12f))
        }
    }
    Button(
        onClick = onClick,
        modifier = modifier.drawBehind {
            val radius = CornerRadius(size.height / 2f, size.height / 2f)
            drawRoundRect(brush = fill, cornerRadius = radius)
            if (enabled) {
                drawRoundRect(
                    brush = Brush.verticalGradient(
                        0f to Color.White.copy(alpha = 0.22f),
                        0.5f to Color.White.copy(alpha = 0f),
                    ),
                    cornerRadius = radius,
                )
            }
        },
        enabled = enabled,
        shape = CircleShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = Color.Transparent,
            contentColor = scheme.onPrimary,
            disabledContainerColor = Color.Transparent,
            disabledContentColor = scheme.onSurface.copy(alpha = 0.38f),
        ),
        elevation = ButtonDefaults.buttonElevation(
            defaultElevation = 0.dp,
            pressedElevation = 0.dp,
            focusedElevation = 0.dp,
            hoveredElevation = 0.dp,
            disabledElevation = 0.dp,
        ),
        interactionSource = interactionSource,
        contentPadding = contentPadding,
        content = content,
    )
}

/** 暖奶油底插画徽章：用于搜索、市场与错误等空态，与首页工具插画保持同一视觉语言。 */
@Composable
fun LifeHubArtBadge(
    @DrawableRes art: Int,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(LifeHubExpressiveShapes.badge)
            .background(Color(0xFFFBF6E4)),
    ) {
        Image(
            painter = painterResource(art),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
    }
}
