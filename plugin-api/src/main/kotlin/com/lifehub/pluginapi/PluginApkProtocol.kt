package com.lifehub.pluginapi

import kotlinx.serialization.json.Json

/**
 * APK 插件 provider 契约。
 *
 * 插件 APK 暴露一个 `ContentProvider`，在 manifest 中声明
 * [ACTION_DISCOVER] 的 intent-filter；宿主通过
 * `PackageManager.queryIntentContentProviders` 发现后，用
 * `ContentResolver.call` 调用下列方法。所有请求/响应都是 JSON 字符串。
 */
object PluginApkProtocol {
    /** 当前协议版本。v2 增加大响应分片传输，宿主向后兼容 v1 插件。 */
    const val VERSION: Int = 2

    /** 宿主可接受的最低插件协议版本。 */
    const val MIN_COMPATIBLE_VERSION: Int = 1

    /** 插件 provider 用于被宿主发现的 intent action。 */
    const val ACTION_DISCOVER: String = "com.lifehub.plugin.apk.PROVIDER"

    /**
     * 插件 APK 在 `<application>` 中声明的静态元数据。
     *
     * 宿主只读包信息与 APK assets 即可完成发现，不需要启动插件进程；
     * 缺少任一字段的旧插件继续走 provider 发现回退。
     */
    const val META_PLUGIN_ID: String = "com.lifehub.plugin.apk.id"
    const val META_PROTOCOL_VERSION: String = "com.lifehub.plugin.apk.protocol"
    const val META_ASSETS_ROOT: String = "com.lifehub.plugin.apk.assets"

    const val METHOD_VERSION: String = "version"
    const val METHOD_MANIFEST: String = "manifest"
    const val METHOD_PAGE: String = "page"
    const val METHOD_ACTION: String = "action"
    const val METHOD_DATA: String = "data"
    const val METHOD_EXPORT_BACKUP: String = "exportBackup"
    const val METHOD_IMPORT_BACKUP: String = "importBackup"
    const val METHOD_AI_TOOL: String = "aiTool"

    /** 定时任务：宿主查询插件下次触发时间；旧插件不实现时宿主视为未启用定时任务。 */
    const val METHOD_SCHEDULE: String = "schedule"

    /** 定时任务：宿主到点回调插件，插件返回要发送的通知与下次触发时间。 */
    const val METHOD_SCHEDULED_TASK: String = "scheduledTask"

    /**
     * 局域网联机事件：宿主异步回调插件，插件返回要转发给对端的消息与需刷新的数据源。
     * 旧插件未实现时宿主仅记录日志并忽略，不影响插件状态。
     */
    const val METHOD_LAN_EVENT: String = "lanEvent"

    /** 大响应分片：先返回传输 ID，宿主再按块拉取。 */
    const val METHOD_CHUNK: String = "chunk"
    const val METHOD_CHUNK_DONE: String = "chunkDone"

    /** Bundle 中的 JSON 字段名。 */
    const val KEY_JSON: String = "json"
    const val KEY_OK: String = "ok"
    const val KEY_ERROR: String = "error"
    const val KEY_VERSION: String = "version"

    /** 分片传输的 Bundle 字段。 */
    const val KEY_TRANSFER: String = "transfer"
    const val KEY_CHUNKS: String = "chunks"
    const val KEY_TOTAL_BYTES: String = "totalBytes"
    const val KEY_SHA256: String = "sha256"
    const val KEY_CHUNK_DATA: String = "data"

    /**
     * 单次 Binder 调用的 payload 建议上限。Binder 事务通常约 1 MB，
     * 留出 Bundle 与字符串编码开销；超过时插件应返回明确错误。
     */
    const val MAX_PAYLOAD_BYTES: Int = 512 * 1024

    /** 每个分片解码前的原始字节数；Base64 后约 341 KiB，仍在单次 Binder 预算内。 */
    const val CHUNK_BYTES: Int = 256 * 1024

    /** 单个传输的最大字节数，防止恶意或失控插件耗尽宿主内存。 */
    const val MAX_TRANSFER_BYTES: Int = 32 * 1024 * 1024

    val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun isCompatible(version: Int): Boolean = version in MIN_COMPATIBLE_VERSION..VERSION
}
