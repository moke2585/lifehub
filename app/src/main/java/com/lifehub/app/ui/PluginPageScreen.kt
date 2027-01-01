package com.lifehub.app.ui

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.core.view.WindowCompat
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import com.lifehub.app.LifeHubApplication
import com.lifehub.app.R
import com.lifehub.app.capability.CapabilityDecision
import com.lifehub.app.host.HostQrScanActivity
import com.lifehub.app.plugin.QrScanOutcome
import com.lifehub.app.plugin.runActionWithQrScan
import com.lifehub.app.render.LocalImmersiveSurface
import com.lifehub.app.render.PluginPageRenderer
import com.lifehub.app.ui.theme.LifeHubContentWidth
import com.lifehub.app.ui.theme.LifeHubSpacing
import com.lifehub.app.ui.theme.shimmer
import com.lifehub.pluginapi.PluginAction
import com.lifehub.pluginapi.PluginActionRequest
import com.lifehub.pluginapi.PluginActionResult
import com.lifehub.pluginapi.PluginApkProtocol
import com.lifehub.pluginapi.PluginCapabilities
import com.lifehub.pluginapi.PluginQrScanContract
import com.lifehub.pluginapi.PluginConfirmDialog
import com.lifehub.pluginapi.PluginDataResult
import com.lifehub.pluginapi.PluginDescriptor
import com.lifehub.pluginapi.PluginManifest
import com.lifehub.pluginapi.PluginNode
import com.lifehub.pluginapi.PluginPageDocument
import com.lifehub.pluginapi.PluginPageFields
import com.lifehub.pluginapi.PluginRefreshRequest
import com.lifehub.pluginapi.PluginTopBarAction
import com.lifehub.pluginapi.PluginTopBarIcons
import com.lifehub.pluginapi.dataSourceIds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PluginPageScreen(
    plugin: PluginDescriptor,
    document: PluginPageDocument,
    initialParams: Map<String, String>,
    onBack: () -> Unit,
    onAction: suspend (PluginActionRequest) -> PluginActionResult,
    onNavigate: (String, Map<String, String>) -> Unit,
    /** sourceId + offset；offset 由「加载更多」场景传入。 */
    loadData: suspend (String, Int) -> PluginDataResult,
    modifier: Modifier = Modifier,
    scrollState: ScrollState = rememberScrollState(),
    initialPageData: Map<String, PluginDataResult> = emptyMap(),
    onPageDataChange: (Map<String, PluginDataResult>) -> Unit = {},
    /** 为 null 时按窗口宽度自动判断；分栏宿主里由外部指定，避免在窄栏内再次拆栏。 */
    wideLayout: Boolean? = null,
    showBackButton: Boolean = true,
    /** 宿主写操作后递增的版本号；变化时重新加载本页数据源。 */
    dataRevision: Int = 0,
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val exportContext = LocalContext.current
    var snackbarJob by remember { mutableStateOf<Job?>(null) }

    // 连续操作时只保留最新提示，避免每条提示按固定时长排队。
    fun showLatestMessage(
        message: String,
        actionLabel: String? = null,
        onAction: (() -> Unit)? = null,
    ) {
        snackbarHostState.currentSnackbarData?.dismiss()
        snackbarJob?.cancel()
        snackbarJob = scope.launch {
            val result = snackbarHostState.showSnackbar(
                message = message,
                actionLabel = actionLabel,
                withDismissAction = actionLabel != null,
                duration = if (actionLabel != null) {
                    SnackbarDuration.Long
                } else {
                    SnackbarDuration.Short
                },
            )
            if (result == SnackbarResult.ActionPerformed) {
                onAction?.invoke()
            }
        }
    }
    val appContext = exportContext.applicationContext as? LifeHubApplication
    val scanCapabilityDenied = stringResource(R.string.scan_qr_permission_denied)
    var pendingScanResult by remember { mutableStateOf<CompletableDeferred<QrScanOutcome>?>(null) }
    val qrScanLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val pending = pendingScanResult
        pendingScanResult = null
        if (pending == null || pending.isCompleted) return@rememberLauncherForActivityResult
        val data = result.data
        val payload = data?.getStringExtra(HostQrScanActivity.EXTRA_PAYLOAD).orEmpty()
        if (result.resultCode == Activity.RESULT_OK && payload.isNotBlank()) {
            pending.complete(QrScanOutcome(payload = payload))
        } else {
            pending.complete(QrScanOutcome(error = data?.getStringExtra(HostQrScanActivity.EXTRA_ERROR)))
        }
    }

    suspend fun requestQrScan(request: PluginActionResult.RequestQrScan): QrScanOutcome {
        val declared = plugin.manifest?.capabilities?.any {
            it.id == PluginCapabilities.DEVICE_SCAN
        } == true
        val granted = appContext?.capabilityBroker?.authorize(
            plugin.pluginId,
            PluginCapabilities.DEVICE_SCAN,
        ) == CapabilityDecision.Granted
        if (!declared || !granted) return QrScanOutcome(error = scanCapabilityDenied)
        val deferred = CompletableDeferred<QrScanOutcome>()
        pendingScanResult = deferred
        val intent = Intent(exportContext, HostQrScanActivity::class.java).apply {
            putExtra(
                HostQrScanActivity.EXTRA_TITLE,
                request.title.take(PluginQrScanContract.MAX_TITLE_LENGTH),
            )
            putExtra(
                HostQrScanActivity.EXTRA_HINT,
                request.hint.take(PluginQrScanContract.MAX_HINT_LENGTH),
            )
        }
        return try {
            withContext(Dispatchers.Main.immediate) { qrScanLauncher.launch(intent) }
            deferred.await()
        } catch (error: Exception) {
            pendingScanResult = null
            QrScanOutcome(error = error.message ?: scanCapabilityDenied)
        }
    }

    /** 执行插件动作，并在需要时插入宿主扫码页；扫码成功后自动回调插件后续动作。 */
    suspend fun runPluginAction(request: PluginActionRequest): PluginActionResult =
        runActionWithQrScan(
            initial = request,
            onAction = onAction,
            requestQrScan = ::requestQrScan,
        )

    val loadFailedTitle = stringResource(R.string.renderer_load_failed)
    val sources = remember(document) { document.dataSourceIds() }
    var refreshToken by remember { mutableIntStateOf(0) }
    var refreshRequest by remember { mutableStateOf(PluginRefreshRequest.ALL) }
    var handledRefreshToken by remember { mutableIntStateOf(0) }
    var handledDataRevision by remember { mutableIntStateOf(dataRevision) }
    var pageData by remember(document.pageId, initialParams) {
        mutableStateOf(initialPageData)
    }
    var slowLoad by remember(document.pageId, initialParams) { mutableStateOf(false) }
    var pendingTopBarAction by remember { mutableStateOf<PluginTopBarAction?>(null) }

    fun requestRefresh(request: PluginRefreshRequest) {
        refreshRequest = request
        refreshToken += 1
    }

    fun runTopBarAction(topAction: PluginTopBarAction) {
        val action = topAction.action
        val params = initialParams + action.extraParams()
        when (action) {
            is PluginAction.Navigate -> onNavigate(action.pageId, params)
            is PluginAction.Host -> scope.launch {
                when (
                    val result = runPluginAction(
                        PluginActionRequest(
                            pluginId = plugin.pluginId,
                            pageId = document.pageId,
                            actionId = action.actionId,
                            params = params,
                        ),
                    )
                ) {
                    is PluginActionResult.Navigate -> onNavigate(result.pageId, result.params)
                    is PluginActionResult.Refresh -> {
                        requestRefresh(
                            PluginRefreshRequest(
                                sourceIds = result.sourceIds,
                                append = result.append,
                            ),
                        )
                        result.message?.let { showLatestMessage(it) }
                    }

                    is PluginActionResult.Failure -> showLatestMessage(result.message)
                    is PluginActionResult.ShowMessage -> showLatestMessage(result.message)
                    is PluginActionResult.ExportImage -> {
                        val saved = saveExportImage(
                            exportContext,
                            result.fileName,
                            result.pngBytes,
                        )
                        showLatestMessage(saved?.let { "已保存到相册：$it" } ?: "导出失败，请稍后重试")
                    }
                    is PluginActionResult.RequestQrScan -> Unit

                    PluginActionResult.Success -> Unit
                }
            }
        }
    }

    LaunchedEffect(document.pageId, initialParams, refreshToken, dataRevision) {
        slowLoad = false
        val localRefreshChanged = refreshToken != handledRefreshToken
        val dataRevisionChanged = dataRevision != handledDataRevision
        handledRefreshToken = refreshToken
        handledDataRevision = dataRevision
        // 动作显式返回的局部 sourceIds 优先于 dataRevision 触发的整页刷新；
        // 其他挂载页面仍按 dataRevision 整页重载。
        val request = resolvePageRefreshRequest(
            localRefreshChanged = localRefreshChanged,
            localRequest = refreshRequest,
            dataRevisionChanged = dataRevisionChanged,
        )
        val targets = if (request.sourceIds.isEmpty()) {
            sources
        } else {
            request.sourceIds.filter { it in sources }
        }
        // 只有加载超过 400ms 才显示骨架，避免一闪而过。
        val slowTimer = launch {
            delay(400)
            slowLoad = true
        }
        val loaded = targets.associateWith { sourceId ->
            val offset = if (request.append) pageData[sourceId]?.items?.size ?: 0 else 0
            runCatching { loadData(sourceId, offset) }.getOrElse { error ->
                PluginDataResult(
                    emptyTitle = loadFailedTitle,
                    emptyMessage = error.message ?: "",
                    isError = true,
                )
            }
        }
        slowTimer.cancel()
        pageData = when {
            request.append -> pageData + loaded.mapValues { (id, fresh) ->
                val previous = pageData[id]
                if (previous == null) fresh else fresh.copy(
                    items = (previous.items + fresh.items).distinctBy { it.id },
                )
            }

            request.sourceIds.isEmpty() -> loaded
            else -> pageData + loaded
        }
        onPageDataChange(pageData)
        if (request.append) {
            loaded.values.firstOrNull { it.isError }?.let { error ->
                showLatestMessage(
                    error.emptyMessage.ifBlank { "加载更多失败，请稍后重试" },
                )
            }
        }
    }

    // 顶栏高度固定，标题下的插件名会被裁切，此时只保留页面标题。
    val fontScale = LocalDensity.current.fontScale
    val windowWidthDp = with(LocalDensity.current) {
        LocalWindowInfo.current.containerSize.width.toDp()
    }
    val isWideLayout = wideLayout ?: (windowWidthDp >= 840.dp)
    // 主创建动作提升为 FAB：平板上顶栏图标离内容太远，拇指与手写笔都更难触达。
    val fabAction = remember(document) {
        document.topBarActions.firstOrNull { it.icon == PluginTopBarIcons.ADD }
    }
    // 单列页面限制 720dp 保证阅读宽度；双列页面需要更宽，避免内部 38/62 分栏被挤窄。
    // 只有「纯表单页」才收窄到 560dp；图表页、地图页仍然可以使用整幅宽度。
    val contentMaxWidth = when {
        document.hasInput() && !document.hasRecordList() -> LifeHubContentWidth.maxForm
        isWideLayout -> LifeHubContentWidth.maxHome
        else -> LifeHubContentWidth.maxContent
    }
    val isSingleWebStage = document.nodes.size == 1 &&
        (document.nodes.first() as? com.lifehub.pluginapi.PluginNode.WebStage)?.fullScreen == true
    val isImmersive = document.immersive || isSingleWebStage
    val adjustImmersiveChrome = LocalImmersiveChrome.current
    val hostView = LocalView.current
    DisposableEffect(isImmersive) {
        if (!isImmersive) {
            onDispose { }
        } else {
            adjustImmersiveChrome(1)
            val window = (hostView.context as? Activity)?.window
            val controller = window?.let { WindowCompat.getInsetsController(it, hostView) }
            val prevLightStatus = controller?.isAppearanceLightStatusBars
            controller?.isAppearanceLightStatusBars = false
            onDispose {
                adjustImmersiveChrome(-1)
                if (prevLightStatus != null) {
                    controller.isAppearanceLightStatusBars = prevLightStatus
                }
            }
        }
    }

    if (isImmersive) {
        val artRepo = com.lifehub.app.plugin.art.LocalPluginArtRepository.current
        val pluginVersion = plugin.manifest?.version.orEmpty()
        val immersiveBgAsset = document.backgroundAsset
        var immersiveBgBitmap by remember(plugin.pluginId, pluginVersion, immersiveBgAsset) {
            mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null)
        }
        LaunchedEffect(artRepo, plugin.pluginId, pluginVersion, immersiveBgAsset) {
            immersiveBgBitmap = if (artRepo != null && !immersiveBgAsset.isNullOrBlank()) {
                artRepo.loadMotionBackground(plugin.pluginId, pluginVersion, immersiveBgAsset)
            } else {
                null
            }
        }
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(Color(0xFF14100D)),
        ) {
            immersiveBgBitmap?.let { bmp ->
                Image(
                    bitmap = bmp,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (isSingleWebStage) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .imePadding(),
                ) {
                    key(initialParams) {
                        PluginPageRenderer(
                            pluginId = plugin.pluginId,
                            document = document,
                            initialParams = initialParams,
                            onAction = { request -> runPluginAction(request) },
                            onNavigate = onNavigate,
                            onShowMessage = { message, actionLabel, onAction ->
                                showLatestMessage(message, actionLabel, onAction)
                            },
                            pageData = pageData,
                            onRefresh = { request -> requestRefresh(request) },
                            wideLayout = isWideLayout,
                            pluginVersion = pluginVersion,
                            onExportImage = { fileName, bytes ->
                                saveExportImage(exportContext, fileName, bytes)
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .navigationBarsPadding(),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    Column(
                        modifier = Modifier
                            .widthIn(max = contentMaxWidth)
                            .fillMaxSize()
                            .verticalScroll(scrollState)
                            .padding(
                                start = LifeHubSpacing.lg,
                                end = LifeHubSpacing.lg,
                                top = 54.dp,
                                bottom = LifeHubSpacing.lg,
                            ),
                    ) {
                        if (slowLoad && pageData.isEmpty() && sources.isNotEmpty()) {
                            PluginPageSkeleton()
                        } else {
                            MaterialTheme(
                                colorScheme = ImmersiveDarkColorScheme,
                                typography = MaterialTheme.typography,
                                shapes = MaterialTheme.shapes,
                            ) {
                                CompositionLocalProvider(LocalImmersiveSurface provides true) {
                                    key(initialParams) {
                                        PluginPageRenderer(
                                            pluginId = plugin.pluginId,
                                            document = document,
                                            initialParams = initialParams,
                                            onAction = { request -> runPluginAction(request) },
                                            onNavigate = onNavigate,
                                            onShowMessage = { message, actionLabel, onAction ->
                                                showLatestMessage(message, actionLabel, onAction)
                                            },
                                            pageData = pageData,
                                            onRefresh = { request -> requestRefresh(request) },
                                            wideLayout = isWideLayout,
                                            pluginVersion = pluginVersion,
                                            onExportImage = { fileName, bytes ->
                                                saveExportImage(exportContext, fileName, bytes)
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            // 右上角微信小程序风暗色毛玻璃悬浮胶囊（安全退路 + 顶栏动作，不破坏全屏沉浸感）。
            // 分栏左屏若隐藏返回按钮且无额外顶栏动作，不渲染空胶囊残影。
            val extraActions = document.topBarActions.filter { it !== fabAction }
            if (extraActions.isNotEmpty() || showBackButton) {
            Surface(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(top = 8.dp, end = 10.dp),
                shape = RoundedCornerShape(999.dp),
                color = Color(0xB8181310),
                border = BorderStroke(1.dp, Color(0x52D4A64A)),
                shadowElevation = 4.dp,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                ) {
                    extraActions.forEach { topAction ->
                        val iconRes = topBarIconRes(topAction.icon) ?: return@forEach
                        IconButton(
                            onClick = {
                                if (topAction.action.confirmDialog() != null) {
                                    pendingTopBarAction = topAction
                                } else {
                                    runTopBarAction(topAction)
                                }
                            },
                            modifier = Modifier.size(34.dp),
                        ) {
                            Icon(
                                painter = painterResource(iconRes),
                                contentDescription = topAction.contentDescription,
                                tint = Color(0xFFF3E7CE),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    if (extraActions.isNotEmpty() && showBackButton) {
                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .height(16.dp)
                                .background(Color(0x44D4A64A)),
                        )
                    }
                    if (showBackButton) {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier.size(34.dp),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_arrow_back),
                                contentDescription = stringResource(R.string.error_back),
                                tint = Color(0xFFF3E7CE),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
            }
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding(),
            )
        }
    } else {
    Scaffold(
        modifier = modifier,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        floatingActionButton = {
            fabAction?.let { action ->
                FloatingActionButton(
                    onClick = {
                        if (action.action.confirmDialog() != null) {
                            pendingTopBarAction = action
                        } else {
                            runTopBarAction(action)
                        }
                    },
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_add),
                        contentDescription = action.contentDescription,
                    )
                }
            }
        },
        topBar = {
            LifeHubTopBar(
                title = {
                    Column {
                        Text(
                            text = document.title,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (plugin.displayName != document.title && fontScale <= 1.3f) {
                            Text(
                                text = plugin.displayName,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                },
                navigationIcon = {
                    if (showBackButton) {
                        IconButton(onClick = onBack) {
                            Icon(
                                painter = painterResource(R.drawable.ic_arrow_back),
                                contentDescription = stringResource(R.string.error_back),
                            )
                        }
                    }
                },
                actions = {
                    val nonFabActions = document.topBarActions.filter { it !== fabAction }
                    // 手机窄屏顶栏动作超过 3 个时会把左侧标题挤成单字省略号（如“日…”），
                    // 此时仅保留前 2 个高频直达图标，其余收纳到带文字标签的“更多”菜单中。
                    val collapseOverflow = windowWidthDp < 600.dp && nonFabActions.size > 3
                    val visibleActions = if (collapseOverflow) nonFabActions.take(2) else nonFabActions
                    val overflowActions = if (collapseOverflow) nonFabActions.drop(2) else emptyList()
                    var overflowExpanded by remember(document.pageId) { mutableStateOf(false) }

                    visibleActions.forEach { topAction ->
                        val iconRes = topBarIconRes(topAction.icon) ?: return@forEach
                        IconButton(
                            onClick = {
                                if (topAction.action.confirmDialog() != null) {
                                    pendingTopBarAction = topAction
                                } else {
                                    runTopBarAction(topAction)
                                }
                            },
                        ) {
                            Icon(
                                painter = painterResource(iconRes),
                                contentDescription = topAction.contentDescription,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (overflowActions.isNotEmpty()) {
                        Box {
                            IconButton(onClick = { overflowExpanded = true }) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_more_vert),
                                    contentDescription = "更多功能",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            DropdownMenu(
                                expanded = overflowExpanded,
                                onDismissRequest = { overflowExpanded = false },
                            ) {
                                overflowActions.forEach { topAction ->
                                    val iconRes = topBarIconRes(topAction.icon)
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = topAction.contentDescription.ifBlank { topAction.icon },
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        },
                                        leadingIcon = iconRes?.let { res ->
                                            {
                                                Icon(
                                                    painter = painterResource(res),
                                                    contentDescription = null,
                                                    modifier = Modifier.size(20.dp),
                                                )
                                            }
                                        },
                                        onClick = {
                                            overflowExpanded = false
                                            if (topAction.action.confirmDialog() != null) {
                                                pendingTopBarAction = topAction
                                            } else {
                                                runTopBarAction(topAction)
                                            }
                                        },
                                    )
                                }
                            }
                        }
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
            PluginPageBackdrop(pluginId = plugin.pluginId, manifest = plugin.manifest)
            Column(
                modifier = Modifier
                    .widthIn(max = contentMaxWidth)
                    .fillMaxSize()
                    .verticalScroll(scrollState)
                    .padding(
                        start = LifeHubSpacing.xl,
                        end = LifeHubSpacing.xl,
                        top = LifeHubSpacing.lg,
                        // FAB 会盖住末尾内容，留出足够的安全距离。
                        bottom = if (fabAction != null) 96.dp else LifeHubSpacing.lg,
                    ),
            ) {
                if (slowLoad && pageData.isEmpty() && sources.isNotEmpty()) {
                    PluginPageSkeleton()
                } else {
                    key(initialParams) {
                        PluginPageRenderer(
                        pluginId = plugin.pluginId,
                        document = document,
                        initialParams = initialParams,
                        onAction = { request -> runPluginAction(request) },
                        onNavigate = onNavigate,
                        onShowMessage = { message, actionLabel, onAction ->
                            showLatestMessage(message, actionLabel, onAction)
                        },
                        pageData = pageData,
                        onRefresh = { request -> requestRefresh(request) },
                        wideLayout = isWideLayout,
                        pluginVersion = plugin.manifest?.version.orEmpty(),
                        onExportImage = { fileName, bytes ->
                            saveExportImage(exportContext, fileName, bytes)
                        },
                    )
                }
                }
            }
        }
    }
    }

    val pendingAction = pendingTopBarAction
    val pendingConfirm = pendingAction?.action?.confirmDialog()
    if (pendingAction != null && pendingConfirm != null) {
        AlertDialog(
            onDismissRequest = { pendingTopBarAction = null },
            title = { Text(pendingConfirm.title) },
            text = { Text(pendingConfirm.message) },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingTopBarAction = null
                        runTopBarAction(pendingAction)
                    },
                ) {
                    Text(pendingConfirm.confirmLabel)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingTopBarAction = null }) {
                    Text(pendingConfirm.cancelLabel)
                }
            },
        )
    }
}

@Composable
private fun PluginPageSkeleton() {
    Column(verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.lg)) {
        repeat(3) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(112.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                ),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
            ) {
                Column(
                    modifier = Modifier.padding(LifeHubSpacing.lg),
                    verticalArrangement = Arrangement.spacedBy(LifeHubSpacing.sm),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.3f)
                            .height(12.dp)
                            .shimmer(MaterialTheme.shapes.extraSmall),
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.7f)
                            .height(20.dp)
                            .shimmer(MaterialTheme.shapes.extraSmall),
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.5f)
                            .height(12.dp)
                            .shimmer(MaterialTheme.shapes.extraSmall),
                    )
                }
            }
        }
    }
}

private fun topBarIconRes(icon: String): Int? = when (icon) {
    PluginTopBarIcons.ADD -> R.drawable.ic_add
    PluginTopBarIcons.TRASH -> R.drawable.ic_trash
    PluginTopBarIcons.CHART -> R.drawable.ic_chart
    PluginTopBarIcons.NOTES -> R.drawable.ic_notes
    PluginTopBarIcons.SEARCH -> R.drawable.ic_search
    PluginTopBarIcons.LOANS -> R.drawable.ic_loans
    PluginTopBarIcons.SAVINGS -> R.drawable.ic_savings
    PluginTopBarIcons.SETTINGS -> R.drawable.ic_settings
    else -> null
}

/** 把插件生成的 PNG 写入系统相册；旧系统回退到应用专属图片目录。 */
private suspend fun saveExportImage(context: Context, fileName: String, bytes: ByteArray): String? =
    withContext(Dispatchers.IO) {
        if (bytes.isEmpty() || bytes.size > PluginApkProtocol.MAX_TRANSFER_BYTES) {
            return@withContext null
        }
        val safeName = sanitizeExportFileName(fileName)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, safeName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/LifeHub")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: return@runCatching null
                resolver.openOutputStream(uri)?.use { it.write(bytes) }
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                "相册/Pictures/LifeHub/$safeName"
            } else {
                val directory = File(
                    context.getExternalFilesDir(Environment.DIRECTORY_PICTURES),
                    "LifeHub",
                ).apply { mkdirs() }
                val file = resolveExportFile(directory, safeName) ?: return@runCatching null
                file.writeBytes(bytes)
                file.absolutePath
            }
        }.getOrNull()
    }

/**
 * 清洗插件返回的导出文件名，避免路径分隔符、`..` 与控制字符逃出导出目录。
 *
 * 仅保留 ASCII 字母、数字、中文、`.`、`_`、`-`，压缩连续点号并限长；
 * 限长时先截断主文件名再补回 `.png` 后缀，清洗后为空时回退为带时间戳的默认文件名。
 */
internal fun sanitizeExportFileName(
    raw: String,
    timestamp: Long = System.currentTimeMillis(),
): String {
    val cleaned = buildString {
        raw.forEach { ch ->
            when {
                ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' ||
                    ch in '\u4e00'..'\u9fff' || ch == '.' || ch == '_' || ch == '-' -> append(ch)
            }
        }
    }
        .replace(Regex("\\.{2,}"), ".")
        .trim('.')
    if (cleaned.isEmpty()) return "lifehub-export-$timestamp.png"
    val hasPngSuffix = cleaned.endsWith(PNG_SUFFIX, ignoreCase = true)
    val stem = if (hasPngSuffix) cleaned.dropLast(PNG_SUFFIX.length) else cleaned
    val suffix = if (hasPngSuffix) PNG_SUFFIX else ""
    val truncated = stem.take(MAX_EXPORT_FILE_NAME_LENGTH - suffix.length).trim('.')
    return (truncated + suffix).ifEmpty { "lifehub-export-$timestamp.png" }
}

/** 把文件名解析到导出目录内；用父目录精确相等而不是字符串前缀匹配，避免兄弟目录绕过。 */
internal fun resolveExportFile(directory: File, fileName: String): File? {
    val canonicalDirectory = directory.canonicalFile
    val candidate = File(canonicalDirectory, fileName).canonicalFile
    return candidate.takeIf { it.parentFile == canonicalDirectory }
}

private const val MAX_EXPORT_FILE_NAME_LENGTH = 80
private const val PNG_SUFFIX = ".png"

/**
 * 每个插件一套浅/深氛围图，只铺在页面顶部并向下淡出到表面色。
 *
 * 优先使用 manifest.art 声明的 headerBg；未声明或加载失败时回退内置分支；
 * 正文与说明文字不再直接压在插画上：可读性由表面色保证，插画只承担品牌与分区氛围。
 */
@Composable
private fun PluginPageBackdrop(pluginId: String, manifest: PluginManifest?) {
    val scheme = MaterialTheme.colorScheme
    val dark = scheme.surface.luminance() < 0.5f
    val artBitmap = rememberPluginHeaderArt(pluginId, manifest, dark)
    val fallbackRes = if (artBitmap == null) {
        when {
            pluginId.endsWith(".ledger") ->
                if (dark) R.drawable.plugin_bg_ledger_dark else R.drawable.plugin_bg_ledger_light

            pluginId.endsWith(".memo") ->
                if (dark) R.drawable.plugin_bg_memo_dark else R.drawable.plugin_bg_memo_light

            pluginId.endsWith(".travel") ->
                if (dark) R.drawable.plugin_bg_travel_dark else R.drawable.plugin_bg_travel_light

            else -> null
        }
    } else {
        null
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(scheme.surface),
    ) {
        if (artBitmap != null || fallbackRes != null) {
            if (artBitmap != null) {
                Image(
                    bitmap = artBitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    alpha = if (dark) 0.55f else 0.6f,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(260.dp),
                )
            } else if (fallbackRes != null) {
                Image(
                    painter = painterResource(fallbackRes),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    alpha = if (dark) 0.55f else 0.6f,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(260.dp),
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(260.dp)
                    .background(
                        Brush.verticalGradient(
                            0f to scheme.surface.copy(alpha = if (dark) 0.30f else 0.24f),
                            0.55f to scheme.surface.copy(alpha = if (dark) 0.78f else 0.74f),
                            1f to scheme.surface,
                        ),
                    ),
            )
        }
    }
}

/** 页面是否包含列表型节点；用于区分「列表页」与「表单页」的宽度策略。 */
private fun PluginPageDocument.hasRecordList(): Boolean =
    PluginPageFields.anyNode(nodes) { it is PluginNode.RecordList || it is PluginNode.CardList }

/** 页面是否包含输入框；用于识别需要收窄宽度的纯表单页。 */
private fun PluginPageDocument.hasInput(): Boolean =
    PluginPageFields.anyNode(nodes) { it is PluginNode.Input }

private fun PluginAction.confirmDialog(): PluginConfirmDialog? = when (this) {
    is PluginAction.Host -> confirm
    is PluginAction.Navigate -> confirm
}

private fun PluginAction.extraParams(): Map<String, String> = when (this) {
    is PluginAction.Host -> params
    is PluginAction.Navigate -> params
}

/**
 * 合并页面刷新请求：本页动作通过 `requestRefresh` 发起的刷新优先，
 * 从而保留 `Refresh(sourceIds = ...)` 的局部刷新语义；否则响应 `dataRevision` 整页重载。
 */
internal fun resolvePageRefreshRequest(
    localRefreshChanged: Boolean,
    localRequest: PluginRefreshRequest,
    dataRevisionChanged: Boolean,
): PluginRefreshRequest = when {
    localRefreshChanged -> localRequest
    dataRevisionChanged -> PluginRefreshRequest.ALL
    else -> localRequest
}

/**
 * 深色沉浸式桌面专用毛玻璃色板：
 * 当插件页面声明 `immersive = true` 时自动应用于内部 SDUI 节点（指标栏、按钮、卡片、舞台外框），
 * 避免浅色主题白框浮在深色木桌/绒布背景上产生割裂感。
 */
private val ImmersiveDarkColorScheme = darkColorScheme(
    primary = Color(0xFFE0BA74),
    onPrimary = Color(0xFF231807),
    primaryContainer = Color(0x664A3718),
    onPrimaryContainer = Color(0xFFF6E7C8),
    secondary = Color(0xFFC9BFA9),
    onSecondary = Color(0xFF221D15),
    secondaryContainer = Color(0xB827211B),
    onSecondaryContainer = Color(0xFFF2E7D3),
    tertiary = Color(0xFF8CC9A4),
    onTertiary = Color(0xFF0A2A1A),
    tertiaryContainer = Color(0x661E4431),
    onTertiaryContainer = Color(0xFFD7F2E1),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0x887C1D1B),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF14100D),
    onBackground = Color(0xFFF3E9D8),
    surface = Color(0xCC191512),
    onSurface = Color(0xFFF3E9D8),
    surfaceVariant = Color(0x992D2620),
    onSurfaceVariant = Color(0xFFC4B7A3),
    outline = Color(0x66B8A382),
    outlineVariant = Color(0x44D4A64A),
    surfaceContainerLowest = Color(0xCC110E0B),
    surfaceContainerLow = Color(0xB8181411),
    surfaceContainer = Color(0xC21F1A16),
    surfaceContainerHigh = Color(0xCC28221D),
    surfaceContainerHighest = Color(0xD6322B24),
)
