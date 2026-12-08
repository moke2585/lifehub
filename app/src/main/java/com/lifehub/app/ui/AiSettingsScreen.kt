package com.lifehub.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lifehub.app.R
import com.lifehub.app.ai.AiPluginAiGroup
import com.lifehub.app.ai.AiSettingsViewModel
import com.lifehub.app.ai.AiToolGrantRow
import com.lifehub.app.ui.theme.LifeHubSpacing
import com.lifehub.pluginapi.PluginAiToolRiskLevels
import kotlinx.coroutines.launch

/**
 * AI 设置页：模型配置、数据外发说明与插件工具授权。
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

    var baseUrl by rememberSaveable { mutableStateOf(viewModel.state.value.baseUrl) }
    var model by rememberSaveable { mutableStateOf(viewModel.state.value.model) }
    var apiKey by rememberSaveable { mutableStateOf("") }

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
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = LifeHubSpacing.md, vertical = LifeHubSpacing.sm),
            verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.md),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.ai_settings_enable),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        text = stringResource(R.string.ai_settings_enable_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = state.enabled,
                    onCheckedChange = viewModel::setEnabled,
                )
            }

            HorizontalDivider()

            Text(
                text = stringResource(R.string.ai_settings_model_section),
                style = MaterialTheme.typography.titleSmall,
            )
            OutlinedTextField(
                value = baseUrl,
                onValueChange = { baseUrl = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.ai_settings_endpoint)) },
                placeholder = { Text(stringResource(R.string.ai_settings_endpoint_hint)) },
                singleLine = true,
            )
            OutlinedTextField(
                value = model,
                onValueChange = { model = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.ai_settings_model)) },
                placeholder = { Text(stringResource(R.string.ai_settings_model_hint)) },
                singleLine = true,
            )
            OutlinedTextField(
                value = apiKey,
                onValueChange = { apiKey = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.ai_settings_api_key)) },
                placeholder = {
                    Text(
                        stringResource(
                            if (state.hasApiKey) {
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
            Row(
                horizontalArrangement = Arrangement.spacedBy(LifeHubSpacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    onClick = {
                        val error = viewModel.saveEndpointAndModel(baseUrl, model)
                        if (error != null) {
                            show(error)
                        } else {
                            if (apiKey.isNotBlank()) {
                                viewModel.saveApiKey(apiKey)
                                apiKey = ""
                            }
                            show("已保存。如果修改了 API Key，请确认它已写入。")
                        }
                    },
                ) {
                    Text(stringResource(R.string.ai_settings_save))
                }
                if (state.hasApiKey) {
                    TextButton(
                        onClick = {
                            viewModel.saveApiKey(null)
                            show("已清除 API Key。")
                        },
                    ) {
                        Text(stringResource(R.string.ai_settings_clear_key))
                    }
                }
            }

            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = stringResource(R.string.ai_settings_egress_notice),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                )
            }

            HorizontalDivider()

            Text(
                text = stringResource(R.string.ai_settings_tools_section),
                style = MaterialTheme.typography.titleSmall,
            )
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

            Text(
                text = stringResource(R.string.ai_settings_data_section),
                style = MaterialTheme.typography.titleSmall,
            )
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
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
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
