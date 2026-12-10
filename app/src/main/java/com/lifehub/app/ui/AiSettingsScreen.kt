package com.lifehub.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lifehub.app.R
import com.lifehub.app.ai.AiPluginAiGroup
import com.lifehub.app.ai.AiProfileRow
import com.lifehub.app.ai.AiProfileRules
import com.lifehub.app.ai.AiProviderProfile
import com.lifehub.app.ai.AiProviders
import com.lifehub.app.ai.AiSettingsViewModel
import com.lifehub.app.ai.AiToolGrantRow
import com.lifehub.app.ai.AiWireFormat
import com.lifehub.app.ui.theme.LifeHubContentWidth
import com.lifehub.app.ui.theme.LifeHubSizes
import com.lifehub.app.ui.theme.LifeHubSpacing
import com.lifehub.app.ui.theme.staggeredAppearance
import com.lifehub.pluginapi.PluginAiToolRiskLevels
import kotlinx.coroutines.launch

/**
 * AI 设置页：助手总开关、模型服务档案、插件工具授权与对话数据。
 *
 * API Key 只以「已保存」状态出现，输入框始终为空，不回显明文。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiSettingsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: AiSettingsViewModel = viewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    var editorTarget by remember { mutableStateOf<AiProviderProfile?>(null) }
    var editorOpen by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<AiProviderProfile?>(null) }

    BackHandler(onBack = onBack)

    fun show(message: String) {
        scope.launch { snackbarHostState.showSnackbar(message) }
    }

    Scaffold(
        modifier = modifier,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            LifeHubTopBar(
                title = { LifeHubTopBarTitle(stringResource(R.string.ai_settings_title)) },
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
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = LifeHubContentWidth.maxContent)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = LifeHubSpacing.md, vertical = LifeHubSpacing.sm),
                verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.md),
            ) {
                AssistantHeroCard(
                    enabled = state.enabled,
                    onEnabledChange = viewModel::setEnabled,
                )

                SectionHeader(
                    title = stringResource(R.string.ai_settings_providers_section),
                    hint = stringResource(R.string.ai_settings_providers_hint),
                )
                state.rows.forEachIndexed { index, row ->
                    ProviderCard(
                        row = row,
                        onUse = {
                            val error = viewModel.setActiveProfile(row.profile.id)
                            if (error != null) show(error)
                        },
                        onEdit = {
                            editorTarget = row.profile
                            editorOpen = true
                        },
                        onDelete = { deleteTarget = row.profile },
                        modifier = Modifier.staggeredAppearance(index),
                    )
                }
                OutlinedButton(
                    onClick = {
                        editorTarget = null
                        editorOpen = true
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_add),
                        contentDescription = null,
                        modifier = Modifier.size(LifeHubSizes.iconSmall),
                    )
                    Spacer(modifier = Modifier.width(LifeHubSpacing.sm))
                    Text(stringResource(R.string.ai_settings_add_provider))
                }

                EgressNotice()

                HorizontalDivider()

                SectionHeader(title = stringResource(R.string.ai_settings_tools_section))
                if (state.groups.isEmpty()) {
                    Text(
                        text = stringResource(R.string.ai_settings_tools_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    state.groups.forEach { group ->
                        PluginAiGroupCard(
                            group = group,
                            onPluginToggle = { enabled ->
                                viewModel.setPluginAiEnabled(group.pluginId, enabled)
                            },
                            onToolToggle = { toolName, granted ->
                                viewModel.setToolGranted(group.pluginId, toolName, granted)
                            },
                        )
                    }
                }

                HorizontalDivider()

                SectionHeader(title = stringResource(R.string.ai_settings_data_section))
                Text(
                    text = stringResource(R.string.ai_settings_audit_count, state.auditCount),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(LifeHubSpacing.sm)) {
                    TextButton(
                        onClick = {
                            viewModel.clearConversation()
                            show("已清空当前对话。")
                        },
                    ) {
                        Text(stringResource(R.string.ai_settings_clear_conversation))
                    }
                    TextButton(
                        onClick = {
                            viewModel.clearAudit()
                            show("已清空审计记录。")
                        },
                    ) {
                        Text(stringResource(R.string.ai_settings_clear_audit))
                    }
                }
            }
        }
    }

    if (editorOpen) {
        val target = editorTarget
        ProviderEditorDialog(
            initial = target,
            hasApiKey = target != null && viewModel.hasApiKey(target.id),
            refreshing = state.refreshingProfileId != null,
            onRefresh = { profile, draftKey, onResult ->
                viewModel.refreshModels(profile, draftKey, onResult)
            },
            onSave = { profile, key ->
                val error = viewModel.saveProfile(profile)
                if (error == null && key != null) {
                    viewModel.saveApiKey(profile.id, key)
                }
                error
            },
            onClearKey = {
                target?.let { viewModel.saveApiKey(it.id, null) }
            },
            onDismiss = { editorOpen = false },
        )
    }

    deleteTarget?.let { profile ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(stringResource(R.string.ai_settings_delete_title)) },
            text = { Text(stringResource(R.string.ai_settings_delete_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleteTarget = null
                        val error = viewModel.deleteProfile(profile.id)
                        if (error != null) show(error)
                    },
                ) {
                    Text(
                        text = stringResource(R.string.ai_settings_delete_confirm),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) {
                    Text(stringResource(R.string.ai_settings_cancel))
                }
            },
        )
    }
}

@Composable
private fun AssistantHeroCard(
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        shape = RoundedCornerShape(24.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(
                painter = painterResource(R.drawable.hubby_girl_avatar),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(64.dp)
                    .clip(CircleShape),
            )
            Spacer(modifier = Modifier.width(LifeHubSpacing.md))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.ai_settings_enable),
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = stringResource(R.string.ai_settings_assistant_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = stringResource(R.string.ai_settings_enable_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = enabled, onCheckedChange = onEnabledChange)
        }
    }
}

@Composable
private fun SectionHeader(title: String, hint: String? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(text = title, style = MaterialTheme.typography.titleSmall)
        if (hint != null) {
            Text(
                text = hint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProviderCard(
    row: AiProfileRow,
    onUse: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val profile = row.profile
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (row.active) {
                MaterialTheme.colorScheme.secondaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            },
        ),
        shape = RoundedCornerShape(20.dp),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = profile.name,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (row.active) {
                    StatusBadge(
                        text = stringResource(R.string.ai_settings_in_use),
                        container = MaterialTheme.colorScheme.primary,
                        content = MaterialTheme.colorScheme.onPrimary,
                    )
                }
            }
            Text(
                text = "${profile.baseUrl} · ${profile.model}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                StatusBadge(
                    text = profile.wireFormat.label,
                    container = MaterialTheme.colorScheme.surfaceContainerHighest,
                    content = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                StatusBadge(
                    text = stringResource(
                        if (row.hasApiKey) {
                            R.string.ai_settings_key_saved_badge
                        } else {
                            R.string.ai_settings_key_missing_badge
                        },
                    ),
                    container = if (row.hasApiKey) {
                        MaterialTheme.colorScheme.tertiaryContainer
                    } else {
                        MaterialTheme.colorScheme.errorContainer
                    },
                    content = if (row.hasApiKey) {
                        MaterialTheme.colorScheme.onTertiaryContainer
                    } else {
                        MaterialTheme.colorScheme.onErrorContainer
                    },
                )
                if (profile.models.isNotEmpty()) {
                    StatusBadge(
                        text = stringResource(
                            R.string.ai_settings_models_badge,
                            profile.models.size,
                        ),
                        container = MaterialTheme.colorScheme.surfaceContainerHighest,
                        content = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LifeHubSpacing.xs),
            ) {
                if (row.active) {
                    Spacer(modifier = Modifier.weight(1f))
                } else {
                    TextButton(
                        onClick = onUse,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(stringResource(R.string.ai_settings_use_provider))
                    }
                }
                IconButton(onClick = onEdit) {
                    Icon(
                        painter = painterResource(R.drawable.ic_edit),
                        contentDescription = stringResource(R.string.ai_settings_edit_provider),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onDelete) {
                    Icon(
                        painter = painterResource(R.drawable.ic_trash),
                        contentDescription = stringResource(R.string.ai_settings_delete_provider),
                        tint = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}

@Composable
private fun StatusBadge(
    text: String,
    container: Color,
    content: Color,
) {
    Surface(
        color = container,
        contentColor = content,
        shape = RoundedCornerShape(8.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

@Composable
private fun EgressNotice() {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = stringResource(R.string.ai_settings_egress_notice),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
        )
    }
}

/** 新增或编辑一个模型服务档案；模型列表可从服务商刷新后直接点选。 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ProviderEditorDialog(
    initial: AiProviderProfile?,
    hasApiKey: Boolean,
    refreshing: Boolean,
    onRefresh: (
        profile: AiProviderProfile,
        draftApiKey: String?,
        onResult: (List<String>, String?) -> Unit,
    ) -> Unit,
    onSave: (AiProviderProfile, String?) -> String?,
    onClearKey: () -> Unit,
    onDismiss: () -> Unit,
) {
    var presetId by rememberSaveable {
        mutableStateOf(initial?.presetId ?: AiProviders.CUSTOM_ID)
    }
    var name by rememberSaveable { mutableStateOf(initial?.name.orEmpty()) }
    var baseUrl by rememberSaveable { mutableStateOf(initial?.baseUrl.orEmpty()) }
    var model by rememberSaveable { mutableStateOf(initial?.model.orEmpty()) }
    var wireFormat by rememberSaveable {
        mutableStateOf(initial?.wireFormat ?: AiWireFormat.OPENAI_CHAT)
    }
    var apiKey by rememberSaveable { mutableStateOf("") }
    var models by remember { mutableStateOf(initial?.models.orEmpty()) }
    var error by remember { mutableStateOf<String?>(null) }

    val preset = AiProviders.byId(presetId)

    fun draft(): AiProviderProfile = (initial ?: AiProviderProfile(
        id = AiProfileRules.newId(),
        name = "",
        baseUrl = "",
        model = "",
    )).copy(
        name = name,
        baseUrl = baseUrl,
        model = model,
        wireFormat = wireFormat,
        presetId = presetId.takeIf { it != AiProviders.CUSTOM_ID },
        models = models,
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = stringResource(
                    if (initial == null) {
                        R.string.ai_settings_add_provider
                    } else {
                        R.string.ai_settings_edit_provider
                    },
                ),
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.sm),
            ) {
                Text(
                    text = stringResource(R.string.ai_settings_preset),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(LifeHubSpacing.sm),
                ) {
                    AiProviders.all.forEach { item ->
                        FilterChip(
                            selected = presetId == item.id,
                            onClick = {
                                presetId = item.id
                                name = item.displayName
                                baseUrl = item.baseUrl
                                wireFormat = item.wireFormat
                                models = item.models.map { it.id }
                                model = item.models.firstOrNull()?.id.orEmpty()
                                error = null
                            },
                            label = { Text(item.displayName) },
                        )
                    }
                    FilterChip(
                        selected = presetId == AiProviders.CUSTOM_ID,
                        onClick = { presetId = AiProviders.CUSTOM_ID },
                        label = { Text(stringResource(R.string.ai_settings_preset_custom)) },
                    )
                }

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.ai_settings_name)) },
                    placeholder = { Text(stringResource(R.string.ai_settings_name_hint)) },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.ai_settings_endpoint)) },
                    placeholder = { Text(stringResource(R.string.ai_settings_endpoint_hint)) },
                    singleLine = true,
                )
                Text(
                    text = stringResource(R.string.ai_settings_endpoint_https_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Text(
                    text = stringResource(R.string.ai_settings_protocol),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(LifeHubSpacing.sm),
                ) {
                    AiWireFormat.entries.forEach { format ->
                        FilterChip(
                            selected = wireFormat == format,
                            onClick = { wireFormat = format },
                            label = { Text(format.label) },
                        )
                    }
                }

                if (models.isEmpty()) {
                    // 还没有模型列表时保留手动输入，刷新成功后切换为选择器。
                    OutlinedTextField(
                        value = model,
                        onValueChange = { model = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.ai_settings_model)) },
                        placeholder = { Text(stringResource(R.string.ai_settings_model_hint)) },
                        singleLine = true,
                    )
                } else {
                    ModelSelector(
                        model = model,
                        models = models,
                        onSelect = { model = it },
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LifeHubSpacing.sm),
                ) {
                    OutlinedButton(
                        onClick = {
                            onRefresh(draft(), apiKey.takeIf { it.isNotBlank() }) { list, message ->
                                if (message == null) {
                                    models = list
                                    error = null
                                } else {
                                    error = message
                                }
                            }
                        },
                        enabled = !refreshing && baseUrl.isNotBlank(),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_refresh),
                            contentDescription = null,
                            modifier = Modifier.size(LifeHubSizes.iconSmall),
                        )
                        Spacer(modifier = Modifier.width(LifeHubSpacing.xs))
                        Text(
                            text = stringResource(
                                if (refreshing) {
                                    R.string.ai_settings_refreshing_models
                                } else {
                                    R.string.ai_settings_refresh_models
                                },
                            ),
                        )
                    }
                    if (refreshing) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp))
                    }
                }
                if (models.isEmpty()) {
                    Text(
                        text = stringResource(R.string.ai_settings_models_empty),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.ai_settings_api_key)) },
                    placeholder = {
                        Text(
                            text = stringResource(
                                if (hasApiKey) {
                                    R.string.ai_settings_api_key_saved
                                } else {
                                    R.string.ai_settings_api_key_hint
                                },
                            ),
                        )
                    },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                )
                preset?.keyHint?.let { hint ->
                    Text(
                        text = hint,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                error?.let { message ->
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val saveError = onSave(draft(), apiKey.takeIf { it.isNotBlank() })
                    if (saveError == null) {
                        onDismiss()
                    } else {
                        error = saveError
                    }
                },
            ) {
                Text(stringResource(R.string.ai_settings_save))
            }
        },
        dismissButton = {
            Row {
                if (hasApiKey) {
                    TextButton(
                        onClick = {
                            apiKey = ""
                            onClearKey()
                            onDismiss()
                        },
                    ) {
                        Text(stringResource(R.string.ai_settings_clear_key))
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.ai_settings_close))
                }
            }
        },
    )
}

/** 模型选择器：下拉菜单 + 关键字过滤，适合几十上百个模型的档案。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModelSelector(
    model: String,
    models: List<String>,
    onSelect: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val filtered = remember(models, query) {
        val keyword = query.trim()
        if (keyword.isEmpty()) {
            models
        } else {
            models.filter { it.contains(keyword, ignoreCase = true) }
        }
    }

    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = it },
    ) {
        OutlinedTextField(
            value = model,
            onValueChange = {},
            readOnly = true,
            modifier = Modifier
                .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                .fillMaxWidth(),
            label = { Text(stringResource(R.string.ai_settings_model)) },
            placeholder = { Text(stringResource(R.string.ai_settings_model_hint)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            singleLine = true,
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .fillMaxWidth(),
                placeholder = { Text(stringResource(R.string.ai_settings_model_search)) },
                singleLine = true,
            )
            if (filtered.isEmpty()) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.ai_settings_models_no_match)) },
                    onClick = {},
                    enabled = false,
                )
            } else {
                filtered.forEach { item ->
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = item,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        onClick = {
                            onSelect(item)
                            query = ""
                            expanded = false
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun PluginAiGroupCard(
    group: AiPluginAiGroup,
    onPluginToggle: (Boolean) -> Unit,
    onToolToggle: (String, Boolean) -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        shape = RoundedCornerShape(20.dp),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = group.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                )
                Switch(
                    checked = group.enabled,
                    onCheckedChange = onPluginToggle,
                )
            }
            group.tools.forEach { tool ->
                ToolGrantRow(tool = tool, onToggle = onToolToggle)
            }
        }
    }
}

@Composable
private fun ToolGrantRow(
    tool: AiToolGrantRow,
    onToggle: (String, Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = tool.name,
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                text = aiRiskLabel(tool.riskLevel),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (tool.description.isNotBlank()) {
                Text(
                    text = tool.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (tool.riskLevel == PluginAiToolRiskLevels.READ_ONLY) {
            Text(
                text = stringResource(R.string.ai_settings_tool_read_only),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Switch(
                checked = tool.granted,
                onCheckedChange = { granted -> onToggle(tool.name, granted) },
            )
        }
    }
}
