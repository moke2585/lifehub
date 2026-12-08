package com.lifehub.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lifehub.aiharness.AiChatMessage
import com.lifehub.aiharness.PluginToolRisk
import com.lifehub.app.R
import com.lifehub.app.ai.AiAssistantUiState
import com.lifehub.app.ai.AiAssistantViewModel
import com.lifehub.app.ai.AiToolChip
import com.lifehub.app.ui.theme.LifeHubSpacing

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
    val listState = rememberLazyListState()

    BackHandler(onBack = onBack)

    LaunchedEffect(Unit) { viewModel.refreshAll() }
    LaunchedEffect(state.messages.size, state.pendingConfirmationId) {
        if (state.messages.isNotEmpty()) {
            listState.animateScrollToItem(state.messages.lastIndex)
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
        topBar = {
            LifeHubTopBar(
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LifeHubSpacing.sm),
                    ) {
                        Image(
                            painter = painterResource(R.drawable.hubby_girl_head),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape),
                        )
                        LifeHubTopBarTitle(stringResource(R.string.ai_assistant_title))
                    }
                },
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
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding(),
        ) {
            val banner = when {
                !state.enabled -> stringResource(R.string.ai_banner_disabled)
                !state.configured -> stringResource(R.string.ai_banner_unconfigured)
                else -> null
            }
            if (banner != null) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = LifeHubSpacing.md, vertical = LifeHubSpacing.sm),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = LifeHubSpacing.md, vertical = LifeHubSpacing.xs),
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
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(
                        horizontal = LifeHubSpacing.md,
                        vertical = LifeHubSpacing.sm,
                    ),
                    verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.sm),
                ) {
                    itemsIndexed(state.messages) { _, message ->
                        ChatMessageRow(
                            message = message,
                            pluginNames = state.pluginNames,
                            openablePluginIds = state.openablePluginIds,
                            busy = state.busy,
                            pendingConfirmationId = state.pendingConfirmationId,
                            confirmationEnabled = state.confirmationEnabled,
                            onConfirm = viewModel::confirm,
                            onCancel = viewModel::cancel,
                            onOpenPlugin = onOpenPlugin,
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = LifeHubSpacing.md, vertical = LifeHubSpacing.sm),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(LifeHubSpacing.sm),
            ) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text(stringResource(R.string.ai_input_hint)) },
                    maxLines = 4,
                    enabled = !state.busy,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { send() }),
                )
                IconButton(
                    onClick = send,
                    enabled = draft.isNotBlank() && !state.busy,
                ) {
                    if (state.busy) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp))
                    } else {
                        Icon(
                            painter = painterResource(R.drawable.ic_hubby_ai),
                            contentDescription = stringResource(R.string.ai_send),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyAssistantContent(
    chips: List<AiToolChip>,
    onChipClick: (AiToolChip) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = LifeHubSpacing.lg),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Image(
            painter = painterResource(R.drawable.hubby_girl_head),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(96.dp)
                .clip(CircleShape),
        )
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
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(LifeHubSpacing.xs),
            ) {
                chips.forEach { chip ->
                    AssistChip(
                        onClick = { onChipClick(chip) },
                        label = {
                            Text(
                                text = chip.description.ifBlank { chip.toolName },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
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
    pendingConfirmationId: String?,
    confirmationEnabled: Boolean,
    onConfirm: (String) -> Unit,
    onCancel: (String) -> Unit,
    onOpenPlugin: (String) -> Unit,
) {
    when (message) {
        is AiChatMessage.User -> Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.widthIn(max = 320.dp),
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
            if (message.text.isNotBlank()) {
                Row(modifier = Modifier.fillMaxWidth()) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.widthIn(max = 320.dp),
                    ) {
                        Text(
                            text = message.text,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        )
                    }
                }
            }
        }

        is AiChatMessage.ToolStatus -> ToolStatusCard(
            message = message,
            pluginName = pluginNames[message.pluginId] ?: message.pluginId,
            canOpenPlugin = message.errorCode == null && message.pluginId in openablePluginIds,
            onOpenPlugin = onOpenPlugin,
        )

        is AiChatMessage.ConfirmationRequest -> ConfirmationCard(
            message = message,
            pluginName = pluginNames[message.pluginId] ?: message.pluginId,
            enabled = !busy && pendingConfirmationId == message.confirmationId &&
                confirmationEnabled,
            unavailable = pendingConfirmationId == message.confirmationId && !confirmationEnabled,
            onConfirm = onConfirm,
            onCancel = onCancel,
        )

        is AiChatMessage.Error -> Surface(
            color = MaterialTheme.colorScheme.errorContainer,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(),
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

@Composable
private fun ToolStatusCard(
    message: AiChatMessage.ToolStatus,
    pluginName: String,
    canOpenPlugin: Boolean,
    onOpenPlugin: (String) -> Unit,
) {
    val failed = message.errorCode != null
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (failed) {
                MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.4f)
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            },
        ),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(riskColor(message.riskLevel).copy(alpha = 0.18f))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = aiRiskLabel(message.riskLevel),
                        style = MaterialTheme.typography.labelSmall,
                        color = riskColor(message.riskLevel),
                    )
                }
                Text(
                    text = "$pluginName · ${message.toolName}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.weight(1f))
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
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
        ),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.ai_confirm_title),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
            )
            Text(
                text = "$pluginName · ${message.toolName}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
            )
            Text(
                text = aiRiskLabel(message.riskLevel),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
            )
            Text(
                text = message.argumentsJson.take(400),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
            )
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
                Button(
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
private fun riskColor(risk: PluginToolRisk) = when (risk) {
    PluginToolRisk.READ_ONLY -> MaterialTheme.colorScheme.primary
    PluginToolRisk.MUTATE -> MaterialTheme.colorScheme.tertiary
    PluginToolRisk.DESTRUCTIVE -> MaterialTheme.colorScheme.error
}
