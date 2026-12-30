package com.lifehub.app.ui

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lifehub.aiharness.AiChatMessage
import com.lifehub.aiharness.LlmImage
import com.lifehub.aiharness.PluginToolRisk
import com.lifehub.app.R
import com.lifehub.app.ai.AiAssistantUiState
import com.lifehub.app.ai.AiAssistantViewModel
import com.lifehub.app.ai.AiImageLoader
import com.lifehub.app.ai.AiToolChip
import com.lifehub.app.ui.theme.LifeHubArtBadge
import com.lifehub.app.ui.theme.LifeHubContentWidth
import com.lifehub.app.ui.theme.LifeHubExpressiveShapes
import com.lifehub.app.ui.theme.LifeHubLoadingBar
import com.lifehub.app.ui.theme.LifeHubMotion
import com.lifehub.app.ui.theme.LifeHubPrimaryButton
import com.lifehub.app.ui.theme.LifeHubSpacing
import com.lifehub.app.ui.theme.LocalReduceMotion
import com.lifehub.app.ui.theme.staggeredAppearance
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/**
 * Hubby 全屏对话页：只渲染宿主已授权的工具与经过截断的结果。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiAssistantScreen(
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenPlugin: (String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: AiAssistantViewModel = viewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var draft by rememberSaveable { mutableStateOf("") }
    var editingMessage by remember { mutableStateOf<String?>(null) }
    var showClearConfirm by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    // 系统照片选择器：无需存储权限；不支持 Photo Picker 的旧系统自动回退到文档/内容选择。
    val pickImagesLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(LlmImage.MAX_IMAGES_PER_MESSAGE),
    ) { uris -> viewModel.attachImages(uris) }
    // 跟随底部：用户手动上滑后停止自动滚动，避免生成过程中把列表拽回末尾。
    var autoFollow by remember { mutableStateOf(true) }
    // 程序内滚动（发送后贴底、确认卡片入场等）可能短暂往回走，不能当成用户回看旧消息。
    val programmaticScroll = remember { AtomicBoolean(false) }

    BackHandler(onBack = onBack)

    // 等待模型响应时，在末尾补一条「思考中」气泡：既覆盖刚发出的消息，
    // 也覆盖工具执行完、等待模型继续作答的间隙；等待用户确认时不显示。
    val showThinking = state.busy &&
        !state.streaming &&
        state.messages.lastOrNull() !is AiChatMessage.ConfirmationRequest
    val lastItemIndex = state.messages.lastIndex + if (showThinking) 1 else 0

    LaunchedEffect(Unit) { viewModel.refreshAll() }
    LaunchedEffect(state.attachmentError) {
        val message = state.attachmentError ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        viewModel.clearAttachmentError()
    }
    // 用户在主动拖动且位置往回走，说明在读旧消息；内容增长、键盘收起等布局变化不算。
    LaunchedEffect(listState) {
        var lastIndex = listState.firstVisibleItemIndex
        var lastOffset = listState.firstVisibleItemScrollOffset
        snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
            .collect { (index, offset) ->
                val movedBack = index < lastIndex || (index == lastIndex && offset < lastOffset)
                if (movedBack && listState.isScrollInProgress && !programmaticScroll.get()) {
                    autoFollow = false
                }
                lastIndex = index
                lastOffset = offset
            }
    }
    LaunchedEffect(listState) {
        snapshotFlow { listState.canScrollForward }
            .collect { canForward -> if (!canForward) autoFollow = true }
    }
    LaunchedEffect(state.messages.size, state.pendingConfirmationId, showThinking) {
        if (lastItemIndex < 0) return@LaunchedEffect
        // 用户自己发出的消息总是滚到底；其余只在跟随状态下滚动。
        val sentByUser = state.messages.lastOrNull() is AiChatMessage.User
        if (sentByUser) autoFollow = true
        if (!autoFollow) return@LaunchedEffect
        // 流式草稿出现时由下方跟随逻辑直接贴底，避免与增量刷新的滚动互相打断。
        if (state.streaming) {
            if (!listState.isScrollInProgress) listState.scrollToItem(lastItemIndex, SCROLL_TO_END_OFFSET)
        } else {
            programmaticScroll.set(true)
            try {
                listState.animateScrollToItem(lastItemIndex)
            } finally {
                programmaticScroll.set(false)
            }
        }
    }
    // 流式生成时消息条数不变，这里跟随草稿文本增长滚到末尾，保持最新内容可见；
    // 生成结束后气泡下方会多出操作行，条目变高，需要再贴一次底。
    val lastAssistantLength = (state.messages.lastOrNull() as? AiChatMessage.Assistant)
        ?.text
        ?.length
        ?: 0
    LaunchedEffect(lastAssistantLength, state.streaming) {
        if (autoFollow && lastItemIndex >= 0 && !listState.isScrollInProgress) {
            listState.scrollToItem(lastItemIndex, SCROLL_TO_END_OFFSET)
        }
    }

    val send: () -> Unit = {
        val canSend = !state.busy && !state.attaching &&
            (draft.isNotBlank() || state.attachments.isNotEmpty())
        if (canSend) {
            viewModel.send(draft, state.attachments)
            draft = ""
        }
    }

    Scaffold(
        modifier = modifier,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            LifeHubTopBar(
                title = { AssistantTitle(state) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            painter = painterResource(R.drawable.ic_arrow_back),
                            contentDescription = stringResource(R.string.ai_back),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                actions = {
                    if (state.messages.isNotEmpty() && !state.busy) {
                        IconButton(onClick = { showClearConfirm = true }) {
                            Icon(
                                painter = painterResource(R.drawable.ic_trash),
                                contentDescription = stringResource(R.string.ai_clear_conversation),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
            )
        },
    ) { innerPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            MaterialTheme.colorScheme.surface,
                            MaterialTheme.colorScheme.surfaceContainerLow,
                        ),
                    ),
                )
                .padding(innerPadding)
                .imePadding(),
            contentAlignment = Alignment.TopCenter,
        ) {
            // 宽屏下气泡放宽到 480dp，代码块与长句不再挤成窄条。
            val bubbleMaxWidth = if (maxWidth >= 600.dp) 480.dp else 320.dp
            Column(
                modifier = Modifier
                    .widthIn(max = LifeHubContentWidth.maxChat)
                    .fillMaxSize(),
            ) {
                val banner = when {
                    !state.enabled -> stringResource(R.string.ai_banner_disabled)
                    !state.configured -> stringResource(R.string.ai_banner_unconfigured)
                    else -> null
                }
                if (banner != null) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = LifeHubSpacing.md, vertical = LifeHubSpacing.sm),
                    ) {
                        Row(
                            modifier = Modifier.padding(
                                horizontal = LifeHubSpacing.md,
                                vertical = LifeHubSpacing.xs,
                            ),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = banner,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = onOpenSettings) {
                                Text(stringResource(R.string.ai_open_settings))
                            }
                        }
                    }
                }

                if (state.messages.isEmpty()) {
                    EmptyAssistantContent(
                        chips = state.chips,
                        onChipClick = { chip -> draft = chip.description.ifBlank { chip.toolName } },
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    Box(modifier = Modifier.weight(1f)) {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(
                                horizontal = LifeHubSpacing.md,
                                vertical = LifeHubSpacing.sm,
                            ),
                            verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.sm),
                        ) {
                            val lastUserIndex = state.messages.indexOfLast { it is AiChatMessage.User }
                            itemsIndexed(state.messages) { index, message ->
                                ChatMessageRow(
                                    message = message,
                                    pluginNames = state.pluginNames,
                                    openablePluginIds = state.openablePluginIds,
                                    busy = state.busy,
                                    streaming = state.streaming && index == state.messages.lastIndex,
                                    pendingConfirmationId = state.pendingConfirmationId,
                                    confirmationEnabled = state.confirmationEnabled,
                                    onConfirm = viewModel::confirm,
                                    onCancel = viewModel::cancel,
                                    onOpenPlugin = onOpenPlugin,
                                    onRegenerate = if (index == state.messages.lastIndex &&
                                        state.canRegenerate && !state.busy
                                    ) {
                                        { viewModel.regenerate() }
                                    } else {
                                        null
                                    },
                                    onEdit = if (index == lastUserIndex &&
                                        state.canRegenerate && !state.busy &&
                                        message is AiChatMessage.User
                                    ) {
                                        { editingMessage = message.text }
                                    } else {
                                        null
                                    },
                                    bubbleMaxWidth = bubbleMaxWidth,
                                    modifier = Modifier.animateItem(),
                                )
                            }
                            if (showThinking) {
                                item { ThinkingBubble() }
                            }
                        }
                        val showScrollToBottom by remember {
                            derivedStateOf { !autoFollow && listState.canScrollForward }
                        }
                        ScrollToBottomButton(
                            visible = showScrollToBottom,
                            onClick = {
                                autoFollow = true
                                scope.launch {
                                    programmaticScroll.set(true)
                                    try {
                                        listState.animateScrollToItem(
                                            lastItemIndex,
                                            SCROLL_TO_END_OFFSET,
                                        )
                                    } finally {
                                        programmaticScroll.set(false)
                                    }
                                }
                            },
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(LifeHubSpacing.md),
                        )
                    }
                }

                ComposerBar(
                    draft = draft,
                    attachments = state.attachments,
                    attaching = state.attaching,
                    busy = state.busy,
                    stopping = state.stopping,
                    onDraftChange = { draft = it },
                    onPickImages = {
                        pickImagesLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                        )
                    },
                    onRemoveAttachment = viewModel::removeAttachment,
                    onSend = send,
                    onStop = viewModel::stop,
                    snackbarHostState = snackbarHostState,
                )
            }
        }
    }

    editingMessage?.let { original ->
        EditMessageDialog(
            original = original,
            onDismiss = { editingMessage = null },
            onSend = { updated ->
                editingMessage = null
                viewModel.editLastUserAndRegenerate(updated)
            },
        )
    }
    if (showClearConfirm) {
        ClearConversationDialog(
            onDismiss = { showClearConfirm = false },
            onConfirm = {
                showClearConfirm = false
                viewModel.clearConversation()
            },
        )
    }
}

@Composable
private fun AssistantTitle(state: AiAssistantUiState) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(LifeHubSpacing.sm),
    ) {
        Image(
            painter = painterResource(R.drawable.hubby_girl_head),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.secondaryContainer, CircleShape)
                .border(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f), CircleShape),
        )
        Column {
            LifeHubTopBarTitle(stringResource(R.string.ai_assistant_title))
            if (state.profileLabel.isNotBlank()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.8f)),
                    )
                    Text(
                        text = state.profileLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun ComposerBar(
    draft: String,
    attachments: List<LlmImage>,
    attaching: Boolean,
    busy: Boolean,
    stopping: Boolean,
    onDraftChange: (String) -> Unit,
    onPickImages: () -> Unit,
    onRemoveAttachment: (Int) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    snackbarHostState: SnackbarHostState,
) {
    val reduceMotion = LocalReduceMotion.current
    var focused by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val voicePrompt = stringResource(R.string.ai_voice_prompt)
    val voiceUnavailable = stringResource(R.string.ai_voice_unavailable)
    // 系统语音识别：宿主不申请录音权限，音频由系统识别应用处理，这里只接收转写文本。
    val speechLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        val spoken = result.data
            ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            ?.firstOrNull()
            ?.trim()
            .orEmpty()
        if (spoken.isNotEmpty()) onDraftChange(appendVoiceText(draft, spoken))
    }
    // 聚焦时描一圈主色边，输入框与气泡的层次更清楚。
    val scheme = MaterialTheme.colorScheme
    val borderColor by animateColorAsState(
        targetValue = if (focused) {
            scheme.primary.copy(alpha = 0.55f)
        } else {
            scheme.outlineVariant.copy(alpha = 0.7f)
        },
        label = "composer-border",
    )
    Surface(
        color = scheme.surfaceContainerHigh,
        shape = RoundedCornerShape(28.dp),
        shadowElevation = 2.dp,
        border = BorderStroke(1.5.dp, borderColor),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = LifeHubSpacing.md, vertical = LifeHubSpacing.sm)
            .onFocusChanged { focused = it.hasFocus },
    ) {
        Column(
            modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
        ) {
            if (attachments.isNotEmpty()) {
                AttachmentPreviewRow(
                    attachments = attachments,
                    enabled = !busy,
                    onRemove = onRemoveAttachment,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(
                onClick = onPickImages,
                enabled = !busy && !attaching &&
                    attachments.size < LlmImage.MAX_IMAGES_PER_MESSAGE,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_image),
                    contentDescription = stringResource(R.string.ai_attach_image),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextField(
                value = draft,
                onValueChange = onDraftChange,
                modifier = Modifier.weight(1f),
                placeholder = { Text(stringResource(R.string.ai_input_hint)) },
                maxLines = 4,
                enabled = !busy,
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    disabledContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    disabledIndicatorColor = Color.Transparent,
                ),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { onSend() }),
                trailingIcon = {
                    IconButton(
                        onClick = {
                            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                putExtra(
                                    RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
                                )
                                putExtra(
                                    RecognizerIntent.EXTRA_LANGUAGE,
                                    Locale.getDefault().toLanguageTag(),
                                )
                                putExtra(RecognizerIntent.EXTRA_PROMPT, voicePrompt)
                            }
                            runCatching { speechLauncher.launch(intent) }.onFailure {
                                scope.launch { snackbarHostState.showSnackbar(voiceUnavailable) }
                            }
                        },
                        enabled = !busy,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_mic),
                            contentDescription = stringResource(R.string.ai_voice_input),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
            )
            Spacer(modifier = Modifier.width(LifeHubSpacing.xs))
            val actionEnabled = if (busy) {
                !stopping
            } else {
                !attaching && (draft.isNotBlank() || attachments.isNotEmpty())
            }
            FilledIconButton(
                onClick = if (busy) onStop else onSend,
                enabled = actionEnabled,
                modifier = Modifier
                    .size(44.dp)
                    .drawBehind {
                        // 与宿主主按钮同一套渐变胶囊语言：发送/停止都是渐变圆，禁用时退为浅灰。
                        val fill = if (actionEnabled) {
                            Brush.linearGradient(
                                listOf(
                                    lerp(scheme.primary, scheme.secondary, 0.30f),
                                    scheme.primary,
                                    lerp(scheme.primary, scheme.tertiary, 0.30f),
                                ),
                            )
                        } else {
                            SolidColor(scheme.onSurface.copy(alpha = 0.12f))
                        }
                        drawCircle(brush = fill)
                        if (actionEnabled) {
                            drawCircle(
                                brush = Brush.verticalGradient(
                                    0f to Color.White.copy(alpha = 0.22f),
                                    0.55f to Color.White.copy(alpha = 0f),
                                ),
                            )
                        }
                    },
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = Color.Transparent,
                    contentColor = scheme.onPrimary,
                    disabledContainerColor = Color.Transparent,
                    disabledContentColor = scheme.onSurface.copy(alpha = 0.38f),
                ),
            ) {
                AnimatedContent(
                    targetState = busy,
                    transitionSpec = {
                        if (reduceMotion) {
                            fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                        } else {
                            (fadeIn(tween(LifeHubMotion.short)) + scaleIn(initialScale = 0.6f))
                                .togetherWith(
                                    fadeOut(tween(LifeHubMotion.short)) +
                                        scaleOut(targetScale = 0.6f),
                                )
                        }
                    },
                    label = "send-stop",
                ) { generating ->
                    if (generating) {
                        // 生成中按钮改为「停止生成」，保留已输出文本。
                        Icon(
                            painter = painterResource(R.drawable.ic_stop),
                            contentDescription = stringResource(R.string.ai_stop),
                        )
                    } else {
                        Icon(
                            painter = painterResource(R.drawable.ic_arrow_up),
                            contentDescription = stringResource(R.string.ai_send),
                        )
                    }
                }
            }
            }
        }
    }
}

/** 输入框上方的待发送图片预览：横向滚动，右上角小叉可移除。 */
@Composable
private fun AttachmentPreviewRow(
    attachments: List<LlmImage>,
    enabled: Boolean,
    onRemove: (Int) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(start = 8.dp, top = 4.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        attachments.forEachIndexed { index, image ->
            Box {
                ImageAttachment(image = image, modifier = Modifier.size(64.dp))
                if (enabled) {
                    Surface(
                        onClick = { onRemove(index) },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        shadowElevation = 1.dp,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(2.dp)
                            .size(22.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                painter = painterResource(R.drawable.ic_close),
                                contentDescription = stringResource(R.string.ai_remove_image),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(12.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 图片缩略图：解码失败时退化为占位图标，不阻塞聊天界面渲染。 */
@Composable
private fun ImageAttachment(
    image: LlmImage,
    modifier: Modifier = Modifier,
) {
    val bitmap = remember(image) { AiImageLoader.decodePreview(image) }
    val shape = RoundedCornerShape(12.dp)
    if (bitmap != null) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = stringResource(R.string.ai_image_preview),
            contentScale = ContentScale.Crop,
            modifier = modifier.clip(shape),
        )
    } else {
        Box(
            modifier = modifier
                .clip(shape)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_image),
                contentDescription = stringResource(R.string.ai_image_preview),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 语音转写结果接到草稿后面：草稿为空时直接替换，否则按空白分隔，避免把两句话粘在一起。 */
private fun appendVoiceText(draft: String, spoken: String): String = when {
    draft.isBlank() -> spoken
    draft.endsWith(" ") || spoken.startsWith(" ") -> draft + spoken
    else -> "$draft $spoken"
}

/** 用户消息气泡内的图片：单张放大展示，多张按两列排布。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UserMessageImages(images: List<LlmImage>) {
    if (images.size == 1) {
        ImageAttachment(image = images.single(), modifier = Modifier.size(168.dp))
        return
    }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        maxItemsInEachRow = 2,
    ) {
        images.forEach { image ->
            ImageAttachment(image = image, modifier = Modifier.size(100.dp))
        }
    }
}

/** 用户上滑后出现的「回到底部」按钮；单独成函数以避开 ColumnScope 的 AnimatedVisibility 重载。 */
@Composable
private fun ScrollToBottomButton(
    visible: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = fadeIn() + scaleIn(initialScale = 0.8f),
        exit = fadeOut() + scaleOut(targetScale = 0.8f),
    ) {
        SmallFloatingActionButton(
            onClick = onClick,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            contentColor = MaterialTheme.colorScheme.primary,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_arrow_down),
                contentDescription = stringResource(R.string.ai_scroll_to_bottom),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EmptyAssistantContent(
    chips: List<AiToolChip>,
    onChipClick: (AiToolChip) -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduceMotion = LocalReduceMotion.current
    // 头像缓慢上下浮动，让空状态有一点呼吸感。
    val floatProgress = rememberInfiniteTransition(label = "hubbyFloat").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2_600, easing = LifeHubMotion.standard),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "hubbyFloatProgress",
    )
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = LifeHubSpacing.lg),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(214.dp)
                .background(
                    Brush.radialGradient(
                        listOf(
                            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.8f),
                            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.25f),
                            Color.Transparent,
                        ),
                    ),
                ),
            contentAlignment = Alignment.Center,
        ) {
            // 生成插画：原图角色的全身重绘，暖奶油底与首页空态插画同一套材质，轻轻呼吸浮动。
            LifeHubArtBadge(
                art = R.drawable.hubby_greeting,
                size = 168.dp,
                modifier = Modifier
                    .graphicsLayer {
                        if (!reduceMotion) translationY = -5.dp.toPx() * floatProgress.value
                    }
                    .border(
                        width = 1.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
                        shape = LifeHubExpressiveShapes.badge,
                    ),
            )
        }
        Spacer(modifier = Modifier.height(LifeHubSpacing.lg))
        Text(
            text = stringResource(R.string.ai_empty_title),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(modifier = Modifier.height(LifeHubSpacing.xs))
        Text(
            text = stringResource(R.string.ai_empty_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (chips.isNotEmpty()) {
            Spacer(modifier = Modifier.height(LifeHubSpacing.lg))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(
                    LifeHubSpacing.xs,
                    Alignment.CenterHorizontally,
                ),
                verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.xs),
            ) {
                chips.forEachIndexed { index, chip ->
                    SuggestionPill(
                        text = chip.description.ifBlank { chip.toolName },
                        onClick = { onChipClick(chip) },
                        modifier = Modifier.staggeredAppearance(index + 1),
                    )
                }
            }
        }
    }
}

/** 空态工具建议胶囊：比 AssistChip 更圆润，前置小圆点与整页品牌色呼应。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SuggestionPill(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.9f)),
        shadowElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.8f)),
            )
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ChatMessageRow(
    message: AiChatMessage,
    pluginNames: Map<String, String>,
    openablePluginIds: Set<String>,
    busy: Boolean,
    streaming: Boolean,
    pendingConfirmationId: String?,
    confirmationEnabled: Boolean,
    onConfirm: (String) -> Unit,
    onCancel: (String) -> Unit,
    onOpenPlugin: (String) -> Unit,
    onRegenerate: (() -> Unit)? = null,
    onEdit: (() -> Unit)? = null,
    bubbleMaxWidth: Dp,
    modifier: Modifier = Modifier,
) {
    when (message) {
        is AiChatMessage.User -> Column(
            modifier = modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.End,
        ) {
            val scheme = MaterialTheme.colorScheme
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                Surface(
                    color = Color.Transparent,
                    shape = RoundedCornerShape(
                        topStart = 22.dp,
                        topEnd = 8.dp,
                        bottomEnd = 22.dp,
                        bottomStart = 22.dp,
                    ),
                    shadowElevation = 1.dp,
                    modifier = Modifier.widthIn(max = bubbleMaxWidth),
                ) {
                    Box(
                        modifier = Modifier
                            .background(
                                Brush.linearGradient(
                                    listOf(
                                        scheme.primaryContainer,
                                        lerp(scheme.primaryContainer, scheme.secondaryContainer, 0.85f),
                                    ),
                                ),
                            )
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (message.images.isNotEmpty()) {
                                UserMessageImages(images = message.images)
                            }
                            if (message.text.isNotBlank()) {
                                Text(
                                    text = message.text,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = scheme.onPrimaryContainer,
                                )
                            }
                        }
                    }
                }
            }
            if (onEdit != null) {
                IconButton(onClick = onEdit, modifier = Modifier.size(30.dp)) {
                    Icon(
                        painter = painterResource(R.drawable.ic_edit),
                        contentDescription = stringResource(R.string.ai_edit_message),
                        tint = scheme.onSurfaceVariant,
                        modifier = Modifier.size(15.dp),
                    )
                }
            }
        }

        is AiChatMessage.Assistant -> {
            if (message.text.isNotBlank() || streaming) {
                val scheme = MaterialTheme.colorScheme
                val bubbleBrush = remember(scheme.surfaceContainerHigh, scheme.surfaceContainerLow) {
                    Brush.verticalGradient(
                        listOf(
                            scheme.surfaceContainerHigh,
                            lerp(scheme.surfaceContainerHigh, scheme.surfaceContainerLow, 0.65f),
                        ),
                    )
                }
                Row(
                    modifier = modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                ) {
                    AssistantAvatar()
                    Spacer(modifier = Modifier.width(LifeHubSpacing.sm))
                    Column(modifier = Modifier.widthIn(max = bubbleMaxWidth)) {
                        Surface(
                            color = Color.Transparent,
                            border = BorderStroke(
                                width = 1.dp,
                                color = scheme.outlineVariant.copy(alpha = 0.55f),
                            ),
                            shape = RoundedCornerShape(
                                topStart = 8.dp,
                                topEnd = 22.dp,
                                bottomEnd = 22.dp,
                                bottomStart = 22.dp,
                            ),
                            shadowElevation = 1.dp,
                        ) {
                            Box(modifier = Modifier.background(bubbleBrush)) {
                                AiMarkdownText(
                                    text = message.text,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = scheme.onSurface,
                                    caretAlpha = if (streaming) rememberCaretAlpha() else null,
                                    modifier = Modifier.padding(
                                        horizontal = 14.dp,
                                        vertical = 10.dp,
                                    ),
                                )
                            }
                        }
                        if (!streaming) {
                            AssistantActions(text = message.text, onRegenerate = onRegenerate)
                        }
                    }
                }
            }
        }

        is AiChatMessage.ToolStatus -> ToolStatusCard(
            message = message,
            pluginName = pluginNames[message.pluginId] ?: message.pluginId,
            canOpenPlugin = message.errorCode == null && message.pluginId in openablePluginIds,
            onOpenPlugin = onOpenPlugin,
            modifier = modifier,
        )

        is AiChatMessage.ConfirmationRequest -> ConfirmationCard(
            message = message,
            pluginName = pluginNames[message.pluginId] ?: message.pluginId,
            enabled = !busy && pendingConfirmationId == message.confirmationId &&
                confirmationEnabled,
            cancelEnabled = !busy && pendingConfirmationId == message.confirmationId,
            unavailable = pendingConfirmationId == message.confirmationId && !confirmationEnabled,
            onConfirm = onConfirm,
            onCancel = onCancel,
            modifier = modifier,
        )

        is AiChatMessage.Error -> Surface(
            color = MaterialTheme.colorScheme.errorContainer,
            shape = RoundedCornerShape(16.dp),
            modifier = modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_close),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = message.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/** 助手头像：统一尺寸与主色细描边，气泡与思考中占位共用。 */
@Composable
private fun AssistantAvatar() {
    Image(
        painter = painterResource(R.drawable.hubby_girl_head),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier
            .size(32.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.secondaryContainer, CircleShape)
            .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f), CircleShape),
    )
}

/** 流式生成时的呼吸光标透明度。 */
@Composable
private fun rememberCaretAlpha(): Float {
    val transition = rememberInfiniteTransition(label = "caret")
    val alpha by transition.animateFloat(
        initialValue = 1f,
        targetValue = 0.2f,
        animationSpec = infiniteRepeatable(tween(600), RepeatMode.Reverse),
        label = "caretAlpha",
    )
    return alpha
}

/** 助手消息下方的操作行：复制全文，最后一条回复可重新生成。 */
@Composable
private fun AssistantActions(text: String, onRegenerate: (() -> Unit)? = null) {
    Row(
        modifier = Modifier.padding(start = 2.dp, top = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CopyIconButton(
            text = text,
            contentDescription = stringResource(R.string.ai_copy),
        )
        if (onRegenerate != null) {
            IconButton(onClick = onRegenerate, modifier = Modifier.size(30.dp)) {
                Icon(
                    painter = painterResource(R.drawable.ic_refresh),
                    contentDescription = stringResource(R.string.ai_regenerate),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(15.dp),
                )
            }
        }
    }
}

/** 等待模型首个增量时的占位气泡：文字 + 水彩光带，明确正在生成而不是卡住。 */
@Composable
private fun ThinkingBubble() {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
    ) {
        AssistantAvatar()
        Spacer(modifier = Modifier.width(LifeHubSpacing.sm))
        Surface(
            color = Color.Transparent,
            border = BorderStroke(1.dp, scheme.outlineVariant.copy(alpha = 0.55f)),
            shape = RoundedCornerShape(
                topStart = 8.dp,
                topEnd = 22.dp,
                bottomEnd = 22.dp,
                bottomStart = 22.dp,
            ),
            shadowElevation = 1.dp,
        ) {
            Column(
                modifier = Modifier
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                scheme.surfaceContainerHigh,
                                lerp(scheme.surfaceContainerHigh, scheme.surfaceContainerLow, 0.65f),
                            ),
                        ),
                    )
                    .padding(horizontal = 14.dp, vertical = 11.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.ai_thinking),
                    style = MaterialTheme.typography.labelMedium,
                    color = scheme.onSurfaceVariant,
                )
                LifeHubLoadingBar(
                    modifier = Modifier.width(118.dp),
                    height = 4.dp,
                )
            }
        }
    }
}

@Composable
private fun ToolStatusCard(
    message: AiChatMessage.ToolStatus,
    pluginName: String,
    canOpenPlugin: Boolean,
    onOpenPlugin: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val failed = message.errorCode != null
    val scheme = MaterialTheme.colorScheme
    val accent = if (failed) scheme.error else riskColor(message.riskLevel)
    Card(
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize(),
        colors = CardDefaults.cardColors(
            containerColor = if (failed) {
                scheme.errorContainer.copy(alpha = 0.4f)
            } else {
                scheme.surfaceContainerLow
            },
        ),
        border = BorderStroke(
            width = 1.dp,
            color = if (failed) {
                scheme.error.copy(alpha = 0.35f)
            } else {
                scheme.outlineVariant.copy(alpha = 0.65f)
            },
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        shape = RoundedCornerShape(20.dp),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(accent.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(riskIcon(message.riskLevel)),
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = "$pluginName · ${message.toolName}",
                        style = MaterialTheme.typography.titleSmall,
                        color = scheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = aiRiskLabel(message.riskLevel),
                            style = MaterialTheme.typography.labelSmall,
                            color = riskColor(message.riskLevel),
                        )
                        if (message.durationMs > 0) {
                            Text(
                                text = "· ${formatToolDuration(message.durationMs)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = scheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                ToolStatusPill(failed = failed)
            }
            Surface(
                color = scheme.surfaceContainerHigh.copy(alpha = 0.55f),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = message.summary,
                    style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onSurface,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                )
            }
            val notes = buildList {
                if (message.truncated) add(stringResource(R.string.ai_result_truncated))
                if (failed) add(stringResource(R.string.ai_result_failed))
            }
            if (notes.isNotEmpty()) {
                Text(
                    text = notes.joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant,
                )
            }
            if (canOpenPlugin) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(
                        onClick = { onOpenPlugin(message.pluginId) },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    ) {
                        Text(stringResource(R.string.ai_open_plugin))
                        Icon(
                            painter = painterResource(R.drawable.ic_chevron_right),
                            contentDescription = null,
                            modifier = Modifier
                                .padding(start = 2.dp)
                                .size(16.dp),
                        )
                    }
                }
            }
        }
    }
}

/** 工具执行状态小胶囊：成功打勾、失败打叉，颜色跟随主题角色。 */
@Composable
private fun ToolStatusPill(failed: Boolean) {
    val scheme = MaterialTheme.colorScheme
    val tint = if (failed) scheme.error else scheme.primary
    Surface(
        color = tint.copy(alpha = 0.14f),
        shape = CircleShape,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Icon(
                painter = painterResource(if (failed) R.drawable.ic_close else R.drawable.ic_check),
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(12.dp),
            )
            Text(
                text = stringResource(
                    if (failed) R.string.ai_status_failed else R.string.ai_status_done,
                ),
                style = MaterialTheme.typography.labelSmall,
                color = tint,
            )
        }
    }
}

@DrawableRes
private fun riskIcon(risk: PluginToolRisk): Int = when (risk) {
    PluginToolRisk.READ_ONLY -> R.drawable.ic_search
    PluginToolRisk.MUTATE -> R.drawable.ic_edit
    PluginToolRisk.DESTRUCTIVE -> R.drawable.ic_trash
}

private fun formatToolDuration(durationMs: Long): String =
    if (durationMs >= 1_000L) {
        String.format(Locale.US, "%.1f s", durationMs / 1_000.0)
    } else {
        "$durationMs ms"
    }

@Composable
private fun ConfirmationCard(
    message: AiChatMessage.ConfirmationRequest,
    pluginName: String,
    enabled: Boolean,
    cancelEnabled: Boolean = enabled,
    unavailable: Boolean,
    onConfirm: (String) -> Unit,
    onCancel: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val rows = remember(message.argumentsJson) { argumentRows(message.argumentsJson) }
    var confirmAgain by remember { mutableStateOf(false) }
    Card(
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
        ),
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.35f),
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        shape = RoundedCornerShape(20.dp),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.tertiary.copy(alpha = 0.18f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "!",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                }
                Text(
                    text = stringResource(R.string.ai_confirm_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                    modifier = Modifier.weight(1f),
                )
                RiskBadge(risk = message.riskLevel)
            }
            Text(
                text = "$pluginName · ${message.toolName}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
            )
            if (rows.isNotEmpty()) {
                Surface(
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.5f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.ai_confirm_params),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        rows.forEach { (key, value) ->
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    text = key,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    text = value,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
            }
            if (unavailable) {
                Text(
                    text = stringResource(R.string.ai_confirm_unavailable),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(LifeHubSpacing.sm),
                modifier = Modifier.align(Alignment.End),
            ) {
                TextButton(
                    onClick = { onCancel(message.confirmationId) },
                    enabled = cancelEnabled,
                ) {
                    Text(stringResource(R.string.ai_confirm_cancel))
                }
                LifeHubPrimaryButton(
                    onClick = {
                        // 会删除或修改数据的不可逆操作需要二次确认。
                        if (message.riskLevel == PluginToolRisk.DESTRUCTIVE) {
                            confirmAgain = true
                        } else {
                            onConfirm(message.confirmationId)
                        }
                    },
                    enabled = enabled,
                ) {
                    Text(stringResource(R.string.ai_confirm_run))
                }
            }
        }
    }
    if (confirmAgain) {
        AlertDialog(
            onDismissRequest = { confirmAgain = false },
            title = { Text(stringResource(R.string.ai_confirm_destructive_title)) },
            text = { Text(stringResource(R.string.ai_confirm_destructive_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmAgain = false
                        onConfirm(message.confirmationId)
                    },
                ) {
                    Text(
                        text = stringResource(R.string.ai_confirm_destructive_confirm),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmAgain = false }) {
                    Text(stringResource(R.string.ai_confirm_destructive_cancel))
                }
            },
        )
    }
}

@Composable
private fun EditMessageDialog(
    original: String,
    onDismiss: () -> Unit,
    onSend: (String) -> Unit,
) {
    var text by remember(original) { mutableStateOf(original) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.ai_edit_message_title)) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.fillMaxWidth(),
                minLines = 2,
                maxLines = 6,
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onSend(text) },
                enabled = text.isNotBlank(),
            ) {
                Text(stringResource(R.string.ai_edit_message_send))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.ai_confirm_cancel))
            }
        },
    )
}

@Composable
private fun ClearConversationDialog(
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.ai_clear_conversation)) },
        text = { Text(stringResource(R.string.ai_clear_conversation_message)) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(
                    text = stringResource(R.string.ai_clear_conversation_action),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.ai_confirm_cancel))
            }
        },
    )
}

@Composable
private fun RiskBadge(risk: PluginToolRisk) {
    val color = riskColor(risk)
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(color.copy(alpha = 0.16f))
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(
            text = aiRiskLabel(risk),
            style = MaterialTheme.typography.labelSmall,
            color = color,
        )
    }
}

/** 把确认卡片的参数解析成键值行，只展示有限条目并截断长值。 */
private fun argumentRows(argumentsJson: String): List<Pair<String, String>> = runCatching {
    Json.parseToJsonElement(argumentsJson).jsonObject.entries.take(MAX_ARGUMENT_ROWS).map { entry ->
        val raw = when (val value = entry.value) {
            is JsonPrimitive -> value.contentOrNull.orEmpty()
            else -> value.toString()
        }
        entry.key to if (raw.length > MAX_ARGUMENT_VALUE) {
            raw.take(MAX_ARGUMENT_VALUE) + "…"
        } else {
            raw
        }
    }
}.getOrDefault(emptyList())

private const val MAX_ARGUMENT_ROWS = 6
private const val MAX_ARGUMENT_VALUE = 60

/** 流式跟随滚动用的偏移：足够大以滚到末条消息底部，由 LazyListState 自行收敛到内容末尾。 */
private const val SCROLL_TO_END_OFFSET = 100_000

@Composable
private fun riskColor(risk: PluginToolRisk) = when (risk) {
    PluginToolRisk.READ_ONLY -> MaterialTheme.colorScheme.primary
    PluginToolRisk.MUTATE -> MaterialTheme.colorScheme.tertiary
    PluginToolRisk.DESTRUCTIVE -> MaterialTheme.colorScheme.error
}
