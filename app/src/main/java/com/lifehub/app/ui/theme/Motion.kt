package com.lifehub.app.ui.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import java.util.Locale

/**
 * 按钮按压反馈：按下时缩到 98%，松开回弹。
 * 默认跟随系统动画设置；开启“减少动效”后保持 1.0。
 */
@Composable
fun rememberPressScale(
    interactionSource: MutableInteractionSource,
    enabled: Boolean = true,
): Float {
    val pressed by interactionSource.collectIsPressedAsState()
    val reduceMotion = LocalReduceMotion.current
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled && !reduceMotion) 0.96f else 1f,
        animationSpec = LifeHubMotion.springExpressive,
        label = "press-scale",
    )
    return scale
}

/** 按压缩放的 Modifier 形式：配合 [MutableInteractionSource] 给可点击容器加回弹。 */
@Composable
fun Modifier.pressScale(
    interactionSource: MutableInteractionSource,
    enabled: Boolean = true,
): Modifier {
    val scale = rememberPressScale(interactionSource, enabled)
    return this.graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/** 数值从 0 缓动到目标值；开启“减少动效”时直接返回目标值。 */
@Composable
fun rememberAnimatedNumber(
    target: Float,
    durationMillis: Int = LifeHubMotion.long,
): Float {
    val reduceMotion = LocalReduceMotion.current
    val animatable = remember { Animatable(if (reduceMotion) target else 0f) }
    LaunchedEffect(target, reduceMotion) {
        if (reduceMotion) {
            animatable.snapTo(target)
        } else {
            animatable.animateTo(
                targetValue = target,
                animationSpec = tween(
                    durationMillis = durationMillis,
                    easing = LifeHubMotion.emphasizedDecelerate,
                ),
            )
        }
    }
    return animatable.value
}

private val NUMERIC_SEGMENT = Regex("""[-+]?\d[\d,]*\.?\d*""")

/**
 * 让带数字的文本滚动到新值，保留原有的前后缀、小数位与千分位。
 *
 * 只用于指标数值（如金额、计数）；掩码或没有数字的文本原样返回。
 */
@Composable
fun rememberAnimatedNumericText(
    text: String,
    durationMillis: Int = LifeHubMotion.long,
): String {
    val reduceMotion = LocalReduceMotion.current
    val match = remember(text) { NUMERIC_SEGMENT.find(text) }
    val target = remember(text) { match?.value?.removePrefix("+")?.replace(",", "")?.toDoubleOrNull() }
    if (match == null || target == null || reduceMotion) return text

    val raw = match.value
    val signPrefix = if (raw.startsWith("+")) "+" else ""
    val decimals = remember(text) { raw.substringAfter('.', "").length }
    val grouped = remember(text) { raw.contains(',') }
    // 用 0..1 的进度乘目标值：终点精确等于原文本，金额不会被浮点误差带偏。
    val progress = remember { Animatable(0f) }
    LaunchedEffect(text) {
        progress.animateTo(
            targetValue = 1f,
            animationSpec = tween(
                durationMillis = durationMillis,
                easing = LifeHubMotion.emphasizedDecelerate,
            ),
        )
    }
    val pattern = if (grouped) "%,.${decimals}f" else "%.${decimals}f"
    val formatted = String.format(Locale.US, pattern, target * progress.value.toDouble())
    return text.replaceRange(match.range, signPrefix + formatted)
}

/** 骨架屏流光进度（0..1）；开启“减少动效”时固定为 0，等价于静态占位。 */
@Composable
fun rememberShimmerProgress(): Float {
    val transition = rememberInfiniteTransition(label = "shimmer")
    val progress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1_200, easing = LinearEasing),
        ),
        label = "shimmerProgress",
    )
    return if (LocalReduceMotion.current) 0f else progress
}

/** 骨架屏占位：一道从左到右扫过的流光。 */
@Composable
fun Modifier.shimmer(shape: Shape): Modifier {
    val progress = rememberShimmerProgress()
    val base = MaterialTheme.colorScheme.surfaceVariant
    val highlight = MaterialTheme.colorScheme.surfaceContainerHighest
    return this
        .clip(shape)
        .drawBehind {
            val width = size.width
            if (width <= 0f) return@drawBehind
            val start = -width + progress * (2f * width)
            drawRect(
                brush = Brush.linearGradient(
                    colors = listOf(base, highlight, base),
                    start = Offset(start, 0f),
                    end = Offset(start + width, 0f),
                ),
            )
        }
}

/**
 * 列表项错峰入场：淡入 + 12dp 上浮 + 轻微放大。
 * 首次进入时播放一次；开启“减少动效”后直接显示终态。
 */
@Composable
fun Modifier.staggeredAppearance(index: Int): Modifier {
    val reduceMotion = LocalReduceMotion.current
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { visible = true }
    val alpha by animateFloatAsState(
        targetValue = if (visible || reduceMotion) 1f else 0f,
        animationSpec = tween(
            durationMillis = LifeHubMotion.medium,
            delayMillis = index.coerceIn(0, 6) * 40,
        ),
        label = "stagger-alpha",
    )
    return graphicsLayer {
        this.alpha = alpha
        translationY = 12.dp.toPx() * (1f - alpha)
        val scale = 0.97f + 0.03f * alpha
        scaleX = scale
        scaleY = scale
    }
}
