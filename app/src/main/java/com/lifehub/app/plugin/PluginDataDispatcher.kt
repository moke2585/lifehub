package com.lifehub.app.plugin

import com.lifehub.app.capability.CapabilityDecision
import com.lifehub.app.capability.PluginCapabilityBroker
import com.lifehub.app.data.PluginStorageFactory
import com.lifehub.pluginapi.PluginCapabilities
import com.lifehub.pluginapi.PluginDataItem
import com.lifehub.pluginapi.PluginDataResult
import com.lifehub.pluginapi.PluginDataValidator
import com.lifehub.pluginapi.PluginPageDataContext
import com.lifehub.pluginapi.PluginPageDataHandler
import com.lifehub.pluginapi.PluginPageDataRequest
import com.lifehub.pluginapi.PluginSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 动态数据源分发：与 action 一样经过能力代理和存储隔离，输出再经过限额校验。
 */
class PluginDataDispatcher(
    private val handlers: Map<String, PluginPageDataHandler>,
    private val capabilities: PluginCapabilityBroker,
    private val storages: PluginStorageFactory,
    private val health: PluginHealthMonitor? = null,
    private val assetReader: ((pluginId: String, path: String) -> String?)? = null,
    private val external: ((PluginPageDataRequest) -> PluginDataResult?)? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    suspend fun load(request: PluginPageDataRequest): PluginDataResult = withContext(ioDispatcher) {
        runCatching {
            when (val decision = capabilities.authorize(request.pluginId, PluginCapabilities.UI_ACTION)) {
                is CapabilityDecision.Denied -> return@withContext PluginDataResult(
                    emptyTitle = "无法加载",
                    emptyMessage = decision.reason,
                    isError = true,
                )

                CapabilityDecision.Granted -> Unit
            }

            val descriptor = capabilities.descriptor(request.pluginId)
            // APK 插件拥有独立进程与数据库，必须走 provider，不能回落到同 ID 的内置 handler。
            if (descriptor?.source == PluginSource.EXTERNAL_APK) {
                val result = external?.invoke(request)
                    ?: PluginDataResult(
                        emptyTitle = "无法加载",
                        emptyMessage = "插件 APK 未安装：${request.pluginId}",
                        isError = true,
                    )
                return@withContext validate(result).also {
                    health?.recordSuccess(request.pluginId)
                }
            }

            val handler = handlers[sourceKey(request.pluginId, request.sourceId)]
            if (handler == null) {
                return@withContext PluginDataResult(
                    emptyTitle = "无法加载",
                    emptyMessage = "未注册的数据源：${request.sourceId}",
                    isError = true,
                )
            }

            val schemaVersion = descriptor
                ?.manifest
                ?.dataSchemaVersion
                ?: 1
            val storage = when (
                capabilities.authorize(request.pluginId, PluginCapabilities.PRIVATE_STORAGE)
            ) {
                CapabilityDecision.Granted ->
                    storages.forPlugin(request.pluginId, schemaVersion)

                is CapabilityDecision.Denied -> null
            }

            validate(
                handler.load(
                    PluginPageDataContext(
                        request = request,
                        storage = storage,
                        assetReader = assetReader?.let { reader ->
                            { path -> reader(request.pluginId, path) }
                        },
                    ),
                ),
            ).also { health?.recordSuccess(request.pluginId) }
        }.getOrElse { error ->
            if (error is CancellationException) throw error
            health?.recordFailure(request.pluginId)
            PluginDataResult(
                emptyTitle = "无法加载",
                emptyMessage = error.message ?: "未知错误",
                isError = true,
            )
        }
    }

    private fun validate(result: PluginDataResult): PluginDataResult =
        PluginDataValidator.validate(result)

    companion object {
        fun sourceKey(pluginId: String, sourceId: String): String = "$pluginId/$sourceId"
    }
}

/** v2 卡片展示字段校验；独立出来便于边界测试。 */
internal fun validatePluginDataItemPresentation(item: PluginDataItem) =
    PluginDataValidator.validateItemPresentation(item)

/** 数据源回填输入值的限额校验；独立出来便于边界测试。 */
internal fun validatePluginDataFieldValues(fieldValues: Map<String, String>) =
    PluginDataValidator.validateFieldValues(fieldValues)

/** webStage 专用大容量载荷限额校验；独立出来便于边界测试。 */
internal fun validatePluginDataWebPayload(webPayload: String?) =
    PluginDataValidator.validateWebPayload(webPayload)
