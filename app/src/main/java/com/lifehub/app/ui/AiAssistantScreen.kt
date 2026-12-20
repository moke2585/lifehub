package com.lifehub.app.ui

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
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
import com.lifehub.aiharness.PluginToolRisk
import com.lifehub.app.R
import com.lifehub.app.ai.AiAssistantUiState
import com.lifehub.app.ai.AiAssistantViewModel
import com.lifehub.app.ai.AiToolChip
import com.lifehub.app.ui.theme.LifeHubContentWidth
import com.lifehub.app.ui.theme.LifeHubMotion
import com.lifehub.app.ui.theme.LifeHubPrimaryButton
import com.lifehub.app.ui.theme.LifeHubSpacing
import com.lifehub.app.ui.theme.LocalReduceMotion
import com.lifehub.app.ui.theme.staggeredAppearance
import java.util.Locale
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
    val snackbarHostState = remember { SnackbarHostState() }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    // 跟随底部：用户手动上滑后停止自动滚动，避免生成过程中把列表拽回末尾。
    var autoFollow by remember { mutableStateOf(true) }

    BackHandler(onBack = onBack)

    // 等待模型响应时，在末尾补一条「思考中」气泡：既覆盖刚发出的消息，
    // 也覆盖工具执行完、等待模型继续作答的间隙；等待用户确认时不显示。
    val showThinking = state.busy &&
        !state.streaming &&
        state.messages.lastOrNull() !is AiChatMessage.ConfirmationRequest
    val lastItemIndex = state.messages.lastIndex + if (showThinking) 1 else 0

    LaunchedEffect(Unit) { viewModel.refreshAll() }
    // 位置往回走说明用户在读旧消息；回到末尾后恢复跟随。
    LaunchedEffect(listState) {
        var lastIndex = listState.firstVisibleItemIndex
        var lastOffset = listState.firstVisibleItemScrollOffset
        snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
            .collect { (index, offset) ->
                if (index < lastIndex || (index == lastIndex && offset < lastOffset)) {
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
        if (autoFollow || state.messages.lastOrNull() is AiChatMessage.User) {
            autoFollow = true
            listState.animateScrollToItem(lastItemIndex)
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
        if (draft.isNotBlank() && !state.busy) {
            viewModel.send(draft)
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
                                    listState.animateScrollToItem(
                                        lastItemIndex,
                                        SCROLL_TO_END_OFFSET,
                                    )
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
                    busy = state.busy,
                    stopping = state.stopping,
                    onDraftChange = { draft = it },
                    onSend = send,
                    onStop = viewModel::stop,
                    snackbarHostState = snackbarHostState,
                )
            }
        }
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
                .size(32.dp)
                .clip(CircleShape),
        )
        Column {
            LifeHubTopBarTitle(stringResource(R.string.ai_assistant_title))
            if (state.profileLabel.isNotBlank()) {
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

@Composable
private fun ComposerBar(
    draft: String,
    busy: Boolean,
    stopping: Boolean,
    onDraftChange: (String) -> Unit,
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
    val borderColor by animateColorAsState(
        targetValue = if (focused) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
        } else {
            Color.Transparent
        },
        label = "composer-border",
    )
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(28.dp),
        shadowElevation = 2.dp,
        border = BorderStroke(1.5.dp, borderColor),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = LifeHubSpacing.md, vertical = LifeHubSpacing.sm)
            .onFocusChanged { focused = it.hasFocus },
    ) {
        Row(
            modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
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
            FilledIconButton(
                onClick = if (busy) onStop else onSend,
                enabled = if (busy) !stopping else draft.isNotBlank(),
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

/** 语音转写结果接到草稿后面：草稿为空时直接替换，否则按空白分隔，避免把两句话粘在一起。 */
private fun appendVoiceText(draft: String, spoken: String): String = when {
    draft.isBlank() -> spoken
    draft.endsWith(" ") || spoken.startsWith(" ") -> draft + spoken
    else -> "$draft $spoken"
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
                .size(168.dp)
                .background(
                    Brush.radialGradient(
                        listOf(
                            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.75f),
                            Color.Transparent,
                        ),
                    ),
                ),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(112.dp)
                    .graphicsLayer {
                        if (!reduceMotion) translationY = -6.dp.toPx() * floatProgress.value
                    }
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.secondaryContainer)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    painter = painterResource(R.drawable.hubby_girl_head),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(96.dp)
                        .clip(CircleShape),
                )
            }
        }
        Spacer(modifier = Modifier.height(LifeHubSpacing.md))
        Text(
            text = stringResource(R.string.ai_empty_title),
            style = MaterialTheme.typography.titleMedium,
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
                    AssistChip(
                        onClick = { onChipClick(chip) },
                        label = {
                            Text(
                                text = chip.description.ifBlank { chip.toolName },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        modifier = Modifier.staggeredAppearance(index + 1),
                    )
                }
            }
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
    bubbleMaxWidth: Dp,
    modifier: Modifier = Modifier,
) {
    when (message) {
        is AiChatMessage.User -> Row(
            modifier = modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                shape = RoundedCornerShape(
                    topStart = 22.dp,
                    topEnd = 8.dp,
                    bottomEnd = 22.dp,
                    bottomStart = 22.dp,
                ),
                shadowElevation = 1.dp,
                modifier = Modifier.widthIn(max = bubbleMaxWidth),
            ) {
                Text(
                    text = message.text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                )
            }
        }

        is AiChatMessage.Assistant -> {
            if (message.text.isNotBlank() || streaming) {
                Row(
                    modifier = modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                ) {
                    AssistantAvatar()
                    Spacer(modifier = Modifier.width(LifeHubSpacing.sm))
                    Column(modifier = Modifier.widthIn(max = bubbleMaxWidth)) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(
                                width = 1.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                            ),
                            shape = RoundedCornerShape(
                                topStart = 8.dp,
                                topEnd = 22.dp,
                                bottomEnd = 22.dp,
                                bottomStart = 22.dp,
                            ),
                            shadowElevation = 1.dp,
                        ) {
                            AiMarkdownText(
                                text = message.text,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                caretAlpha = if (streaming) rememberCaretAlpha() else null,
                                modifier = Modifier.padding(
                                    horizontal = 14.dp,
                                    vertical = 10.dp,
                                ),
                            )
                        }
                        if (!streaming) {
                            AssistantActions(text = message.text)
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
            Text(
                text = message.message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            )
        }
    }
}

/** 助手头像：统一尺寸与描边，气泡与思考中占位共用。 */
@Composable
private fun AssistantAvatar() {
    Image(
        painter = painterResource(R.drawable.hubby_girl_head),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier
            .size(30.dp)
            .clip(CircleShape)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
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

/** 助手消息下方的操作行：复制全文。 */
@Composable
private fun AssistantActions(text: String) {
    CopyIconButton(
        text = text,
        contentDescription = stringResource(R.string.ai_copy),
        modifier = Modifier.padding(start = 2.dp, top = 2.dp),
    )
}

/** 等待模型首个增量时的占位气泡：三个点依次呼吸。 */
@Composable
private fun ThinkingBubble() {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
    ) {
        AssistantAvatar()
        Spacer(modifier = Modifier.width(LifeHubSpacing.sm))
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
            ),
            shape = RoundedCornerShape(
                topStart = 8.dp,
                topEnd = 22.dp,
                bottomEnd = 22.dp,
                bottomStart = 22.dp,
            ),
            shadowElevation = 1.dp,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 15.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                repeat(3) { index -> ThinkingDot(index) }
            }
        }
    }
}

@Composable
private fun ThinkingDot(index: Int) {
    val transition = rememberInfiniteTransition(label = "thinkingDot$index")
    val alpha by transition.animateFloat(
        initialValue = 0.25f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 600, delayMillis = index * 150),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "thinkingDotAlpha$index",
    )
    Box(
        modifier = Modifier
            .size(7.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha)),
    )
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
    Card(
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize(),
        colors = CardDefaults.cardColors(
            containerColor = if (failed) {
                MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.4f)
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            },
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        shape = RoundedCornerShape(20.dp),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                RiskBadge(risk = message.riskLevel)
                Text(
                    text = "$pluginName · ${message.toolName}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "${message.durationMs} ms",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = message.summary,
                style = MaterialTheme.typography.bodyMedium,
            )
            val notes = buildList {
                if (message.truncated) add(stringResource(R.string.ai_result_truncated))
                if (failed) add(stringResource(R.string.ai_result_failed))
            }
            if (notes.isNotEmpty()) {
                Text(
                    text = notes.joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (canOpenPlugin) {
                TextButton(
                    onClick = { onOpenPlugin(message.pluginId) },
                    contentPadding = PaddingValues(horizontal = 4.dp),
                ) {
                    Text(stringResource(R.string.ai_open_plugin))
                }
            }
        }
    }
}

@Composable
private fun ConfirmationCard(
    message: AiChatMessage.ConfirmationRequest,
    pluginName: String,
    enabled: Boolean,
    unavailable: Boolean,
    onConfirm: (String) -> Unit,
    onCancel: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val rows = remember(message.argumentsJson) { argumentRows(message.argumentsJson) }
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
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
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
                    enabled = enabled,
                ) {
                    Text(stringResource(R.string.ai_confirm_cancel))
                }
                LifeHubPrimaryButton(
                    onClick = { onConfirm(message.confirmationId) },
                    enabled = enabled,
                ) {
                    Text(stringResource(R.string.ai_confirm_run))
                }
            }
        }
    }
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
