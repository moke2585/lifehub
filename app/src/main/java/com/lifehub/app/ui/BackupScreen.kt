package com.lifehub.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lifehub.app.R
import com.lifehub.app.backup.AutoBackupInfo
import com.lifehub.app.backup.BackupPreview
import com.lifehub.app.backup.BackupViewModel
import com.lifehub.app.ui.theme.LifeHubContentWidth
import com.lifehub.app.ui.theme.LifeHubElevation
import com.lifehub.app.ui.theme.LifeHubLoadingBar
import com.lifehub.app.ui.theme.LifeHubPrimaryButton
import com.lifehub.app.ui.theme.LifeHubSpacing
import com.lifehub.app.ui.theme.LifeHubSwitch
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: BackupViewModel = viewModel(),
) {
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    val timeFormat = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()) }
    var password by remember { mutableStateOf("") }
    var encrypt by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<BackupPreview?>(null) }
    var autoBackups by remember { mutableStateOf<List<AutoBackupInfo>>(emptyList()) }
    var pendingDeleteAutoBackup by remember { mutableStateOf<AutoBackupInfo?>(null) }

    fun showMessage(message: String) {
        scope.launch { snackbarHostState.showSnackbar(message) }
    }

    fun formatBytes(bytes: Long): String = when {
        bytes >= 1024L * 1024L -> String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0))
        bytes >= 1024L -> String.format(Locale.ROOT, "%.0f KB", bytes / 1024.0)
        else -> "$bytes B"
    }

    fun refreshAutoBackups() {
        scope.launch { autoBackups = viewModel.listAutoBackups() }
    }

    LaunchedEffect(Unit) { autoBackups = viewModel.listAutoBackups() }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        if (encrypt && password.length < 8) {
            showMessage(context.getString(R.string.backup_password_short))
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            busy = true
            viewModel.export(password, uri, encrypt).fold(
                onSuccess = { showMessage(context.getString(R.string.backup_export_success)) },
                onFailure = { error ->
                    showMessage(
                        context.getString(
                            R.string.backup_export_failed,
                            error.message ?: context.getString(R.string.backup_unknown_error),
                        ),
                    )
                },
            )
            busy = false
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        // 口令可以为空：未加密备份直接导入；加密备份缺少口令时由管理器给出明确提示。
        scope.launch {
            busy = true
            viewModel.inspect(password, uri).fold(
                onSuccess = { preview = it },
                onFailure = { error ->
                    showMessage(
                        context.getString(
                            R.string.backup_import_failed,
                            error.message ?: context.getString(R.string.backup_unknown_error),
                        ),
                    )
                },
            )
            busy = false
        }
    }

    Scaffold(
        modifier = modifier,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.backup_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            painter = painterResource(R.drawable.ic_arrow_back),
                            contentDescription = stringResource(R.string.error_back),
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
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(LifeHubSpacing.xl),
                verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.lg),
            ) {
                // 自动本地备份：免口令、应用私有存储加密，降低数据丢失风险。
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    ),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    elevation = CardDefaults.cardElevation(defaultElevation = LifeHubElevation.card),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(LifeHubSpacing.lg),
                        verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.sm),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.backup_auto_title),
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                Text(
                                    text = stringResource(R.string.backup_auto_description),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Spacer(modifier = Modifier.size(LifeHubSpacing.sm))
                            FilledTonalButton(
                                onClick = {
                                    scope.launch {
                                        busy = true
                                        viewModel.createAutoBackup().fold(
                                            onSuccess = {
                                                autoBackups = viewModel.listAutoBackups()
                                                showMessage(context.getString(R.string.backup_auto_created))
                                            },
                                            onFailure = { error ->
                                                showMessage(
                                                    context.getString(
                                                        R.string.backup_auto_failed,
                                                        error.message
                                                            ?: context.getString(R.string.backup_unknown_error),
                                                    ),
                                                )
                                            },
                                        )
                                        busy = false
                                    }
                                },
                                enabled = !busy,
                            ) {
                                Text(stringResource(R.string.backup_auto_create))
                            }
                        }
                        if (autoBackups.isEmpty()) {
                            Text(
                                text = stringResource(R.string.backup_auto_empty),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            autoBackups.forEach { info ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = timeFormat.format(Date(info.createdAt)),
                                            style = MaterialTheme.typography.bodyMedium,
                                        )
                                        Text(
                                            text = formatBytes(info.sizeBytes),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    TextButton(
                                        onClick = {
                                            scope.launch {
                                                busy = true
                                                viewModel.inspectAutoBackup(info.id).fold(
                                                    onSuccess = { preview = it },
                                                    onFailure = { error ->
                                                        showMessage(
                                                            context.getString(
                                                                R.string.backup_import_failed,
                                                                error.message ?: context.getString(
                                                                    R.string.backup_unknown_error,
                                                                ),
                                                            ),
                                                        )
                                                    },
                                                )
                                                busy = false
                                            }
                                        },
                                        enabled = !busy,
                                    ) {
                                        Text(stringResource(R.string.backup_auto_restore))
                                    }
                                    IconButton(
                                        onClick = { pendingDeleteAutoBackup = info },
                                        enabled = !busy,
                                    ) {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_trash),
                                            contentDescription = stringResource(R.string.backup_auto_delete),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    ),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    elevation = CardDefaults.cardElevation(
                        defaultElevation = LifeHubElevation.card,
                    ),
                ) {
                    Text(
                        text = stringResource(R.string.backup_description),
                        modifier = Modifier.padding(LifeHubSpacing.lg),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.backup_password_label)) },
                    supportingText = {
                        Text(
                            stringResource(
                                if (encrypt) {
                                    R.string.backup_password_hint
                                } else {
                                    R.string.backup_password_hint_unencrypted
                                },
                            ),
                        )
                    },
                    singleLine = true,
                    shape = MaterialTheme.shapes.small,
                    visualTransformation = PasswordVisualTransformation(),
                    enabled = !busy,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LifeHubSpacing.md),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.backup_encrypt_label),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            text = stringResource(R.string.backup_encrypt_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    LifeHubSwitch(
                        checked = encrypt,
                        onCheckedChange = { encrypt = it },
                        enabled = !busy,
                    )
                }

                if (busy) {
                    LifeHubLoadingBar(modifier = Modifier.fillMaxWidth())
                }

                Row(horizontalArrangement = Arrangement.spacedBy(LifeHubSpacing.md)) {
                    LifeHubPrimaryButton(
                        onClick = { exportLauncher.launch(viewModel.suggestedFileName()) },
                        modifier = Modifier.weight(1f),
                        enabled = !busy && (!encrypt || password.length >= 8),
                    ) {
                        Text(stringResource(R.string.backup_export))
                    }
                    FilledTonalButton(
                        onClick = { importLauncher.launch(arrayOf("*/*")) },
                        modifier = Modifier.weight(1f),
                        enabled = !busy,
                    ) {
                        Text(stringResource(R.string.backup_import))
                    }
                }
                Spacer(modifier = Modifier.height(LifeHubSpacing.sm))
            }
        }
    }

    preview?.let { pending ->
        AlertDialog(
            onDismissRequest = { preview = null },
            title = { Text(stringResource(R.string.backup_preview_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.sm)) {
                    Text(
                        stringResource(
                            R.string.backup_preview_message,
                            timeFormat.format(Date(pending.archive.createdAt)),
                        ),
                    )
                    Text(
                        stringResource(
                            R.string.backup_preview_archive_meta,
                            pending.archive.appVersion,
                            pending.archive.hostVersionCode,
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (!pending.encrypted) {
                        Text(
                            text = stringResource(R.string.backup_preview_unencrypted_warning),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    pending.archive.plugins.forEach { plugin ->
                        val currentVersion = pending.descriptors[plugin.pluginId]
                            ?.manifest
                            ?.version
                            ?: "?"
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                stringResource(
                                    R.string.backup_preview_plugin,
                                    plugin.name,
                                    plugin.recordCount,
                                    pending.existingRecordCounts[plugin.pluginId] ?: 0,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Text(
                                text = stringResource(
                                    R.string.backup_preview_plugin_meta,
                                    plugin.pluginVersion,
                                    plugin.dataSchemaVersion,
                                    currentVersion,
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val importing = pending
                        preview = null
                        scope.launch {
                            busy = true
                            viewModel.apply(importing).fold(
                                onSuccess = {
                                    showMessage(context.getString(R.string.backup_import_success))
                                },
                                onFailure = { error ->
                                    showMessage(
                                        context.getString(
                                            R.string.backup_apply_failed,
                                            error.message
                                                ?: context.getString(R.string.backup_unknown_error),
                                        ),
                                    )
                                },
                            )
                            busy = false
                        }
                    },
                ) {
                    Text(stringResource(R.string.backup_preview_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { preview = null }) {
                    Text(stringResource(R.string.dialog_cancel))
                }
            },
        )
    }

    pendingDeleteAutoBackup?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeleteAutoBackup = null },
            title = { Text(stringResource(R.string.backup_auto_delete_title)) },
            text = { Text(timeFormat.format(Date(target.createdAt))) },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDeleteAutoBackup = null
                        scope.launch {
                            busy = true
                            viewModel.deleteAutoBackup(target.id)
                            autoBackups = viewModel.listAutoBackups()
                            busy = false
                        }
                    },
                ) {
                    Text(
                        text = stringResource(R.string.backup_auto_delete_confirm),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteAutoBackup = null }) {
                    Text(stringResource(R.string.dialog_cancel))
                }
            },
        )
    }
}
