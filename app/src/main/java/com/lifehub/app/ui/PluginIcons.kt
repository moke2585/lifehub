package com.lifehub.app.ui

import androidx.compose.foundation.Image
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import com.lifehub.app.R
import com.lifehub.app.plugin.art.LocalPluginArtRepository
import com.lifehub.pluginapi.PluginManifest

fun pluginIconRes(icon: String?): Int = when (icon) {
    "ledger" -> R.drawable.ic_plugin_ledger
    "memo" -> R.drawable.ic_plugin_memo
    "travel" -> R.drawable.ic_plugin_travel
    "lunasprout" -> R.drawable.ic_plugin_lunasprout
    "hello" -> R.drawable.ic_plugin_hello
    else -> R.drawable.ic_plugin_default
}

/**
 * 插件图标：优先显示 manifest 声明的彩色美术图（不染色）；
 * 未声明、加载中或加载失败时回退到内置单色图标并沿用 [tint]。
 */
@Composable
fun PluginIcon(
    pluginId: String,
    manifest: PluginManifest?,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    tint: Color = LocalContentColor.current,
) {
    val bitmap = rememberPluginArtIcon(pluginId, manifest)
    if (bitmap != null) {
        Image(
            bitmap = bitmap,
            contentDescription = contentDescription,
            contentScale = ContentScale.Fit,
            modifier = modifier,
        )
    } else {
        Icon(
            painter = painterResource(pluginIconRes(manifest?.icon)),
            contentDescription = contentDescription,
            tint = tint,
            modifier = modifier,
        )
    }
}

/** 异步加载插件图标位图；无仓库、无声明或失败时返回 null。 */
@Composable
internal fun rememberPluginArtIcon(
    pluginId: String,
    manifest: PluginManifest?,
): ImageBitmap? {
    val repository = LocalPluginArtRepository.current ?: return null
    val art = manifest?.art ?: return null
    val iconAsset = art.iconAsset?.takeIf { it.isNotBlank() } ?: return null
    val version = manifest.version
    return produceState<ImageBitmap?>(
        initialValue = null,
        pluginId,
        version,
        iconAsset,
    ) {
        value = repository.loadIcon(pluginId, version, art)
    }.value
}

/** 异步加载页面顶部背景位图（按深浅色选择，失败回退另一模式）；不可用时返回 null。 */
@Composable
internal fun rememberPluginHeaderArt(
    pluginId: String,
    manifest: PluginManifest?,
    dark: Boolean,
): ImageBitmap? {
    val repository = LocalPluginArtRepository.current ?: return null
    val art = manifest?.art ?: return null
    val hasHeader = !art.headerBgLight.isNullOrBlank() || !art.headerBgDark.isNullOrBlank()
    if (!hasHeader) return null
    val version = manifest.version
    return produceState<ImageBitmap?>(
        initialValue = null,
        pluginId,
        version,
        art,
        dark,
    ) {
        value = repository.loadHeader(pluginId, version, art, dark)
    }.value
}
