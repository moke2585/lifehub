package com.lifehub.pluginapi

import kotlinx.serialization.Serializable

/**
 * 插件 action 的调用契约。宿主只把经过 schema 校验的动作转成请求，
 * 能力与权限复核在后续数据/运行时阶段接入。
 */
@Serializable
data class PluginActionRequest(
    val pluginId: String,
    val pageId: String,
    val actionId: String,
    val params: Map<String, String> = emptyMap(),
)

@Serializable
sealed interface PluginActionResult {
    @Serializable
    data object Success : PluginActionResult

    @Serializable
    data class ShowMessage(val message: String) : PluginActionResult

    @Serializable
    data class Navigate(
        val pageId: String,
        val params: Map<String, String> = emptyMap(),
    ) : PluginActionResult

    @Serializable
    data class Refresh(
        val message: String? = null,
        /** 可选的撤销动作文案，例如“撤销”。 */
        val undoLabel: String? = null,
        /** 用户点击撤销时执行的动作。 */
        val undoAction: PluginAction? = null,
        /** 刷新后需要清空的输入框 id，例如快速添加成功后清空输入。 */
        val clearInputIds: List<String> = emptyList(),
        /** v2：只刷新这些数据源；为空表示刷新当前页面的全部数据源。 */
        val sourceIds: List<String> = emptyList(),
        /** v2：为 true 时把重新加载的条目追加到现有列表之后，用于“加载更多”。 */
        val append: Boolean = false,
    ) : PluginActionResult

    @Serializable
    data class Failure(val message: String) : PluginActionResult

    /**
     * 插件生成一张图片，由宿主保存到系统相册。
     * 插件只负责像素与文件名，不直接接触 Android 存储 API。
     */
    @Serializable
    data class ExportImage(
        val fileName: String,
        val pngBytes: ByteArray,
    ) : PluginActionResult

    /**
     * 插件请求宿主打开内置扫码页。
     *
     * 宿主校验 `device.scan` 能力授权后展示相机取景与扫码界面；扫到二维码文本时，
     * 宿主自动以 `actionId = [onResultActionId]` 再调用插件一次，并把文本写入
     * `params[PluginQrScanContract.PARAM_PAYLOAD]`；用户取消则不回调。
     */
    @Serializable
    data class RequestQrScan(
        val onResultActionId: String,
        val title: String = "",
        val hint: String = "",
    ) : PluginActionResult
}

/** 扫码回调约定：宿主把二维码文本放进该参数再回调插件的后续动作。 */
object PluginQrScanContract {
    const val PARAM_PAYLOAD: String = "qr_payload"
    const val MAX_TITLE_LENGTH: Int = 40
    const val MAX_HINT_LENGTH: Int = 80
}

/**
 * action 执行上下文。只有用户已授权 `storage.private` 时 [storage] 才非空；
 * [assetReader] 与数据源相同，只读插件包内资产。
 */
data class PluginActionContext(
    val request: PluginActionRequest,
    val storage: PluginStorage? = null,
    val assetReader: ((String) -> String?)? = null,
)

fun interface PluginActionHandler {
    fun handle(context: PluginActionContext): PluginActionResult
}

/**
 * 宿主内部的刷新请求：渲染器把 action 返回的 [PluginActionResult.Refresh] 转成它交给页面骨架。
 *
 * 不参与序列化，只在宿主进程内传递。
 */
data class PluginRefreshRequest(
    /** 为空表示刷新当前页面的全部数据源。 */
    val sourceIds: List<String> = emptyList(),
    /** 为 true 时追加条目而不是替换。 */
    val append: Boolean = false,
) {
    companion object {
        val ALL: PluginRefreshRequest = PluginRefreshRequest()
    }
}
