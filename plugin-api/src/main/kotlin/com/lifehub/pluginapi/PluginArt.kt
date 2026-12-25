package com.lifehub.pluginapi

import kotlinx.serialization.Serializable

/**
 * 插件可选美术资源声明（SDK 1.5.0 起）。
 *
 * 所有路径均为相对插件资产根目录的安全相对路径，且只允许 `.png` / `.webp`。
 * 旧宿主会忽略该字段；旧插件不声明该字段时宿主保持原有内置美术逻辑。
 */
@Serializable
data class PluginArt(
    /** 插件图标；建议 256×256 透明背景 PNG/WebP（上限 512×512）。 */
    val iconAsset: String? = null,
    /** 页面顶部氛围背景图（浅色模式）；上限 1280×640。 */
    val headerBgLight: String? = null,
    /** 页面顶部氛围背景图（深色模式）；缺失时宿主可回退浅色图。 */
    val headerBgDark: String? = null,
) {
    /** 已声明的资产路径（按字段顺序，包含重复项由调用方按去重统计）。 */
    fun assetPaths(): List<String> =
        listOfNotNull(iconAsset, headerBgLight, headerBgDark)
}

/**
 * 美术资源限额与格式约束，宿主包校验、解码预检共用同一套常量。
 */
object PluginArtLimits {
    /** 单个美术文件字节上限：512 KiB。 */
    const val MAX_ASSET_BYTES: Int = 512 * 1024

    /** 一个插件全部美术文件字节上限：1.5 MiB。 */
    const val MAX_TOTAL_BYTES: Int = 1536 * 1024

    /** 资产路径最大长度。 */
    const val MAX_PATH_LENGTH: Int = 120

    const val MAX_ICON_WIDTH: Int = 512
    const val MAX_ICON_HEIGHT: Int = 512
    const val MAX_ICON_PIXELS: Int = MAX_ICON_WIDTH * MAX_ICON_HEIGHT

    const val MAX_HEADER_WIDTH: Int = 1280
    const val MAX_HEADER_HEIGHT: Int = 640
    const val MAX_HEADER_PIXELS: Int = MAX_HEADER_WIDTH * MAX_HEADER_HEIGHT

    const val MAX_BOARD_WIDTH: Int = 1440
    const val MAX_BOARD_HEIGHT: Int = 1440
    const val MAX_BOARD_PIXELS: Int = MAX_BOARD_WIDTH * MAX_BOARD_HEIGHT

    /** 仅允许小写扩展名。 */
    val ALLOWED_EXTENSIONS: List<String> = listOf(".png", ".webp")

    /** 资产路径允许的字符集：ASCII 字母、数字、点、下划线、连字符、斜杠。 */
    private val SAFE_ASSET_PATH_PATTERN = Regex("^[A-Za-z0-9._/-]+$")

    fun hasAllowedExtension(path: String): Boolean =
        ALLOWED_EXTENSIONS.any { path.endsWith(it) }

    /** 路径字符集校验（不含穿越校验，穿越由 [PluginPathRules.isSafeRelativePath] 负责）。 */
    fun hasSafePathCharacters(path: String): Boolean =
        path.length <= MAX_PATH_LENGTH && SAFE_ASSET_PATH_PATTERN.matches(path)

    /** 资产类型，用于解码阶段选择宽高/像素上限。 */
    enum class Kind {
        ICON,
        HEADER,
        BOARD,
    }

    fun maxWidth(kind: Kind): Int = when (kind) {
        Kind.ICON -> MAX_ICON_WIDTH
        Kind.HEADER -> MAX_HEADER_WIDTH
        Kind.BOARD -> MAX_BOARD_WIDTH
    }

    fun maxHeight(kind: Kind): Int = when (kind) {
        Kind.ICON -> MAX_ICON_HEIGHT
        Kind.HEADER -> MAX_HEADER_HEIGHT
        Kind.BOARD -> MAX_BOARD_HEIGHT
    }

    fun maxPixels(kind: Kind): Int = when (kind) {
        Kind.ICON -> MAX_ICON_PIXELS
        Kind.HEADER -> MAX_HEADER_PIXELS
        Kind.BOARD -> MAX_BOARD_PIXELS
    }

    /** 宽高与像素均不超限（宽高需为正数）。 */
    fun withinBounds(kind: Kind, width: Int, height: Int): Boolean {
        if (width <= 0 || height <= 0) return false
        if (width > maxWidth(kind) || height > maxHeight(kind)) return false
        val pixels = width.toLong() * height.toLong()
        return pixels <= maxPixels(kind)
    }
}
