package com.lifehub.app.ui

import android.content.Context
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import com.lifehub.app.BuildConfig
import com.lifehub.app.R
import com.lifehub.app.host.NotificationAvailability
import com.lifehub.app.plugin.PluginRegistryState
import com.lifehub.app.plugin.apk.ApkLaunchBlock
import com.lifehub.app.plugin.apk.ApkRestrictionReason
import com.lifehub.app.plugin.apk.PluginLaunchSettings
import com.lifehub.app.update.AppUpdateRelease
import com.lifehub.app.update.AppUpdateState
import com.lifehub.app.ui.theme.LifeHubContentWidth
import com.lifehub.app.ui.theme.LifeHubDarkColors
import com.lifehub.app.ui.theme.LifeHubElevation
import com.lifehub.app.ui.theme.LifeHubLightColors
import com.lifehub.app.ui.theme.LifeHubSizes
import com.lifehub.app.ui.theme.LifeHubSpacing
import com.lifehub.app.ui.theme.LifeHubExpressiveShapes
import com.lifehub.app.ui.theme.LifeHubMotion
import com.lifehub.app.ui.theme.LifeHubPrimaryButton
import com.lifehub.app.ui.theme.LifeHubSwitch
import com.lifehub.app.ui.theme.LifeHubTheme
import com.lifehub.app.ui.theme.LocalReduceMotion
import com.lifehub.app.ui.theme.LocalThemePreferenceStore
import com.lifehub.app.ui.theme.ThemeMode
import com.lifehub.app.ui.theme.pressScale
import com.lifehub.app.ui.theme.rememberPressScale
import com.lifehub.app.ui.theme.staggeredAppearance
import com.lifehub.pluginapi.PluginApiVersion
import com.lifehub.pluginapi.PluginDataResult
import com.lifehub.pluginapi.PluginDescriptor
import com.lifehub.pluginapi.PluginManifest
import com.lifehub.pluginapi.PluginPage
import com.lifehub.pluginapi.PluginStatus
import java.util.Locale
import kotlinx.coroutines.launch

/**
 * 插件主页：已启用的工具优先展示并可直接打开，未启用插件提供明确的启用入口。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    state: PluginRegistryState,
    quarantinedIds: Set<String>,
    onPluginClick: (String) -> Unit,
    onPluginOpen: (String) -> Unit,
    onPluginQuickCreate: (String, String) -> Unit,
    onPluginWidgetOpen: (String, String, Map<String, String>) -> Unit,
    loadWidgetData: suspend (String, String, Map<String, String>) -> PluginDataResult,
    onPluginToggle: (String, Boolean) -> Unit,
    onPluginReinstall: (String) -> Unit,
    onOpenSearch: () -> Unit,
    modifier: Modifier = Modifier,
    recentPluginIds: List<String> = emptyList(),
    apkLaunchBlocks: List<ApkLaunchBlock> = emptyList(),
    onRetryApkDiscovery: () -> Unit = {},
    onOpenDrawer: (() -> Unit)? = null,
    onOpenMarket: (() -> Unit)? = null,
    onOpenAi: (() -> Unit)? = null,
    aiRefreshTokens: Map<String, Int> = emptyMap(),
    notificationIssue: NotificationAvailability? = null,
    onFixNotification: () -> Unit = {},
    showExactAlarmHint: Boolean = false,
    onFixExactAlarm: () -> Unit = {},
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            LifeHubTopBar(
                title = { LifeHubTopBarTitle(stringResource(R.string.app_name)) },
                navigationIcon = {
                    if (onOpenDrawer != null) {
                        IconButton(onClick = onOpenDrawer) {
                            Icon(
                                painter = painterResource(R.drawable.ic_menu),
                                contentDescription = stringResource(R.string.drawer_open),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                actions = {
                    if (onOpenAi != null) {
                        IconButton(onClick = onOpenAi) {
                            Icon(
                                painter = painterResource(R.drawable.ic_hubby_ai),
                                contentDescription = stringResource(R.string.ai_assistant_title),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                    IconButton(onClick = onOpenSearch) {
                        Icon(
                            painter = painterResource(R.drawable.ic_search),
                            contentDescription = stringResource(R.string.home_search),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        val contentModifier = Modifier
            .fillMaxSize()
            .padding(innerPadding)

        when (state) {
            PluginRegistryState.Loading -> LoadingContent(contentModifier)
            is PluginRegistryState.Failed -> FailedContent(state.message, contentModifier)
            is PluginRegistryState.Ready -> PluginHomeContent(
                plugins = state.plugins,
                quarantinedIds = quarantinedIds,
                onPluginClick = onPluginClick,
                onPluginOpen = onPluginOpen,
                onPluginQuickCreate = onPluginQuickCreate,
                onPluginWidgetOpen = onPluginWidgetOpen,
                loadWidgetData = loadWidgetData,
                onPluginToggle = onPluginToggle,
                onPluginReinstall = onPluginReinstall,
                recentPluginIds = recentPluginIds,
                apkLaunchBlocks = apkLaunchBlocks,
                onRetryApkDiscovery = onRetryApkDiscovery,
                onOpenMarket = onOpenMarket,
                aiRefreshTokens = aiRefreshTokens,
                notificationIssue = notificationIssue,
                onFixNotification = onFixNotification,
                showExactAlarmHint = showExactAlarmHint,
                onFixExactAlarm = onFixExactAlarm,
                modifier = contentModifier,
            )
        }
    }
}

@Composable
internal fun HomeDrawer(
    themeAvailable: Boolean,
    updateState: AppUpdateState,
    onTheme: () -> Unit,
    onAiSettings: () -> Unit,
    onMarket: () -> Unit,
    onImport: () -> Unit,
    onBackup: () -> Unit,
    onCheckUpdate: () -> Unit,
) {
    ModalDrawerSheet(
        modifier = Modifier.fillMaxWidth(0.75f),
        drawerContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        DrawerHeader()
        HorizontalDivider(
            modifier = Modifier.padding(horizontal = LifeHubSpacing.lg),
            color = MaterialTheme.colorScheme.outlineVariant,
        )
        Column(
            modifier = Modifier.padding(
                horizontal = LifeHubSpacing.md,
                vertical = LifeHubSpacing.sm,
            ),
            verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.xxs),
        ) {
            if (themeAvailable) {
                DrawerEntry(
                    icon = R.drawable.ic_theme,
                    label = stringResource(R.string.drawer_theme),
                    onClick = onTheme,
                )
            }
            DrawerEntry(
                icon = R.drawable.ic_hubby_ai,
                label = stringResource(R.string.drawer_ai),
                onClick = onAiSettings,
            )
            DrawerEntry(
                icon = R.drawable.ic_market,
                label = stringResource(R.string.drawer_market),
                onClick = onMarket,
            )
            DrawerEntry(
                icon = R.drawable.ic_import,
                label = stringResource(R.string.drawer_import),
                onClick = onImport,
            )
            DrawerEntry(
                icon = R.drawable.ic_notes,
                label = stringResource(R.string.drawer_backup),
                onClick = onBackup,
            )
        }
        HorizontalDivider(
            modifier = Modifier.padding(horizontal = LifeHubSpacing.lg),
            color = MaterialTheme.colorScheme.outlineVariant,
        )
        NavigationDrawerItem(
            label = {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(stringResource(R.string.drawer_check_update))
                    Text(
                        text = updateStatusText(updateState),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (updateState is AppUpdateState.Available) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
            },
            icon = {
                Icon(
                    painter = painterResource(R.drawable.ic_refresh),
                    contentDescription = null,
                )
            },
            selected = false,
            onClick = onCheckUpdate,
            modifier = Modifier.padding(horizontal = LifeHubSpacing.md),
        )
    }
}

@Composable
private fun DrawerHeader() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    listOf(
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                        MaterialTheme.colorScheme.surfaceContainerLow,
                    ),
                ),
            )
            .padding(horizontal = LifeHubSpacing.xl, vertical = LifeHubSpacing.xxl),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LifeHubSpacing.md),
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(48.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        painter = painterResource(R.drawable.ic_launcher_foreground),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(30.dp),
                    )
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.titleLarge,
                )
                Text(
                    text = stringResource(R.string.drawer_version, BuildConfig.VERSION_NAME),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun DrawerEntry(
    @DrawableRes icon: Int,
    label: String,
    onClick: () -> Unit,
) {
    NavigationDrawerItem(
        label = { Text(label) },
        icon = { Icon(painter = painterResource(icon), contentDescription = null) },
        selected = false,
        onClick = onClick,
        modifier = Modifier.padding(horizontal = LifeHubSpacing.md),
    )
}

@Composable
private fun updateStatusText(state: AppUpdateState): String = when (state) {
    AppUpdateState.Idle -> stringResource(R.string.update_status_idle)
    AppUpdateState.Checking -> stringResource(R.string.update_status_checking)
    AppUpdateState.UpToDate -> stringResource(R.string.update_status_current)
    is AppUpdateState.Available -> stringResource(
        R.string.update_status_available,
        state.release.version,
    )

    is AppUpdateState.Downloading -> stringResource(R.string.update_downloading)
    is AppUpdateState.Installing -> stringResource(R.string.update_installing)
    is AppUpdateState.Failed -> state.message
}

@Composable
internal fun AppUpdateAvailableDialog(
    release: AppUpdateRelease,
    onUpdate: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.update_dialog_title, release.version)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.sm),
            ) {
                Text(
                    text = release.notes.takeIf { it.isNotBlank() }
                        ?: stringResource(R.string.update_dialog_notes_empty),
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (release.apkSize > 0) {
                    Text(
                        text = stringResource(
                            R.string.update_dialog_size,
                            formatUpdateSize(release.apkSize),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            LifeHubPrimaryButton(onClick = onUpdate) {
                Text(stringResource(R.string.update_now))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.update_later))
            }
        },
    )
}

@Composable
internal fun AppUpdateProgressDialog(state: AppUpdateState) {
    val message = when (state) {
        is AppUpdateState.Downloading -> stringResource(R.string.update_downloading)
        else -> stringResource(R.string.update_installing)
    }
    AlertDialog(
        onDismissRequest = {},
        title = { Text(stringResource(R.string.app_name)) },
        text = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LifeHubSpacing.md),
            ) {
                CircularProgressIndicator(modifier = Modifier.size(LifeHubSizes.icon))
                Text(message)
            }
        },
        confirmButton = {},
    )
}

@Composable
internal fun AppUpdateFailedDialog(
    message: String,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.update_failed_title)) },
        text = { Text(message) },
        confirmButton = {
            TextButton(onClick = onRetry) {
                Text(stringResource(R.string.update_retry))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.update_close))
            }
        },
    )
}

private fun formatUpdateSize(bytes: Long): String =
    String.format(Locale.getDefault(), "%.1f MB", bytes / 1024f / 1024f)

@Composable
internal fun AppearanceDialog(
    current: ThemeMode,
    dynamicColor: Boolean,
    dynamicColorSupported: Boolean,
    reduceMotion: Boolean,
    onSelect: (ThemeMode) -> Unit,
    onDynamicColorChange: (Boolean) -> Unit,
    onReduceMotionChange: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.appearance_title)) },
        text = {
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(LifeHubSpacing.sm),
                ) {
                    ThemeMode.entries.forEach { mode ->
                        ThemeModeCard(
                            mode = mode,
                            selected = mode == current,
                            onClick = { onSelect(mode) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                HorizontalDivider(
                    modifier = Modifier.padding(vertical = LifeHubSpacing.sm),
                    color = MaterialTheme.colorScheme.outlineVariant,
                )
                if (dynamicColorSupported) {
                    AppearanceToggleRow(
                        title = stringResource(R.string.appearance_dynamic_color),
                        hint = stringResource(R.string.appearance_dynamic_color_hint),
                        checked = dynamicColor,
                        onCheckedChange = onDynamicColorChange,
                    )
                }
                AppearanceToggleRow(
                    title = stringResource(R.string.appearance_reduce_motion),
                    hint = stringResource(R.string.appearance_reduce_motion_hint),
                    checked = reduceMotion,
                    onCheckedChange = onReduceMotionChange,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.appearance_close))
            }
        },
    )
}

/** 主题预览卡：直接画出该主题下的迷你界面，选中时描主色边。 */
@Composable
private fun ThemeModeCard(
    mode: ThemeMode,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val label = when (mode) {
        ThemeMode.SYSTEM -> stringResource(R.string.appearance_system)
        ThemeMode.LIGHT -> stringResource(R.string.appearance_light)
        ThemeMode.DARK -> stringResource(R.string.appearance_dark)
    }
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .selectable(
                selected = selected,
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                role = Role.RadioButton,
                onClick = onClick,
            )
            .pressScale(interactionSource)
            .padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(72.dp)
                .clip(RoundedCornerShape(14.dp))
                .border(
                    width = if (selected) 2.dp else 1.dp,
                    color = if (selected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.outlineVariant
                    },
                    shape = RoundedCornerShape(14.dp),
                ),
        ) {
            when (mode) {
                ThemeMode.SYSTEM -> Row(modifier = Modifier.fillMaxSize()) {
                    ThemePreviewPane(
                        colors = LifeHubLightColors,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    )
                    ThemePreviewPane(
                        colors = LifeHubDarkColors,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    )
                }

                ThemeMode.LIGHT -> ThemePreviewPane(
                    colors = LifeHubLightColors,
                    modifier = Modifier.fillMaxSize(),
                )

                ThemeMode.DARK -> ThemePreviewPane(
                    colors = LifeHubDarkColors,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
    }
}

/** 迷你界面：一段标题、两行正文与一个主色按钮，颜色取自指定主题。 */
@Composable
private fun ThemePreviewPane(
    colors: ColorScheme,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .background(colors.surface)
            .padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            modifier = Modifier
                .width(22.dp)
                .height(6.dp)
                .clip(CircleShape)
                .background(colors.primary),
        )
        Box(
            modifier = Modifier
                .fillMaxWidth(0.8f)
                .height(4.dp)
                .clip(CircleShape)
                .background(colors.surfaceVariant),
        )
        Box(
            modifier = Modifier
                .fillMaxWidth(0.55f)
                .height(4.dp)
                .clip(CircleShape)
                .background(colors.surfaceVariant),
        )
        Spacer(modifier = Modifier.weight(1f))
        Box(
            modifier = Modifier
                .align(Alignment.End)
                .width(20.dp)
                .height(10.dp)
                .clip(CircleShape)
                .background(colors.primaryContainer),
        )
    }
}

@Composable
private fun AppearanceToggleRow(
    title: String,
    hint: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                text = hint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(modifier = Modifier.width(LifeHubSpacing.md))
        LifeHubSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
        )
    }
}

@Composable
private fun PluginHomeContent(
    plugins: List<PluginDescriptor>,
    quarantinedIds: Set<String>,
    onPluginClick: (String) -> Unit,
    onPluginOpen: (String) -> Unit,
    onPluginQuickCreate: (String, String) -> Unit,
    onPluginWidgetOpen: (String, String, Map<String, String>) -> Unit,
    loadWidgetData: suspend (String, String, Map<String, String>) -> PluginDataResult,
    onPluginToggle: (String, Boolean) -> Unit,
    onPluginReinstall: (String) -> Unit,
    modifier: Modifier = Modifier,
    recentPluginIds: List<String> = emptyList(),
    apkLaunchBlocks: List<ApkLaunchBlock> = emptyList(),
    onRetryApkDiscovery: () -> Unit = {},
    onOpenMarket: (() -> Unit)? = null,
    aiRefreshTokens: Map<String, Int> = emptyMap(),
    notificationIssue: NotificationAvailability? = null,
    onFixNotification: () -> Unit = {},
    showExactAlarmHint: Boolean = false,
    onFixExactAlarm: () -> Unit = {},
) {
    val groups = remember(plugins) { groupPluginsForHome(plugins) }
    val context = LocalContext.current
    val widgetPrefs = remember(context) {
        context.getSharedPreferences("lifehub_home_widgets", Context.MODE_PRIVATE)
    }
    var widgetConfig by remember {
        mutableStateOf(
            HomeWidgetPreferences(
                order = decodeWidgetKeys(widgetPrefs.getString("order", null)).toList(),
                hidden = decodeWidgetKeys(widgetPrefs.getString("hidden", null)),
            ),
        )
    }
    var editingWidgets by remember { mutableStateOf(false) }
    var showLaunchGuide by remember { mutableStateOf(false) }

    LaunchedEffect(apkLaunchBlocks.isEmpty()) {
        // 插件恢复后自动收起引导弹窗。
        if (apkLaunchBlocks.isEmpty()) showLaunchGuide = false
    }
    val availableWidgets = remember(plugins) { availableHomeWidgets(plugins) }
    val orderedWidgets = remember(availableWidgets, widgetConfig) {
        orderHomeWidgets(availableWidgets, widgetConfig)
    }
    val widgets = remember(orderedWidgets, widgetConfig) {
        visibleHomeWidgets(orderedWidgets, widgetConfig)
    }
    val updateWidgetConfig: (HomeWidgetPreferences) -> Unit = { updated ->
        widgetConfig = updated
        widgetPrefs.edit {
            putString("order", updated.order.joinToString("\n"))
            putString("hidden", updated.hidden.joinToString("\n"))
        }
    }
    val pinPrefs = remember(context) {
        context.getSharedPreferences("lifehub_home_plugins", Context.MODE_PRIVATE)
    }
    var pinnedIds by remember {
        mutableStateOf(
            pinPrefs.getString("pinned", "").orEmpty()
                .split('\n').filter { it.isNotBlank() }.toSet(),
        )
    }
    var recentSort by remember {
        mutableStateOf(pinPrefs.getString("recent_sort", "false") == "true")
    }
    val orderedEnabled = remember(groups.enabled, pinnedIds, recentPluginIds, recentSort) {
        sortHomePlugins(groups.enabled, pinnedIds, recentPluginIds, recentSort)
    }
    val togglePin: (String) -> Unit = { pluginId ->
        val updated = if (pluginId in pinnedIds) {
            pinnedIds - pluginId
        } else {
            pinnedIds + pluginId
        }
        pinnedIds = updated
        pinPrefs.edit { putString("pinned", updated.joinToString("\n")) }
    }
    val enabledCount = groups.enabled.size
    val otherCount = plugins.size - enabledCount
    val windowWidth = with(LocalDensity.current) {
        LocalWindowInfo.current.containerSize.width.toDp()
    }
    val pageGutter = when {
        windowWidth >= 1200.dp -> LifeHubContentWidth.expanded
        windowWidth >= 840.dp -> LifeHubContentWidth.medium
        else -> LifeHubContentWidth.compact
    }
    val pluginColumns = if (windowWidth >= 1000.dp) 2 else 1
    val enabledColumns = if (orderedEnabled.size == 1) 1 else pluginColumns
    val attentionColumns = if (groups.attention.size == 1) 1 else pluginColumns
    val availableColumns = if (groups.available.size == 1) 1 else pluginColumns

    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        MaterialWallpaperBackground()
        LazyColumn(
            modifier = Modifier
                .widthIn(max = LifeHubContentWidth.maxHome)
                .fillMaxWidth()
                .fillMaxHeight(),
            contentPadding = PaddingValues(
                horizontal = pageGutter,
                vertical = LifeHubSpacing.xl,
            ),
            verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.md),
        ) {
            item {
                HomeHero(
                    enabledCount = enabledCount,
                    otherCount = otherCount,
                )
            }

            if (notificationIssue != null) {
                item {
                    NotificationPermissionCard(
                        issue = notificationIssue,
                        onFix = onFixNotification,
                    )
                }
            }

            if (showExactAlarmHint) {
                item {
                    ExactAlarmHintCard(onFix = onFixExactAlarm)
                }
            }

            if (apkLaunchBlocks.isNotEmpty()) {
                item {
                    ApkLaunchBlockedCard(
                        count = apkLaunchBlocks.size,
                        startBlockedOnly = apkLaunchBlocks.all {
                            it.reason == ApkRestrictionReason.START_BLOCKED
                        },
                        onClick = { showLaunchGuide = true },
                    )
                }
            }

            if (availableWidgets.isNotEmpty()) {
                item {
                    HomeWidgetSection(
                        widgets = widgets,
                        loadData = loadWidgetData,
                        onOpen = onPluginWidgetOpen,
                        onEdit = { editingWidgets = true },
                        refreshTokens = aiRefreshTokens,
                    )
                }
            }

            if (plugins.isEmpty()) {
                item { EmptyPluginsCard() }
            } else {
                item {
                    SectionHeader(
                        title = stringResource(R.string.home_section_enabled),
                        count = enabledCount,
                        trailing = {
                            FilterChip(
                                selected = recentSort,
                                onClick = {
                                    recentSort = !recentSort
                                    pinPrefs.edit {
                                        putString("recent_sort", recentSort.toString())
                                    }
                                },
                                modifier = Modifier.height(LifeHubSizes.buttonCompact),
                                label = {
                                    Text(
                                        text = stringResource(
                                            if (recentSort) {
                                                R.string.home_sort_chip_recent
                                            } else {
                                                R.string.home_sort_chip_default
                                            },
                                        ),
                                        style = MaterialTheme.typography.labelMedium,
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_sort),
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                },
                            )
                        },
                    )
                }
                if (groups.enabled.isEmpty()) {
                    item { EnabledEmptyCard() }
                } else {
                    itemsIndexed(
                        items = orderedEnabled.chunked(enabledColumns),
                        key = { _, chunk -> "enabled-${chunk.first().pluginId}" },
                    ) { index, chunk ->
                        Row(
                            modifier = Modifier
                                .animateItem()
                                .staggeredAppearance(index),
                            horizontalArrangement = Arrangement.spacedBy(LifeHubSpacing.md),
                        ) {
                            chunk.forEach { descriptor ->
                                PluginHomeCard(
                                    descriptor = descriptor,
                                    quarantined = descriptor.pluginId in quarantinedIds,
                                    pinned = descriptor.pluginId in pinnedIds,
                                    onTogglePin = { togglePin(descriptor.pluginId) },
                                    onDetails = { onPluginClick(descriptor.pluginId) },
                                    onOpen = { onPluginOpen(descriptor.pluginId) },
                                    onQuickCreate = {
                                        descriptor.manifest?.quickCreate?.let { quick ->
                                            onPluginQuickCreate(descriptor.pluginId, quick.pageId)
                                        }
                                    },
                                    onToggle = { enabled ->
                                        onPluginToggle(descriptor.pluginId, enabled)
                                    },
                                    onReinstall = { onPluginReinstall(descriptor.pluginId) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            repeat(enabledColumns - chunk.size) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }

                if (groups.attention.isNotEmpty()) {
                    item {
                        SectionHeader(
                            title = stringResource(R.string.home_section_attention),
                            count = groups.attention.size,
                        )
                    }
                    itemsIndexed(
                        items = groups.attention.chunked(attentionColumns),
                        key = { _, chunk -> "attention-${chunk.first().pluginId}" },
                    ) { index, chunk ->
                        Row(
                            modifier = Modifier
                                .animateItem()
                                .staggeredAppearance(index),
                            horizontalArrangement = Arrangement.spacedBy(LifeHubSpacing.md),
                        ) {
                            chunk.forEach { descriptor ->
                                PluginHomeCard(
                                    descriptor = descriptor,
                                    quarantined = descriptor.pluginId in quarantinedIds,
                                    onDetails = { onPluginClick(descriptor.pluginId) },
                                    onOpen = { onPluginOpen(descriptor.pluginId) },
                                    onQuickCreate = {
                                        descriptor.manifest?.quickCreate?.let { quick ->
                                            onPluginQuickCreate(descriptor.pluginId, quick.pageId)
                                        }
                                    },
                                    onToggle = { enabled ->
                                        onPluginToggle(descriptor.pluginId, enabled)
                                    },
                                    onReinstall = { onPluginReinstall(descriptor.pluginId) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            repeat(attentionColumns - chunk.size) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }

                if (groups.available.isNotEmpty()) {
                    item {
                        SectionHeader(
                            title = stringResource(R.string.home_section_available),
                            count = groups.available.size,
                            trailing = onOpenMarket?.let {
                                {
                                    TextButton(onClick = it) {
                                        Text(stringResource(R.string.home_browse_market))
                                    }
                                }
                            },
                        )
                    }
                    itemsIndexed(
                        items = groups.available.chunked(availableColumns),
                        key = { _, chunk -> "available-${chunk.first().pluginId}" },
                    ) { index, chunk ->
                        Row(
                            modifier = Modifier
                                .animateItem()
                                .staggeredAppearance(index),
                            horizontalArrangement = Arrangement.spacedBy(LifeHubSpacing.md),
                        ) {
                            chunk.forEach { descriptor ->
                                PluginHomeCard(
                                    descriptor = descriptor,
                                    quarantined = descriptor.pluginId in quarantinedIds,
                                    onDetails = { onPluginClick(descriptor.pluginId) },
                                    onOpen = { onPluginOpen(descriptor.pluginId) },
                                    onQuickCreate = {
                                        descriptor.manifest?.quickCreate?.let { quick ->
                                            onPluginQuickCreate(descriptor.pluginId, quick.pageId)
                                        }
                                    },
                                    onToggle = { enabled ->
                                        onPluginToggle(descriptor.pluginId, enabled)
                                    },
                                    onReinstall = { onPluginReinstall(descriptor.pluginId) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            repeat(availableColumns - chunk.size) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }

            item { VersionFooter() }
        }
    }

    if (editingWidgets) {
        HomeWidgetEditorDialog(
            widgets = orderedWidgets,
            hidden = widgetConfig.hidden,
            visibleCount = widgets.size,
            onMove = { index, delta ->
                val target = index + delta
                if (index in orderedWidgets.indices && target in orderedWidgets.indices) {
                    val reordered = orderedWidgets.toMutableList().apply {
                        add(target, removeAt(index))
                    }
                    updateWidgetConfig(
                        widgetConfig.copy(order = reordered.map { it.key }),
                    )
                }
            },
            onToggle = { key, visible ->
                if (visible && widgets.size >= MAX_VISIBLE_HOME_WIDGETS) {
                    return@HomeWidgetEditorDialog
                }
                updateWidgetConfig(
                    widgetConfig.copy(
                        hidden = if (visible) {
                            widgetConfig.hidden - key
                        } else {
                            widgetConfig.hidden + key
                        },
                    ),
                )
            },
            onRestore = { updateWidgetConfig(HomeWidgetPreferences()) },
            onDismiss = { editingWidgets = false },
        )
    }

    if (showLaunchGuide && apkLaunchBlocks.isNotEmpty()) {
        ApkLaunchGuideDialog(
            blocks = apkLaunchBlocks,
            onRetry = onRetryApkDiscovery,
            onDismiss = { showLaunchGuide = false },
        )
    }
}

/** 通用首页提示卡：图标 + 标题 + 说明 + 右侧操作按钮，整卡可点。 */
@Composable
private fun HostHintCard(
    @DrawableRes icon: Int,
    title: String,
    message: String,
    actionLabel: String,
    onClick: () -> Unit,
    containerColor: Color = MaterialTheme.colorScheme.tertiaryContainer,
    contentColor: Color = MaterialTheme.colorScheme.onTertiaryContainer,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = LifeHubExpressiveShapes.tool,
        colors = CardDefaults.cardColors(
            containerColor = containerColor,
            contentColor = contentColor,
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LifeHubSpacing.lg, vertical = LifeHubSpacing.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                modifier = Modifier.size(22.dp),
            )
            Spacer(modifier = Modifier.width(LifeHubSpacing.sm))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.xxs),
            ) {
                Text(text = title, style = MaterialTheme.typography.titleSmall)
                Text(text = message, style = MaterialTheme.typography.bodySmall)
            }
            Spacer(modifier = Modifier.width(LifeHubSpacing.sm))
            TextButton(onClick = onClick) {
                Text(actionLabel)
            }
        }
    }
}

/** 首页通知权限提示卡：有插件需要通知但权限或通知开关不可用时显示。 */
@Composable
private fun NotificationPermissionCard(
    issue: NotificationAvailability,
    onFix: () -> Unit,
) {
    val permissionMissing = issue == NotificationAvailability.PERMISSION_MISSING
    HostHintCard(
        icon = R.drawable.ic_notification,
        title = stringResource(R.string.notification_permission_title),
        message = stringResource(
            if (permissionMissing) {
                R.string.notification_permission_message_permission
            } else {
                R.string.notification_permission_message_disabled
            },
        ),
        actionLabel = stringResource(
            if (permissionMissing) {
                R.string.notification_permission_action_request
            } else {
                R.string.notification_permission_action_settings
            },
        ),
        onClick = onFix,
    )
}

/** 首页精确闹钟提示卡：未开启「闹钟和提醒」时定时提醒可能延迟。 */
@Composable
private fun ExactAlarmHintCard(onFix: () -> Unit) {
    HostHintCard(
        icon = R.drawable.ic_clock,
        title = stringResource(R.string.exact_alarm_hint_title),
        message = stringResource(R.string.exact_alarm_hint_message),
        actionLabel = stringResource(R.string.exact_alarm_hint_action),
        onClick = onFix,
        containerColor = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    )
}

@Composable
private fun ApkLaunchBlockedCard(
    count: Int,
    startBlockedOnly: Boolean,
    onClick: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = LifeHubExpressiveShapes.tool,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LifeHubSpacing.lg, vertical = LifeHubSpacing.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.xxs),
            ) {
                Text(
                    text = stringResource(
                        if (startBlockedOnly) {
                            R.string.apk_launch_blocked_title
                        } else {
                            R.string.apk_restricted_title
                        },
                        count,
                    ),
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = stringResource(
                        if (startBlockedOnly) {
                            R.string.apk_launch_blocked_card_message
                        } else {
                            R.string.apk_restricted_card_message
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Spacer(modifier = Modifier.width(LifeHubSpacing.sm))
            Icon(
                painter = painterResource(R.drawable.ic_chevron_right),
                contentDescription = null,
            )
        }
    }
}

@Composable
private fun ApkLaunchGuideDialog(
    blocks: List<ApkLaunchBlock>,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val hasStartBlocked = blocks.any { it.reason == ApkRestrictionReason.START_BLOCKED }
    val hasRestricted = blocks.any { it.reason != ApkRestrictionReason.START_BLOCKED }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    if (hasStartBlocked) {
                        R.string.apk_launch_blocked_dialog_title
                    } else {
                        R.string.apk_restricted_dialog_title
                    },
                ),
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.sm)) {
                if (hasStartBlocked) {
                    Text(
                        text = stringResource(R.string.apk_launch_blocked_message),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        text = stringResource(
                            R.string.apk_launch_blocked_hint,
                            stringResource(apkLaunchHintRes()),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (hasRestricted) {
                    Text(
                        text = stringResource(R.string.apk_restricted_message),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                blocks.forEach { block ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = block.label,
                                style = MaterialTheme.typography.bodyLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (block.reason != ApkRestrictionReason.START_BLOCKED) {
                                Text(
                                    text = stringResource(apkRestrictionReasonRes(block.reason)),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        if (block.reason == ApkRestrictionReason.START_BLOCKED) {
                            TextButton(
                                onClick = {
                                    PluginLaunchSettings.open(context, block.packageName)
                                },
                            ) {
                                Text(stringResource(R.string.apk_launch_blocked_open))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onRetry()
                    onDismiss()
                },
            ) {
                Text(stringResource(R.string.apk_launch_blocked_retry))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.apk_launch_blocked_close))
            }
        },
    )
}

@StringRes
private fun apkRestrictionReasonRes(reason: ApkRestrictionReason): Int = when (reason) {
    ApkRestrictionReason.METADATA_INVALID -> R.string.apk_restricted_reason_metadata
    ApkRestrictionReason.ASSETS_UNREADABLE -> R.string.apk_restricted_reason_assets
    ApkRestrictionReason.START_BLOCKED -> R.string.apk_launch_blocked_card_message
}

@StringRes
private fun apkLaunchHintRes(): Int {
    val manufacturer = Build.MANUFACTURER.lowercase()
    val brand = Build.BRAND.lowercase()
    return when {
        "vivo" in manufacturer || "vivo" in brand || "iqoo" in brand ->
            R.string.apk_launch_hint_vivo

        "xiaomi" in manufacturer || "redmi" in brand ->
            R.string.apk_launch_hint_xiaomi

        "huawei" in manufacturer || "honor" in manufacturer || "honor" in brand ->
            R.string.apk_launch_hint_huawei

        "oppo" in manufacturer || "oneplus" in manufacturer || "realme" in manufacturer ->
            R.string.apk_launch_hint_oppo

        else -> R.string.apk_launch_hint_other
    }
}

@Composable
private fun HomeHero(
    enabledCount: Int,
    otherCount: Int,
) {
    val reduceMotion = LocalReduceMotion.current
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { visible = true }
    val floatTransition = rememberInfiniteTransition(label = "hero-float")
    val floatValue by floatTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 6_000, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "hero-float-value",
    )
    val subtitle = when {
        enabledCount == 0 -> stringResource(R.string.home_header_subtitle_empty)
        otherCount > 0 -> stringResource(
            R.string.home_header_subtitle_with_more,
            enabledCount,
            otherCount,
        )

        else -> stringResource(R.string.home_header_subtitle_enabled, enabledCount)
    }

    AnimatedVisibility(
        visible = visible || reduceMotion,
        enter = if (reduceMotion) {
            fadeIn(tween(0))
        } else {
            fadeIn(tween(LifeHubMotion.long)) +
                slideInVertically(tween(LifeHubMotion.long)) { it / 8 } +
                scaleIn(tween(LifeHubMotion.long), initialScale = 0.96f)
        },
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .clip(LifeHubExpressiveShapes.hero)
                .background(
                    Brush.linearGradient(
                        colors = listOf(
                            MaterialTheme.colorScheme.primaryContainer,
                            MaterialTheme.colorScheme.secondaryContainer,
                            MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.92f),
                        ),
                    ),
                ),
        ) {
            val showArt = maxWidth >= 520.dp
            Row(
                modifier = Modifier.padding(
                    horizontal = LifeHubSpacing.xl,
                    vertical = LifeHubSpacing.xl,
                ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.sm),
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.55f),
                        contentColor = MaterialTheme.colorScheme.primary,
                        shape = CircleShape,
                    ) {
                        Text(
                            text = "LIFEHUB · MATERIAL YOU",
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                    Text(
                        text = stringResource(R.string.home_header_title),
                        style = MaterialTheme.typography.displayMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.78f),
                    )
                }
                if (showArt) {
                    Box(
                        modifier = Modifier
                            .padding(start = LifeHubSpacing.lg)
                            .size(LifeHubSizes.heroArt)
                            .clip(LifeHubExpressiveShapes.badge)
                            .background(Color(0xFFFBF6E4)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Image(
                            painter = painterResource(R.drawable.illustration_tools),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    translationY = if (reduceMotion) {
                                        0f
                                    } else {
                                        (floatValue - 0.5f) * 10.dp.toPx()
                                    }
                                    rotationZ = if (reduceMotion) {
                                        0f
                                    } else {
                                        (floatValue - 0.5f) * 2f
                                    }
                                },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(
    title: String,
    count: Int,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = LifeHubSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
        )
        Spacer(modifier = Modifier.width(LifeHubSpacing.sm))
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            shape = CircleShape,
        ) {
            Text(
                text = count.toString(),
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            )
        }
        if (trailing != null) {
            Spacer(modifier = Modifier.weight(1f))
            trailing()
        }
    }
}

@Composable
private fun PluginHomeCard(
    descriptor: PluginDescriptor,
    quarantined: Boolean,
    onDetails: () -> Unit,
    onOpen: () -> Unit,
    onQuickCreate: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onReinstall: () -> Unit,
    modifier: Modifier = Modifier,
    pinned: Boolean = false,
    onTogglePin: () -> Unit = {},
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val manifest = descriptor.manifest
    val description = manifest?.description?.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.home_plugin_description_missing)
    val versionLine = manifest?.let {
        stringResource(R.string.plugin_version_publisher, it.version, it.publisher)
    } ?: descriptor.pluginId

    Card(
        modifier = modifier
            .fillMaxWidth()
            // 卡片本身就是主入口：能打开就直接进插件，详情与停用等次要操作收进右上角菜单。
            .clickable(onClick = if (descriptor.isOpenable) onOpen else onDetails),
        shape = LifeHubExpressiveShapes.tool,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.md),
        ) {
            // 顶部：图标徽章撑起视觉重心，状态与次要操作收在右侧。
            Row(verticalAlignment = Alignment.CenterVertically) {
                PluginIconBadge(pluginId = descriptor.pluginId, manifest = manifest)
                Spacer(modifier = Modifier.width(LifeHubSpacing.md))
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.xs),
                ) {
                    Text(
                        text = descriptor.displayName,
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = versionLine,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (descriptor.status == PluginStatus.ENABLED) {
                    Box {
                        IconButton(
                            onClick = { menuExpanded = true },
                            modifier = Modifier.size(LifeHubSizes.touchTarget),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_more_vert),
                                contentDescription = stringResource(
                                    R.string.home_more_actions,
                                    descriptor.displayName,
                                ),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(LifeHubSizes.iconSmall),
                            )
                        }
                        DropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false },
                        ) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        stringResource(
                                            if (pinned) {
                                                R.string.home_action_unpin
                                            } else {
                                                R.string.home_action_pin
                                            },
                                        ),
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    onTogglePin()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.home_action_details)) },
                                onClick = {
                                    menuExpanded = false
                                    onDetails()
                                },
                            )
                            if (descriptor.canToggle) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.home_action_disable)) },
                                    onClick = {
                                        menuExpanded = false
                                        onToggle(false)
                                    },
                                )
                            }
                        }
                    }
                }
            }

            Text(
                text = description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                // 固定两行：同一行里的卡片高度一致，不会因为描述长短参差不齐。
                minLines = 2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            if (quarantined) {
                Text(
                    text = stringResource(R.string.home_quarantined_message),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PluginStatusLabel(descriptor.status)
                if (pinned) {
                    Spacer(modifier = Modifier.width(LifeHubSpacing.sm))
                    Text(
                        text = stringResource(R.string.home_pinned),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                PluginPrimaryAction(
                    descriptor = descriptor,
                    quarantined = quarantined,
                    onOpen = onOpen,
                    onEnable = { onToggle(true) },
                    onReinstall = onReinstall,
                    onDetails = onDetails,
                )
                val quickCreate = manifest?.quickCreate
                if (descriptor.status == PluginStatus.ENABLED && quickCreate != null) {
                    IconButton(
                        onClick = onQuickCreate,
                        modifier = Modifier.size(LifeHubSizes.touchTarget),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_add),
                            contentDescription = quickCreate.label,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(LifeHubSizes.iconSmall),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PluginIconBadge(
    pluginId: String,
    manifest: PluginManifest?,
) {
    val (containerColor, contentColor) = when (manifest?.icon) {
        "ledger" -> MaterialTheme.colorScheme.primaryContainer to
            MaterialTheme.colorScheme.onPrimaryContainer

        "memo" -> MaterialTheme.colorScheme.tertiaryContainer to
            MaterialTheme.colorScheme.onTertiaryContainer

        "travel" -> MaterialTheme.colorScheme.secondaryContainer to
            MaterialTheme.colorScheme.onSecondaryContainer

        "hello" -> MaterialTheme.colorScheme.secondaryContainer to
            MaterialTheme.colorScheme.onSecondaryContainer

        else -> MaterialTheme.colorScheme.surfaceVariant to
            MaterialTheme.colorScheme.onSurfaceVariant
    }

    Box(
        modifier = Modifier
            .size(LifeHubSizes.cardIcon)
            .background(containerColor, LifeHubExpressiveShapes.badge),
        contentAlignment = Alignment.Center,
    ) {
        PluginIcon(
            pluginId = pluginId,
            manifest = manifest,
            tint = contentColor,
            modifier = Modifier.size(28.dp),
        )
    }
}

@Composable
private fun PluginStatusLabel(status: PluginStatus) {
    val (containerColor, contentColor) = when (status) {
        PluginStatus.ENABLED -> MaterialTheme.colorScheme.primaryContainer to
            MaterialTheme.colorScheme.onPrimaryContainer

        PluginStatus.INCOMPATIBLE, PluginStatus.ERROR -> MaterialTheme.colorScheme.errorContainer to
            MaterialTheme.colorScheme.onErrorContainer

        else -> MaterialTheme.colorScheme.surfaceVariant to
            MaterialTheme.colorScheme.onSurfaceVariant
    }
    Box(
        modifier = Modifier
            .background(containerColor, CircleShape)
            .padding(horizontal = LifeHubSpacing.sm, vertical = 2.dp),
    ) {
        Text(
            text = pluginStatusLabel(status),
            style = MaterialTheme.typography.labelMedium,
            color = contentColor,
        )
    }
}

@Composable
private fun PluginPrimaryAction(
    descriptor: PluginDescriptor,
    quarantined: Boolean,
    onOpen: () -> Unit,
    onEnable: () -> Unit,
    onReinstall: () -> Unit,
    onDetails: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressScale = rememberPressScale(interactionSource)
    val buttonModifier = Modifier
        .height(LifeHubSizes.buttonCompact)
        .graphicsLayer {
            scaleX = pressScale
            scaleY = pressScale
        }
    when {
        descriptor.isOpenable -> FilledTonalButton(
            onClick = onOpen,
            modifier = buttonModifier,
            interactionSource = interactionSource,
            contentPadding = PaddingValues(horizontal = LifeHubSpacing.lg),
        ) {
            Text(stringResource(R.string.home_action_open))
        }

        descriptor.status == PluginStatus.UNINSTALLED -> FilledTonalButton(
            onClick = onReinstall,
            modifier = buttonModifier,
            interactionSource = interactionSource,
            contentPadding = PaddingValues(horizontal = LifeHubSpacing.lg),
        ) {
            Text(stringResource(R.string.home_action_reinstall))
        }

        descriptor.canToggle && descriptor.status != PluginStatus.ENABLED -> LifeHubPrimaryButton(
            onClick = onEnable,
            modifier = buttonModifier,
            interactionSource = interactionSource,
            contentPadding = PaddingValues(horizontal = LifeHubSpacing.lg),
        ) {
            Text(
                stringResource(
                    if (quarantined) {
                        R.string.home_action_reenable
                    } else {
                        R.string.home_action_enable
                    },
                ),
            )
        }

        else -> FilledTonalButton(
            onClick = onDetails,
            modifier = buttonModifier,
            interactionSource = interactionSource,
            contentPadding = PaddingValues(horizontal = LifeHubSpacing.lg),
        ) {
            Text(stringResource(R.string.home_action_resolve))
        }
    }
}

@Composable
private fun EmptyHomeCard(
    title: String,
    message: String,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = LifeHubExpressiveShapes.tool,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = LifeHubElevation.card),
    ) {
        Row(
            modifier = Modifier.padding(LifeHubSpacing.lg),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(LifeHubExpressiveShapes.badge)
                    .background(Color(0xFFFBF6E4)),
            ) {
                Image(
                    painter = painterResource(R.drawable.illustration_empty),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Spacer(modifier = Modifier.width(LifeHubSpacing.md))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.xs),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun EnabledEmptyCard() {
    EmptyHomeCard(
        title = stringResource(R.string.home_empty_enabled_title),
        message = stringResource(R.string.home_empty_enabled_message),
    )
}

@Composable
private fun EmptyPluginsCard() {
    EmptyHomeCard(
        title = stringResource(R.string.home_empty_title),
        message = stringResource(R.string.home_empty_message),
    )
}

@Composable
private fun LoadingContent(modifier: Modifier = Modifier) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.md),
        ) {
            CircularProgressIndicator()
            Text(
                text = stringResource(R.string.home_loading),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun FailedContent(message: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(LifeHubSpacing.xl),
        verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.sm),
    ) {
        Text(
            text = stringResource(R.string.home_failed_title),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.error,
        )
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        VersionFooter()
    }
}

@Composable
private fun VersionFooter() {
    Text(
        text = stringResource(
            R.string.home_version_label,
            BuildConfig.VERSION_NAME,
            PluginApiVersion.current,
        ),
        modifier = Modifier.padding(top = LifeHubSpacing.md),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

internal data class HomePluginGroups(
    val enabled: List<PluginDescriptor>,
    val attention: List<PluginDescriptor>,
    val available: List<PluginDescriptor>,
)

internal fun groupPluginsForHome(plugins: List<PluginDescriptor>): HomePluginGroups {
    return HomePluginGroups(
        enabled = plugins.filter { it.status == PluginStatus.ENABLED },
        attention = plugins.filter {
            it.status == PluginStatus.INCOMPATIBLE ||
                it.status == PluginStatus.ERROR ||
                it.status == PluginStatus.NOT_INSTALLED
        },
        available = plugins.filter {
            it.status == PluginStatus.INSTALLED ||
                it.status == PluginStatus.DISABLED ||
                it.status == PluginStatus.UNINSTALLED
        },
    )
}

/** 置顶插件排在最前；使用稳定排序保留原有相对顺序。 */
internal fun sortPinnedPlugins(
    plugins: List<PluginDescriptor>,
    pinnedIds: Set<String>,
): List<PluginDescriptor> =
    plugins.sortedWith(compareByDescending { it.pluginId in pinnedIds })

/** 最近使用模式下，置顶仍优先，其余按最近打开顺序排列。 */
internal fun sortHomePlugins(
    plugins: List<PluginDescriptor>,
    pinnedIds: Set<String>,
    recentPluginIds: List<String>,
    recentFirst: Boolean,
): List<PluginDescriptor> {
    if (!recentFirst) return sortPinnedPlugins(plugins, pinnedIds)
    val recentOrder = recentPluginIds.withIndex().associate { it.value to it.index }
    return plugins.sortedWith(
        compareByDescending<PluginDescriptor> { it.pluginId in pinnedIds }
            .thenBy { recentOrder[it.pluginId] ?: Int.MAX_VALUE },
    )
}

private fun previewDescriptor(
    pluginId: String,
    name: String,
    description: String,
    icon: String,
    status: PluginStatus,
): PluginDescriptor {
    val manifest = PluginManifest(
        pluginId = pluginId,
        name = name,
        version = "1.0.0",
        description = description,
        publisher = "LifeHub",
        icon = icon,
        minHostVersion = 1,
        pluginSdkVersion = 1,
        entryPage = "home",
        pages = listOf(PluginPage("home", "示例首页", "pages/home.json")),
    )
    return PluginDescriptor(
        pluginId = pluginId,
        displayName = manifest.name,
        manifest = manifest,
        status = status,
    )
}

@Preview(showBackground = true, heightDp = 900)
@Composable
private fun HomeScreenPreview() {
    LifeHubTheme {
        HomeScreen(
            state = PluginRegistryState.Ready(
                listOf(
                    previewDescriptor(
                        pluginId = "com.lifehub.plugin.ledger",
                        name = "记账",
                        description = "记录每天的收入与支出，按日、月、年查看统计。",
                        icon = "ledger",
                        status = PluginStatus.ENABLED,
                    ),
                    previewDescriptor(
                        pluginId = "com.lifehub.plugin.memo",
                        name = "任务清单",
                        description = "管理任务截止日期与优先级，自动计算紧急程度。",
                        icon = "memo",
                        status = PluginStatus.DISABLED,
                    ),
                    previewDescriptor(
                        pluginId = "com.lifehub.plugin.hello",
                        name = "示例插件",
                        description = "用于演示声明式页面能力的示例插件。",
                        icon = "hello",
                        status = PluginStatus.INCOMPATIBLE,
                    ),
                ),
            ),
            quarantinedIds = emptySet(),
            onPluginClick = {},
            onPluginOpen = {},
            onPluginQuickCreate = { _, _ -> },
            onPluginWidgetOpen = { _, _, _ -> },
            loadWidgetData = { _, _, _ -> PluginDataResult() },
            onPluginToggle = { _, _ -> },
            onPluginReinstall = {},
            onOpenSearch = {},
        )
    }
}
