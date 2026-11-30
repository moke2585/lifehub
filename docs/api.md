# 插件 API 参考

本文列出 `plugin-api` 与 `plugin-runtime` 暴露给插件作者的公开契约。字段以源码为准，源码位于：

- `plugin-api/src/main/kotlin/com/lifehub/pluginapi/`
- `plugin-runtime/src/main/kotlin/com/lifehub/app/plugin/runtime/`

## 1. 版本与兼容

| 项 | 值 |
|---|---|
| 插件 SDK | `PluginApiVersion.MAJOR = 1` |
| 页面 schema | v1 |
| APK 协议 | v2（宿主兼容 v1/v2） |
| 宿主版本 | `HostInfo.versionCode` / `versionName` |

manifest 的 `pluginSdkVersion` 必须与宿主 SDK 主版本一致；`minHostVersion` / `maxHostVersion` 限制宿主 `versionCode`。不兼容时插件不可启用，宿主不降级。

## 2. Manifest 与描述符

### `PluginManifest`

| 字段 | 类型 | 说明 |
|---|---|---|
| `pluginId` | `String` | 小写反向域名，发布后不可复用 |
| `name` | `String` | 展示名称 |
| `version` | `String` | 语义化版本 |
| `description` | `String` | 一句话说明 |
| `publisher` | `String` | 发布者 |
| `icon` | `String?` | 宿主图标标识，如 `ledger`、`memo`、`travel` |
| `minHostVersion` | `Int` | 最低宿主 `versionCode` |
| `maxHostVersion` | `Int?` | 最高宿主 `versionCode` |
| `pluginSdkVersion` | `Int` | 插件 SDK 主版本 |
| `capabilities` | `List<PluginCapability>` | 能力与用途 |
| `entryPage` | `String` | 入口页面 ID |
| `pages` | `List<PluginPage>` | 页面 ID、标题、文件 |
| `quickCreate` | `PluginQuickCreate?` | 快捷新建 |
| `homeWidgets` | `List<PluginHomeWidget>` | 主页小组件 |
| `search` | `PluginSearch?` | 全局搜索数据源 |
| `dataSchemaVersion` | `Int` | 数据版本 |

### `PluginDescriptor`

宿主注册表中的插件条目：`pluginId`、`displayName`、`manifest?`、`status`、`source`、`issues`。

`PluginStatus`：`ENABLED`、`DISABLED`、`INSTALLED`、`UNINSTALLED`、`NOT_INSTALLED`、`INCOMPATIBLE`、`ERROR`。

`PluginSource`：`BUILT_IN`、`EXTERNAL_ZIP`、`EXTERNAL_APK`。

`PluginIssue`：`code: PluginIssueCode`、`message: String`。

### 能力

`PluginCapabilities`：

- `ui.action`：处理 action 与动态数据源。
- `storage.private`：访问插件私有存储。

每项能力必须有 `reason`。启用前宿主展示用途并请求用户确认；新增能力需要重新授权。

## 3. Action

### `PluginActionRequest`

| 字段 | 类型 | 说明 |
|---|---|---|
| `pluginId` | `String` | 目标插件 |
| `pageId` | `String` | 来源页面 |
| `actionId` | `String` | 动作 ID |
| `params` | `Map<String, String>` | 页面输入与动作参数 |

### `PluginActionHandler`

```kotlin
fun interface PluginActionHandler {
    fun handle(context: PluginActionContext): PluginActionResult
}
```

### `PluginActionContext`

`request`、`storage: PluginStorage?`、`assetReader: ((String) -> String?)?`。只有授予 `storage.private` 时 `storage` 非空；`assetReader` 只能读取插件包内相对路径。

### `PluginActionResult`

| 类型 | 字段 | 说明 |
|---|---|---|
| `Success` | 无 | 操作成功 |
| `ShowMessage` | `message` | 宿主提示 |
| `Navigate` | `pageId`、`params` | 打开插件页面 |
| `Refresh` | 无 | 重新加载当前页面数据 |
| `ExportImage` | `fileName`、`pngBytes` | 导出 PNG；APK 插件可用分片 |
| `Failure` | `message` | 失败提示 |

### 页面动作 `PluginAction`

- `Navigate(pageId, params)`
- `Host(actionId, params)`

## 4. 页面数据

### `PluginPageDataRequest`

`pluginId`、`pageId`、`sourceId`、`params`。

### `PluginPageDataHandler`

```kotlin
fun interface PluginPageDataHandler {
    fun load(context: PluginPageDataContext): PluginDataResult
}
```

`PluginPageDataContext`：`request`、`storage?`、`assetReader?`。

### `PluginDataResult`

| 字段 | 类型 | 说明 |
|---|---|---|
| `items` | `List<PluginDataItem>` | 记录列表 |
| `metrics` | `List<PluginMetric>` | 指标卡 |
| `bars` | `List<PluginBar>` | 柱状图 |
| `segments` | `List<PluginSegment>` | 环图 |
| `chartTotal` | `String` | 图表总计 |
| `periodLabel` | `String` | 周期标签 |
| `geo` | `PluginGeoMapData?` | 行政区划地图 |
| `emptyTitle` / `emptyMessage` | `String` | 空态 |
| `isError` | `Boolean` | 错误态 |

### `PluginDataItem`

`id`、`title`、`subtitle`、`trailing`、`leadingText`、`groupTitle`、`groupTotal`、`tone`、`clickAction`、`swipeLeftAction`、`actions: List<PluginDataAction>`。

### 地图类型

- `PluginGeoMapData`：`title`、`subtitle`、`aspectRatio`、`regions`
- `PluginGeoRegion`：`id`、`name`、`level`、`parentId`、`parentName`、`provinceId`、`provinceName`、`lit`、`interactive`、`label`、`labelX`、`labelY`、`params`、`rings`
- `PluginGeoPoint`：`x`、`y`（归一化 0..1）
- `PluginGeoLevel`：`PROVINCE`、`CITY`、`COUNTY`

### 数据限额 `PluginDataLimits`

| 常量 | 值 |
|---|---|
| `MAX_ITEMS` | 200 |
| `MAX_ACTIONS_PER_ITEM` | 3 |
| `MAX_METRICS` | 5 |
| `MAX_BARS` | 31 |
| `MAX_SEGMENTS` | 8 |
| `MAX_TEXT_LENGTH` | 500 |
| `MAX_GEO_REGIONS` | 500 |
| `MAX_GEO_POINTS` | 40000 |

宿主会在渲染前校验这些限额；超限返回错误态。

## 5. 私有存储

### `PluginStorage`

```kotlin
interface PluginStorage {
    fun insert(collection: String, payload: String, id: String? = null): PluginRecord
    fun update(collection: String, id: String, payload: String): Boolean
    fun delete(collection: String, id: String): Boolean
    fun get(collection: String, id: String): PluginRecord?
    fun list(collection: String, limit: Int = 50, offset: Int = 0): List<PluginRecord>
    fun count(collection: String): Int
    fun collections(): List<String>
    fun clear()
}
```

`PluginRecord`：`collection`、`id`、`payload`、`createdAt`、`updatedAt`。payload 由插件自行编码（推荐 JSON），宿主不解析。

### 限额 `PluginStorageLimits`

| 常量 | 值 |
|---|---|
| `MAX_RECORD_BYTES` | 64 KiB |
| `MAX_COLLECTION_NAME_LENGTH` | 64 |
| `MAX_RECORD_ID_LENGTH` | 128 |
| `DEFAULT_PAGE_SIZE` | 50 |
| `MAX_PAGE_SIZE` | 200 |
| `MAX_RECORDS_PER_COLLECTION` | 5,000 |

### 数据迁移 `PluginDataMigration`

```kotlin
fun interface PluginDataMigration {
    fun migrate(storage: PluginStorage, fromVersion: Int, toVersion: Int)
}
```

迁移在事务中执行；抛异常会回滚并隔离插件，保留旧数据。

## 6. APK 协议与分片

### `PluginApkProtocol`

| 常量 | 值 |
|---|---|
| `VERSION` | 2 |
| `MIN_COMPATIBLE_VERSION` | 1 |
| `MAX_PAYLOAD_BYTES` | 512 KiB |
| `CHUNK_BYTES` | 256 KiB |
| `MAX_TRANSFER_BYTES` | 32 MiB |

方法：`version`、`manifest`、`page`、`action`、`data`、`exportBackup`、`importBackup`、`chunk`、`chunkDone`。

Bundle key：`json`、`ok`、`error`、`version`、`transfer`、`chunks`、`totalBytes`、`sha256`、`data`。

`isCompatible(version)` 接受 `1..2`。

### `PluginApkTransfer`

- `chunkCount(totalBytes)`
- `chunkOffset(index)`
- `chunkLength(index, totalBytes)`
- `sha256Hex(bytes)`
- `assemble(totalBytes, expectedSha256, chunks)`

分片规则见 [APK 插件契约](apk-plugin-v1.md)。

## 7. 备份快照

### `PluginDataSnapshot`

`pluginId`、`dataSchemaVersion`、`collections: List<PluginSnapshotCollection>`、`recordCount`（计算属性）。

### `PluginSnapshotCollection`

`collection`、`records: List<PluginSnapshotRecord>`。

### `PluginSnapshotRecord`

`id`、`payload`。

宿主备份 v1 将 APK 插件快照写入 `externalPayload`；导入时直接调用 provider 的 `importBackup`。

## 8. 运行时模块

### `PluginModule`

```kotlin
interface PluginModule {
    val pluginId: String
    val actionHandlers: Map<String, PluginActionHandler>
    val dataHandlers: Map<String, PluginPageDataHandler>
}
```

APK 插件在 provider 内直接使用 `PluginModule` 的 handler 映射；宿主内置插件通过 `FirstPartyPluginHandlers` 聚合（当前宿主不再内置业务插件）。

### 宿主信息

`HostInfo(versionCode, versionName, pluginApiMajor)`；`PluginApiVersion.MAJOR` 用于 SDK 兼容判断。

## 9. 错误与状态约定

- 未授权能力：`Failure("未授权...")` / `PluginDataResult(isError=true)`。
- 插件停用或隔离：宿主拒绝 action/data，不执行 handler。
- 未注册 action/source：明确返回“未注册的插件动作/数据源”。
- APK 调用失败：`ok=false`、`error=<消息>`；宿主转换为 Failure 或错误态。
- 分片校验失败：宿主丢弃 transfer 并返回错误，不截断数据。

## 10. 相关文档

- [插件开发指南](plugin-development.md)
- [页面 schema v1](plugin-schema-v1.md)
- [主页小组件 schema v1](home-widget-schema-v1.md)
- [APK 插件契约](apk-plugin-v1.md)
- [`.lhplugin` v1](lhplugin-v1.md)
- [备份档案格式 v1](backup-format.md)
- [插件索引 v1](plugin-index-v1.md)
