package com.lifehub.app.render

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.lifehub.app.plugin.art.LocalPluginArtRepository
import com.lifehub.app.ui.theme.LifeHubSpacing
import com.lifehub.pluginapi.PluginAction
import com.lifehub.pluginapi.PluginBookData
import com.lifehub.pluginapi.PluginBookPage
import com.lifehub.pluginapi.PluginBookSticker
import com.lifehub.pluginapi.PluginButtonEmphasis
import com.lifehub.pluginapi.PluginDataResult
import com.lifehub.pluginapi.PluginNode
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.launch

/**
 * 通用 3D 立体翻书阅读器（bookReader 节点）。
 *
 * - 外层保留桌面材质背景与充足留白，突出实体精装书摆放在桌面的立体空间感；
 * - 书本具备多层纸页厚度边、左侧装订书脊凹槽阴影、右下角纸页微翘折角；
 * - 支持跟手水平滑动 3D 翻页（绕左侧书脊轴 rotationY 翻转 + 动态折痕光影与下页投影），
 *   也支持轻点边缘或下方书签栏快速翻页。
 */
@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun PluginBookReaderView(
    node: PluginNode.BookReader,
    data: PluginDataResult?,
    onTrigger: (PluginAction) -> Unit,
    onRegionTrigger: (PluginAction, Map<String, String>) -> Unit,
) {
    val book = data?.book
    if (book == null) {
        if (data == null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(260.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "正在翻开书页…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            BookEmptyCard(
                title = data.emptyTitle.ifBlank { node.emptyTitle },
                message = data.emptyMessage.ifBlank { node.emptyMessage },
                actionLabel = node.emptyActionLabel,
                action = node.emptyAction,
                onTrigger = onTrigger,
            )
        }
        return
    }

    val identity = LocalPluginRenderIdentity.current
    val pluginId = identity?.pluginId.orEmpty()
    val pluginVersion = identity?.pluginVersion.orEmpty()
    val artRepository = LocalPluginArtRepository.current
    val scope = rememberCoroutineScope()

    // 总页数：index 0 为封面，1..pages.size 为内页。
    val totalSlots = book.pages.size + 1
    var currentIndex by remember(book.title, book.initialPageIndex, totalSlots) {
        mutableIntStateOf(book.initialPageIndex.coerceIn(0, (totalSlots - 1).coerceAtLeast(0)))
    }

    // 翻页动画进度：0f 静止；0f..1f 表示当前页向左翻往下一页；-1f..0f 表示上一页从左侧翻回当前页。
    val flipProgress = remember { Animatable(0f) }

    val deskBitmap by produceState<ImageBitmap?>(
        initialValue = null,
        pluginId,
        pluginVersion,
        book.deskAsset,
    ) {
        value = if (artRepository != null && pluginId.isNotBlank() && !book.deskAsset.isNullOrBlank()) {
            artRepository.loadMotionBackground(pluginId, pluginVersion, book.deskAsset)
        } else {
            null
        }
    }

    val coverBitmap by produceState<ImageBitmap?>(
        initialValue = null,
        pluginId,
        pluginVersion,
        book.coverAsset,
    ) {
        value = if (artRepository != null && pluginId.isNotBlank() && !book.coverAsset.isNullOrBlank()) {
            artRepository.loadMotionBackground(pluginId, pluginVersion, book.coverAsset)
        } else {
            null
        }
    }

    fun notifyFlip(newIndex: Int) {
        val action = node.flipAction ?: return
        val pageId = if (newIndex == 0) "cover" else book.pages.getOrNull(newIndex - 1)?.id.orEmpty()
        onRegionTrigger(
            action,
            mapOf(
                "pageIndex" to newIndex.toString(),
                "pageId" to pageId,
            ),
        )
    }

    fun animateFlipNext() {
        if (currentIndex >= totalSlots - 1 || flipProgress.isRunning) return
        scope.launch {
            flipProgress.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = 0.86f,
                    stiffness = 240f,
                ),
            )
            currentIndex = (currentIndex + 1).coerceAtMost(totalSlots - 1)
            flipProgress.snapTo(0f)
            notifyFlip(currentIndex)
        }
    }

    fun animateFlipPrev() {
        if (currentIndex <= 0 || flipProgress.isRunning) return
        scope.launch {
            flipProgress.animateTo(
                targetValue = -1f,
                animationSpec = spring(
                    dampingRatio = 0.86f,
                    stiffness = 240f,
                ),
            )
            currentIndex = (currentIndex - 1).coerceAtLeast(0)
            flipProgress.snapTo(0f)
            notifyFlip(currentIndex)
        }
    }

    LaunchedEffect(totalSlots) {
        if (currentIndex >= totalSlots) {
            currentIndex = (totalSlots - 1).coerceAtLeast(0)
        }
    }

    val safeAspect = node.aspectRatio.coerceIn(0.5f, 1.35f)
    val currentPage = if (currentIndex > 0) book.pages.getOrNull(currentIndex - 1) else null

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.md),
    ) {
        // 书桌舞台：保留四周木质桌面，营造精装书摆在桌上的立体感。
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(
                    Brush.linearGradient(
                        colors = listOf(
                            Color(0xFFC9A682),
                            Color(0xFFB38B64),
                            Color(0xFF9C744E),
                        ),
                    ),
                )
                .border(
                    width = 1.dp,
                    color = Color(0x444E342E),
                    shape = RoundedCornerShape(22.dp),
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (deskBitmap != null) {
                Image(
                    bitmap = deskBitmap!!,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize(),
                )
                // 柔和桌面边缘暗角，突出中央台灯光照感。
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(
                            Brush.radialGradient(
                                colors = listOf(
                                    Color(0x08FFF8EC),
                                    Color(0x2E3E2723),
                                ),
                            ),
                        ),
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp, vertical = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // 立体实体书容器
                BoxWithConstraints(
                    modifier = Modifier
                        .widthIn(max = 460.dp)
                        .fillMaxWidth()
                        .aspectRatio(safeAspect),
                    contentAlignment = Alignment.Center,
                ) {
                    val bookWidthPx = with(LocalDensity.current) { maxWidth.toPx().coerceAtLeast(1f) }
                    val progress = flipProgress.value
                    val hasNext = currentIndex < totalSlots - 1
                    val hasPrev = currentIndex > 0

                    // 桌面上的书本多层柔和阴影（右下方偏移模拟左上角灯光）
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .offset(x = 8.dp, y = 10.dp)
                            .clip(RoundedCornerShape(topStart = 6.dp, bottomStart = 6.dp, topEnd = 14.dp, bottomEnd = 14.dp))
                            .background(Color(0x42261710)),
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .offset(x = 4.dp, y = 5.dp)
                            .clip(RoundedCornerShape(topStart = 6.dp, bottomStart = 6.dp, topEnd = 14.dp, bottomEnd = 14.dp))
                            .background(Color(0x36261710)),
                    )

                    // 书本右侧 & 底部的真实纸页堆叠厚度边（有内页时展示厚度层次）
                    val thicknessLayers = (book.pages.size.coerceAtMost(4)).coerceAtLeast(2)
                    for (layer in thicknessLayers downTo 1) {
                        val shift = (layer * 2.2f).dp
                        val shade = 0xFFEDE4D4.toInt() - (layer * 0x060606)
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .offset(x = shift, y = shift * 0.65f)
                                .clip(RoundedCornerShape(topStart = 4.dp, bottomStart = 4.dp, topEnd = 12.dp, bottomEnd = 12.dp))
                                .background(Color(shade))
                                .border(
                                    width = 0.6.dp,
                                    color = Color(0x558D7B68),
                                    shape = RoundedCornerShape(topStart = 4.dp, bottomStart = 4.dp, topEnd = 12.dp, bottomEnd = 12.dp),
                                ),
                        )
                    }

                    // 交互翻页舞台：支持跟手左右拖动手势翻页
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(currentIndex, totalSlots) {
                                detectHorizontalDragGestures(
                                    onDragEnd = {
                                        val p = flipProgress.value
                                        scope.launch {
                                            when {
                                                p > 0.24f && hasNext -> {
                                                    flipProgress.animateTo(
                                                        1f,
                                                        spring(dampingRatio = 0.86f, stiffness = 260f),
                                                    )
                                                    currentIndex = (currentIndex + 1).coerceAtMost(totalSlots - 1)
                                                    flipProgress.snapTo(0f)
                                                    notifyFlip(currentIndex)
                                                }
                                                p < -0.24f && hasPrev -> {
                                                    flipProgress.animateTo(
                                                        -1f,
                                                        spring(dampingRatio = 0.86f, stiffness = 260f),
                                                    )
                                                    currentIndex = (currentIndex - 1).coerceAtLeast(0)
                                                    flipProgress.snapTo(0f)
                                                    notifyFlip(currentIndex)
                                                }
                                                else -> {
                                                    flipProgress.animateTo(
                                                        0f,
                                                        spring(dampingRatio = 0.8f, stiffness = 360f),
                                                    )
                                                }
                                            }
                                        }
                                    },
                                    onDragCancel = {
                                        scope.launch {
                                            flipProgress.animateTo(0f, spring(stiffness = Spring.StiffnessMedium))
                                        }
                                    },
                                    onHorizontalDrag = { change, dragAmount ->
                                        change.consume()
                                        val delta = -dragAmount / (bookWidthPx * 0.85f)
                                        val nextValue = (flipProgress.value + delta).let { candidate ->
                                            when {
                                                candidate > 0f && !hasNext -> 0f
                                                candidate < 0f && !hasPrev -> 0f
                                                else -> candidate.coerceIn(-1f, 1f)
                                            }
                                        }
                                        scope.launch { flipProgress.snapTo(nextValue) }
                                    },
                                )
                            },
                    ) {
                        val density = LocalDensity.current.density

                        if (progress >= 0f) {
                            // 底层：即将露出的下一页
                            if (hasNext && progress > 0.001f) {
                                Box(modifier = Modifier.fillMaxSize()) {
                                    BookSlotContent(
                                        book = book,
                                        slotIndex = currentIndex + 1,
                                        totalPages = book.pages.size,
                                        coverBitmap = coverBitmap,
                                        pluginId = pluginId,
                                        pluginVersion = pluginVersion,
                                        onTapNext = null,
                                        onTapPrev = null,
                                    )
                                    // 翻起的纸页投射到下一页上的动态柔和阴影
                                    val castShadowAlpha = (sin(progress * PI).toFloat() * 0.42f).coerceIn(0f, 0.45f)
                                    val shadowReach = (1f - progress * 0.72f).coerceIn(0.18f, 1f)
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .drawBehind {
                                                drawRect(
                                                    brush = Brush.horizontalGradient(
                                                        colorStops = arrayOf(
                                                            0f to Color.Black.copy(alpha = castShadowAlpha),
                                                            shadowReach to Color.Black.copy(alpha = castShadowAlpha * 0.25f),
                                                            1f to Color.Transparent,
                                                        ),
                                                    ),
                                                )
                                            },
                                    )
                                }
                            }

                            // 顶层：正在绕左侧书脊轴 3D 翻起的当前页
                            val angle = -180f * progress
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .zIndex(2f)
                                    .graphicsLayer {
                                        rotationY = angle
                                        transformOrigin = TransformOrigin(0f, 0.5f)
                                        cameraDistance = 14f * density
                                    },
                            ) {
                                if (angle > -90f) {
                                    BookSlotContent(
                                        book = book,
                                        slotIndex = currentIndex,
                                        totalPages = book.pages.size,
                                        coverBitmap = coverBitmap,
                                        pluginId = pluginId,
                                        pluginVersion = pluginVersion,
                                        onTapNext = if (hasNext) ::animateFlipNext else null,
                                        onTapPrev = if (hasPrev) ::animateFlipPrev else null,
                                    )
                                    // 翻页正面随角度加深的光影与折痕高光
                                    if (progress > 0.01f) {
                                        val shadeAlpha = (progress * 0.34f).coerceIn(0f, 0.35f)
                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .background(
                                                    Brush.horizontalGradient(
                                                        colors = listOf(
                                                            Color.Black.copy(alpha = shadeAlpha * 0.5f),
                                                            Color.White.copy(alpha = shadeAlpha * 0.18f),
                                                            Color.Black.copy(alpha = shadeAlpha),
                                                        ),
                                                    ),
                                                ),
                                        )
                                    }
                                } else {
                                    // 翻过 90° 后的纸张背面质感
                                    BookPageBackFace(isCover = currentIndex == 0)
                                }
                            }
                        } else {
                            // 向右滑翻回上一页：底层是当前页，顶层是上一页从 -180° 盖回 0°
                            val backProgress = abs(progress) // 0f..1f
                            Box(modifier = Modifier.fillMaxSize()) {
                                BookSlotContent(
                                    book = book,
                                    slotIndex = currentIndex,
                                    totalPages = book.pages.size,
                                    coverBitmap = coverBitmap,
                                    pluginId = pluginId,
                                    pluginVersion = pluginVersion,
                                    onTapNext = null,
                                    onTapPrev = null,
                                )
                                val castShadowAlpha = (sin(backProgress * PI).toFloat() * 0.4f).coerceIn(0f, 0.42f)
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(
                                            Brush.horizontalGradient(
                                                colors = listOf(
                                                    Color.Black.copy(alpha = castShadowAlpha),
                                                    Color.Transparent,
                                                ),
                                            ),
                                        ),
                                )
                            }

                            val angle = -180f * (1f - backProgress)
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .zIndex(2f)
                                    .graphicsLayer {
                                        rotationY = angle
                                        transformOrigin = TransformOrigin(0f, 0.5f)
                                        cameraDistance = 14f * density
                                    },
                            ) {
                                if (angle > -90f) {
                                    BookSlotContent(
                                        book = book,
                                        slotIndex = currentIndex - 1,
                                        totalPages = book.pages.size,
                                        coverBitmap = coverBitmap,
                                        pluginId = pluginId,
                                        pluginVersion = pluginVersion,
                                        onTapNext = null,
                                        onTapPrev = null,
                                    )
                                } else {
                                    BookPageBackFace(isCover = currentIndex - 1 == 0)
                                }
                            }
                        }
                    }
                }

                // 桌面上的书签导航条
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = Color(0xEBFAF5EC),
                    shadowElevation = 3.dp,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        TextButton(
                            onClick = ::animateFlipPrev,
                            enabled = currentIndex > 0,
                        ) {
                            Text(
                                text = "◀ 上一页",
                                color = if (currentIndex > 0) Color(0xFF5C4332) else Color(0x665C4332),
                            )
                        }
                        Text(
                            text = if (currentIndex == 0) {
                                "封面 · 共 ${book.pages.size} 页"
                            } else {
                                "第 $currentIndex / ${book.pages.size} 页"
                            },
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                            color = Color(0xFF4A3728),
                            modifier = Modifier.padding(horizontal = 6.dp),
                        )
                        TextButton(
                            onClick = ::animateFlipNext,
                            enabled = currentIndex < totalSlots - 1,
                        ) {
                            Text(
                                text = if (currentIndex == 0 && book.pages.isNotEmpty()) "翻开 ▶" else "下一页 ▶",
                                color = if (currentIndex < totalSlots - 1) Color(0xFF5C4332) else Color(0x665C4332),
                            )
                        }
                    }
                }
            }
        }

        // 当前页的快捷操作区（如贴贴纸、编辑、收藏，或者空书引导）
        if (currentPage != null && currentPage.actions.isNotEmpty()) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(LifeHubSpacing.sm, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.xs),
            ) {
                currentPage.actions.forEach { itemAction ->
                    when (itemAction.emphasis) {
                        PluginButtonEmphasis.PRIMARY -> Button(onClick = { onTrigger(itemAction.action) }) {
                            Text(itemAction.label)
                        }
                        PluginButtonEmphasis.SECONDARY -> FilledTonalButton(onClick = { onTrigger(itemAction.action) }) {
                            Text(itemAction.label)
                        }
                    }
                }
            }
        } else if (book.pages.isEmpty() && node.emptyAction != null && !node.emptyActionLabel.isNullOrBlank()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
            ) {
                Button(onClick = { onTrigger(node.emptyAction!!) }) {
                    Text(node.emptyActionLabel!!)
                }
            }
        }
    }
}

@Composable
private fun BookPageBackFace(isCover: Boolean) {
    val shape = RoundedCornerShape(topStart = 4.dp, bottomStart = 4.dp, topEnd = 12.dp, bottomEnd = 12.dp)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .clip(shape)
            .background(
                Brush.horizontalGradient(
                    colors = if (isCover) {
                        listOf(Color(0xFFE7DAC6), Color(0xFFF3EBDD), Color(0xFFDFCFB6))
                    } else {
                        listOf(Color(0xFFF0E8DA), Color(0xFFF9F4EA), Color(0xFFE9DEC9))
                    },
                ),
            )
            .border(0.8.dp, Color(0x448D7B68), shape),
    )
}

@Composable
private fun BookSlotContent(
    book: PluginBookData,
    slotIndex: Int,
    totalPages: Int,
    coverBitmap: ImageBitmap?,
    pluginId: String,
    pluginVersion: String,
    onTapNext: (() -> Unit)?,
    onTapPrev: (() -> Unit)?,
) {
    if (slotIndex == 0) {
        BookCoverPage(
            book = book,
            totalPages = totalPages,
            coverBitmap = coverBitmap,
            onTapOpen = onTapNext,
        )
    } else {
        val page = book.pages.getOrNull(slotIndex - 1) ?: return
        BookInnerPage(
            page = page,
            pageNumber = slotIndex,
            totalPages = totalPages,
            pluginId = pluginId,
            pluginVersion = pluginVersion,
            onTapNext = onTapNext,
            onTapPrev = onTapPrev,
        )
    }
}

@Composable
private fun BookCoverPage(
    book: PluginBookData,
    totalPages: Int,
    coverBitmap: ImageBitmap?,
    onTapOpen: (() -> Unit)?,
) {
    val shape = RoundedCornerShape(topStart = 5.dp, bottomStart = 5.dp, topEnd = 14.dp, bottomEnd = 14.dp)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xFFE8D5C4), Color(0xFFD5B9A1)),
                ),
            )
            .border(1.dp, Color(0x555D4037), shape)
            .then(
                if (onTapOpen != null) Modifier.clickable(onClick = onTapOpen) else Modifier,
            ),
    ) {
        if (coverBitmap != null) {
            Image(
                bitmap = coverBitmap,
                contentDescription = book.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }

        // 左侧精装布艺书脊压痕与装订阴影
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .width(22.dp)
                .background(
                    Brush.horizontalGradient(
                        colorStops = arrayOf(
                            0f to Color(0x552B1B12),
                            0.42f to Color(0x18FFFFFF),
                            0.62f to Color(0x402B1B12),
                            0.78f to Color(0x15FFFFFF),
                            1f to Color.Transparent,
                        ),
                    ),
                ),
        )

        // 右侧手账弹力束带装饰
        Box(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 18.dp)
                .fillMaxHeight()
                .width(12.dp)
                .background(Color(0x444A3528)),
        )

        // 中央复古纸质书签标题牌
        Surface(
            modifier = Modifier
                .align(Alignment.Center)
                .padding(horizontal = 36.dp),
            shape = RoundedCornerShape(14.dp),
            color = Color(0xEBFCF8F0),
            shadowElevation = 4.dp,
            border = androidx.compose.foundation.BorderStroke(1.dp, Color(0x66B08D6A)),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 22.dp, vertical = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = book.title.ifBlank { "我的手账本" },
                    style = MaterialTheme.typography.headlineSmall.copy(
                        fontFamily = FontFamily.Serif,
                        fontWeight = FontWeight.SemiBold,
                    ),
                    color = Color(0xFF3E2E22),
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (book.subtitle.isNotBlank()) {
                    Text(
                        text = book.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF7B6350),
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val badge = book.coverBadge.ifBlank { if (totalPages > 0) "共收录 $totalPages 页" else "等待写下第一页" }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = Color(0x22A87C56),
                ) {
                    Text(
                        text = badge,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF6B4F3B),
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                    )
                }
            }
        }

        if (onTapOpen != null) {
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(14.dp),
                shape = RoundedCornerShape(999.dp),
                color = Color(0xDDFBF6EC),
            ) {
                Text(
                    text = "轻点或左滑翻开 ›",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFF5C4332),
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
        }
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun BookInnerPage(
    page: PluginBookPage,
    pageNumber: Int,
    totalPages: Int,
    pluginId: String,
    pluginVersion: String,
    onTapNext: (() -> Unit)?,
    onTapPrev: (() -> Unit)?,
) {
    val artRepository = LocalPluginArtRepository.current
    val paperBitmap by produceState<ImageBitmap?>(
        initialValue = null,
        pluginId,
        pluginVersion,
        page.paperAsset,
    ) {
        value = if (artRepository != null && pluginId.isNotBlank() && !page.paperAsset.isNullOrBlank()) {
            artRepository.loadMotionBackground(pluginId, pluginVersion, page.paperAsset)
        } else {
            null
        }
    }
    val headerBitmap by produceState<ImageBitmap?>(
        initialValue = null,
        pluginId,
        pluginVersion,
        page.headerArtAsset,
    ) {
        value = if (artRepository != null && pluginId.isNotBlank() && !page.headerArtAsset.isNullOrBlank()) {
            artRepository.loadMotionAsset(pluginId, pluginVersion, page.headerArtAsset)
        } else {
            null
        }
    }

    val shape = RoundedCornerShape(topStart = 3.dp, bottomStart = 3.dp, topEnd = 12.dp, bottomEnd = 12.dp)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .clip(shape)
            .background(Color(0xFFFAF5EA))
            .border(0.8.dp, Color(0x448D7B68), shape),
    ) {
        // 真实纸张底纹
        if (paperBitmap != null) {
            Image(
                bitmap = paperBitmap!!,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }

        // 左侧装订中缝柔和阴影（让页面呈现真实翻开后的纸面弧度）
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .width(24.dp)
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(
                            Color(0x303E2723),
                            Color(0x123E2723),
                            Color.Transparent,
                        ),
                    ),
                ),
        )

        // 顶部柔和和纸胶带装饰条
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 6.dp)
                .width(86.dp)
                .height(14.dp)
                .graphicsLayer { rotationZ = -1.6f }
                .clip(RoundedCornerShape(2.dp))
                .background(Color(0x55E2A68C)),
        )

        // 正文排版内容区
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 24.dp, end = 18.dp, top = 24.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // 顶部：日期邮戳 + 心情/天气手绘贴纸
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    if (page.dateStamp.isNotBlank()) {
                        Text(
                            text = page.dateStamp,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontFamily = FontFamily.Serif,
                                letterSpacing = 0.8.sp,
                                fontWeight = FontWeight.Medium,
                            ),
                            color = Color(0xFF8C6247),
                        )
                    }
                    if (page.badge.isNotBlank()) {
                        Text(
                            text = page.badge,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF9A7B64),
                        )
                    }
                }
                if (headerBitmap != null) {
                    Image(
                        bitmap = headerBitmap!!,
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .size(44.dp)
                            .graphicsLayer { rotationZ = 5f },
                    )
                }
            }

            // 手账手绘感细分隔线
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(Color(0x33A0846C)),
            )

            // 标题
            if (page.title.isNotBlank()) {
                Text(
                    text = page.title,
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontFamily = FontFamily.Serif,
                        fontWeight = FontWeight.SemiBold,
                        lineHeight = 28.sp,
                    ),
                    color = Color(0xFF33261D),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (page.subtitle.isNotBlank()) {
                Text(
                    text = page.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF7D6654),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            // 正文（支持长文在纸页内自然上下滚动）
            val scrollState = rememberScrollState()
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(scrollState),
            ) {
                Text(
                    text = page.body.ifBlank { "这一页留白了，点下方按钮可以补充文字或贴上贴纸。" },
                    style = MaterialTheme.typography.bodyMedium.copy(
                        lineHeight = 23.sp,
                        letterSpacing = 0.25.sp,
                    ),
                    color = if (page.body.isNotBlank()) Color(0xFF42342A) else Color(0x887A685A),
                )
            }

            // 标签胶囊
            if (page.tags.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    page.tags.forEach { tag ->
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = Color(0x22B68963),
                        ) {
                            Text(
                                text = "#$tag",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFF6F513D),
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
            }

            if (page.footer.isNotBlank()) {
                Text(
                    text = page.footer,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFF8C7462),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        // 自由贴纸图层（按归一化坐标与手贴微倾角度叠在纸面上）
        if (page.stickers.isNotEmpty()) {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val pageW = maxWidth
                val pageH = maxHeight
                val density = LocalDensity.current
                page.stickers.forEach { sticker ->
                    BookStickerOverlay(
                        sticker = sticker,
                        pageWidthPx = with(density) { pageW.toPx() },
                        pageHeightPx = with(density) { pageH.toPx() },
                        pageWidthDp = pageW,
                        pluginId = pluginId,
                        pluginVersion = pluginVersion,
                    )
                }
            }
        }

        // 页码印记
        Text(
            text = "— $pageNumber / $totalPages —",
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Serif),
            color = Color(0x99806753),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 10.dp),
        )

        // 右下角真实纸张微翘折角视觉暗示（可点击快速翻下一页）
        if (onTapNext != null) {
            Canvas(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(28.dp)
                    .clickable(onClick = onTapNext),
            ) {
                val w = size.width
                val h = size.height
                val curl = Path().apply {
                    moveTo(w, 0f)
                    lineTo(w, h)
                    lineTo(0f, h)
                    close()
                }
                drawPath(
                    path = curl,
                    brush = Brush.linearGradient(
                        colors = listOf(Color(0x337A624B), Color(0x66D5C4AC)),
                        start = Offset(0f, h),
                        end = Offset(w, 0f),
                    ),
                )
                drawLine(
                    color = Color(0x448D755E),
                    start = Offset(0f, h),
                    end = Offset(w, 0f),
                    strokeWidth = 1.2f,
                )
            }
        }

        // 左右两侧边缘轻点翻页热区
        if (onTapPrev != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .width(26.dp)
                    .fillMaxHeight(0.7f)
                    .clickable(onClick = onTapPrev),
            )
        }
        if (onTapNext != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .width(26.dp)
                    .fillMaxHeight(0.7f)
                    .clickable(onClick = onTapNext),
            )
        }
    }
}

@Composable
private fun BookStickerOverlay(
    sticker: PluginBookSticker,
    pageWidthPx: Float,
    pageHeightPx: Float,
    pageWidthDp: androidx.compose.ui.unit.Dp,
    pluginId: String,
    pluginVersion: String,
) {
    val artRepository = LocalPluginArtRepository.current
    val bitmap by produceState<ImageBitmap?>(
        initialValue = null,
        pluginId,
        pluginVersion,
        sticker.artAsset,
    ) {
        value = if (artRepository != null && pluginId.isNotBlank()) {
            artRepository.loadMotionAsset(pluginId, pluginVersion, sticker.artAsset)
        } else {
            null
        }
    }
    if (bitmap == null) return
    val sizeDp = pageWidthDp * sticker.widthFraction.coerceIn(0.08f, 0.5f)
    val sizePx = with(LocalDensity.current) { sizeDp.toPx() }
    val leftPx = (sticker.x * pageWidthPx - sizePx / 2f).roundToInt()
    val topPx = (sticker.y * pageHeightPx - sizePx / 2f).roundToInt()
    Image(
        bitmap = bitmap!!,
        contentDescription = null,
        contentScale = ContentScale.Fit,
        modifier = Modifier
            .offset { IntOffset(leftPx, topPx) }
            .size(sizeDp)
            .graphicsLayer {
                rotationZ = sticker.rotation
            },
    )
}

@Composable
private fun BookEmptyCard(
    title: String,
    message: String,
    actionLabel: String?,
    action: PluginAction?,
    onTrigger: (PluginAction) -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(LifeHubSpacing.xl),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.sm),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
            )
            if (message.isNotBlank()) {
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            if (!actionLabel.isNullOrBlank() && action != null) {
                Spacer(Modifier.height(LifeHubSpacing.xs))
                OutlinedButton(onClick = { onTrigger(action) }) {
                    Text(actionLabel)
                }
            }
        }
    }
}
