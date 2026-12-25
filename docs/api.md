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
| 宿主设备服务协议 | v1（`PluginHostProtocol.VERSION`） |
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
| `icon` | `String?` | 宿主图标标识，如 `ledger`、`memo`、`travel`、`lunasprout` |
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
- `device.camera`：通过宿主调起系统相机拍摄照片。
- `device.scan`：通过宿主内置扫码页扫描二维码（仅 APK 插件；插件不直接申请相机权限）。
- `notification.send`：通过宿主向通知栏发送通知。
- `notification.schedule`：由宿主按插件声明的时间定时回调插件并发送通知；插件进程不常驻。
- `calendar.write`：通过宿主向系统日历写入事件。
- `network.lan`：通过宿主创建或加入手机热点 / 局域网双人联机会话；插件不直接持有网络权限。

每项能力必须有 `reason`。启用前宿主展示用途并请求用户确认；新增能力需要重新授权。`device.camera`、`device.scan`、`notification.send`、`notification.schedule`、`calendar.write`、`network.lan` 只对 APK 插件开放，调用方式见第 9 节。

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
| `RequestQrScan` | `onResultActionId`、`title?`、`hint?` | 请求宿主打开内置扫码页（需授权 `device.scan`）；扫码成功后宿主以 `onResultActionId` 再调用插件一次，并把文本放在 `params["qr_payload"]`（见 `PluginQrScanContract`）；用户取消不回调 |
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
| `fieldValues` | `Map<String, String>` | 回填页面输入值（见下） |
| `emptyTitle` / `emptyMessage` | `String` | 空态 |
| `isError` | `Boolean` | 错误态 |

`fieldValues` 用于设置页等需要展示已保存值的场景：宿主把值写入页面已声明的输入 id，只写用户还没改动过的输入；页面未声明的 id、导航参数已给出的 id 与不在选项内的值都会被忽略。开关写 `"true"`/`"false"`，`timePicker` 写 `HH:mm`，`slider` 写数值文本，`chips`/`segmented`/`selector` 写选项值。

冲突时的优先级：导航参数 > 用户已输入的值 > `fieldValues`；同页多个数据源给出同一个 id 时按加载顺序以最后一份为准，错误态（`isError`）数据源不参与回填。

### `PluginDataItem`

`id`、`title`、`subtitle`、`trailing`、`leadingText`、`groupTitle`、`groupTotal`、`tone`、`clickAction`、`swipeRightAction`、`swipeLeftAction`、`actions: List<PluginDataAction>`、`actionsInMenu`。

`PluginMetric` 字段为 `label`、`value`、`ratio`、`consumedRatio` 与 `tone`。`consumedRatio` 非 null 时宿主绘制双色进度条：左侧红色为已消耗比例，右侧绿色为剩余比例，交界处带短渐变过渡，并忽略 `ratio`。

`PluginDataAction` 可选 `swipePositionalThreshold`（0..1 行宽比例）与 `swipeVelocityThreshold`（dp/s），仅对 `swipeRightAction` / `swipeLeftAction` 生效；未填写时使用宿主默认 `PluginSwipeDefaults.POSITIONAL_THRESHOLD`（0.6）与 `VELOCITY_THRESHOLD_DP`（500）。位置阈值会夹取到 0.05..0.95，速度阈值会夹取到 0..5000 dp/s。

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
| `MAX_FIELD_VALUES` | 64 |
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
    fun <T> transaction(block: () -> T): T = block()
}
```

`PluginRecord`：`collection`、`id`、`payload`、`createdAt`、`updatedAt`。payload 由插件自行编码（推荐 JSON），宿主不解析。

`transaction` 默认直接执行；支持事务的实现覆盖后保证块内写入全部提交或全部回滚。允许嵌套，内层异常会回滚整个外层事务。月结、核销等多集合写入必须使用事务。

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

## 9. 宿主设备服务（APK 插件）

APK 插件通过宿主导出的 `ContentProvider` 反向调用设备的摄像头、通知、日历与系统分享。宿主只接受已发现、已启用、已在 manifest 声明并获用户授权的插件包名，每次调用都会重新校验能力。

### 发现与调用

- 宿主 provider 的发现 action：`com.lifehub.host.apk.PROVIDER`（`PluginHostProtocol.ACTION_PROVIDER`）。
- 插件在自身 `<queries>` 中声明该 action，用 `PackageManager.queryIntentContentProviders` 取得实际 authority；debug 宿主的 authority 带 `.debug` 后缀，不要写死。

```xml
<queries>
    <intent>
        <action android:name="com.lifehub.host.apk.PROVIDER" />
    </intent>
</queries>
```

- 通过 `ContentResolver.call(uri, method, arg, extras)` 调用；`arg` 为 JSON 字符串。
- 返回 Bundle：成功 `ok=true` 且 `json=<结果>`；失败 `ok=false` 且 `error=<消息>`。
- 协议版本：`hostVersion` 返回 `version=1`（`PluginHostProtocol.VERSION`）。

| 能力 | 方法 | 请求 | 结果 |
|---|---|---|---|
| `notification.send` | `notify` | `HostNotificationRequest` | `HostNotificationResult` |
| `notification.schedule` | `scheduleSync` | 无 | `{}`；宿主异步重新排程，不在本次调用里回调插件 |
| `calendar.write` | `insertCalendarEvent` | `HostCalendarEventRequest` | `HostCalendarEventResult` |
| `device.camera` | `capturePhoto` | `HostCameraCaptureRequest`；extras 必须含 mutable `PendingIntent` | `HostCameraCaptureResult`（立即返回 accepted，拍摄结果异步回传） |
| 无（仅探测） | `qrScanSupported` | 无 | `{}`：宿主支持内置扫码页时返回成功；旧宿主返回未知方法错误，插件据此提示升级/回退手输 |
| `ui.action` | `shareFile` | `HostShareFileRequest` | `HostShareFileResult`；宿主代插件调起系统分享面板 |
| `network.lan` | `lanHostStart` | `HostLanStartRequest` | `HostLanStatusResult`；本地绑定完成后返回，accept/握手/事件异步 |
| `network.lan` | `lanHostStop` | 无 | `HostLanStatusResult`（inactive） |
| `network.lan` | `lanClientJoin` | `HostLanJoinRequest` | `HostLanStatusResult`（连接中）；握手与事件异步 |
| `network.lan` | `lanClientLeave` | 无 | `HostLanStatusResult`（inactive） |
| `network.lan` | `lanSend` | `HostLanSendRequest` | `HostLanSendResult`；仅校验并提交异步发送 |
| `network.lan` | `lanStatus` | 无 | `HostLanStatusResult`（当前角色、地址、端口、在线对端、最后错误） |

### 通知

- 宿主使用固定渠道“插件通知”，插件不能自建渠道。
- Android 13+ 需要 `POST_NOTIFICATIONS`；启用插件时宿主会请求该权限。
- 标题最多 200 字，正文最多 2000 字；点击通知打开 LifeHub。
- `notificationId` 可省略，由宿主按插件生成。

### 定时通知提醒

- 插件在 manifest 声明 `notification.schedule` 并获用户授权后，宿主用 `AlarmManager` 按插件给出的时间排程；到点时宿主回调插件 provider 的 `scheduledTask`，再由宿主统一发送通知（渠道、权限与长度限制同「通知」）。
- 插件 provider 需实现两个方法（见 [APK 插件契约](apk-plugin-v1.md#2-provider-方法)）：
  - `schedule`：返回 `PluginSchedule(enabled, nextRunAt)`；`enabled=false` 或 `nextRunAt<=0` 时宿主取消闹钟。
  - `scheduledTask`：入参 `PluginScheduledTaskRequest(firedAt)`，返回 `PluginScheduledTaskResult(notification, nextRunAt)`；`notification` 为 `null` 表示本次不通知，`nextRunAt` 是下次触发时间。
- 插件设置变更后调用宿主 `scheduleSync`，宿主异步重新查询 `schedule`。
- 闹钟不跨重启保留：宿主在 `BOOT_COMPLETED`、自身更新后与应用启动时重建排程；到点时会重新校验插件状态与能力授权，插件被停用或撤销能力时取消闹钟。
- 精确闹钟：Android 13+（宿主 targetSdk 33+）默认不授予 `SCHEDULE_EXACT_ALARM`，宿主退化为 15 分钟窗口闹钟，提醒可能延后；用户授予「闹钟和提醒」后恢复精确。

### 文件分享

- 插件把要分享的文件（如导出的 CSV、生成的图片）写入自身 cache，并用 `${applicationId}.fileprovider`（`exported=false`、`grantUriPermissions=true`）生成只读 URI，随 `HostShareFileRequest` 传给宿主。
- 宿主只接受 authority 等于 `<调用方包名>.fileprovider` 的 URI；插件需先调用 `grantUriPermission(hostPackage, uri, FLAG_GRANT_READ_URI_PERMISSION)` 授权调用方宿主读取。
- 宿主把文件复制到自身 cache（上限 `PluginHostProtocol.MAX_SHARE_FILE_BYTES`，8 MiB），再用宿主 FileProvider 启动系统分享面板（`ACTION_SEND` + `EXTRA_STREAM` + 临时读权限）。
- 插件进程没有可见 Activity，直接 `startActivity` 会被 Android 10+ 的后台启动限制拦截（`BAL_BLOCK`），因此分享必须经由宿主发起。旧宿主没有 `shareFile` 方法时返回错误，插件应回退到导出图片或提示保存路径。

```kotlin
val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
context.grantUriPermission(hostPackage, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
val request = HostShareFileRequest(
    uri = uri.toString(),
    mimeType = "text/csv",
    fileName = file.name,
    title = "分享账单 CSV",
    text = "共 N 笔",
)
contentResolver.call(
    Uri.parse("content://$authority"),
    PluginHostProtocol.METHOD_SHARE_FILE,
    PluginHostProtocol.json.encodeToString(request),
    null,
)
```

### 局域网双人联机（network.lan）

- 宿主提供受控的局域网 WebSocket 传输（纯 JDK 实现，无第三方依赖）与 `connectedDevice` 前台服务保活；插件不声明网络权限、不解析游戏业务，只通过事件回调驱动自己的有限状态机。
- 请求/响应模型见 `PluginLan.kt`：`HostLanStartRequest(port=0, roomName="")`、`HostLanJoinRequest(host, port, playerToken?)`、`HostLanSendRequest(peerId?, payloadJson)`、`HostLanSendResult(accepted)`、`HostLanStatusResult(active, role, addresses, port, connectedPeers, lastError)`。
- 限制：单条消息 UTF-8 不超过 `PluginHostProtocol.MAX_LAN_MESSAGE_BYTES`（64 KiB）；单个房主最多 `MAX_LAN_PEERS`（4）个并发客户端；房间名最多 `MAX_LAN_ROOM_NAME_LENGTH`（40）字。目标地址只允许 RFC1918 私网 IPv4，拒绝公网、`0.0.0.0`、广播/组播、链路本地与域名解析到公网地址；客户端端口限制 1024–65535，房主 `port=0` 由系统分配空闲端口。
- 角色与 `peerId`：
  - 房主：`HostLanStartRequest` 绑定后返回热点/局域网 IPv4 列表与实际端口；连接请求携带合法 `playerToken`（1–64 位 `[A-Za-z0-9_.-]`）时作为稳定 `peerId` 用于断线重连，否则分配 `peer-<n>`。`HostLanSendRequest.peerId` 指定客户端；为空时向全部在线客户端广播。
  - 客户端：`HostLanSendRequest` 忽略 `peerId`，直接发往房主；插件收到的事件中 `peerId` 固定为 `"host"`。
- 宿主 → 插件异步事件：插件 provider 实现 `lanEvent`（见 [APK 插件契约](apk-plugin-v1.md#2-provider-方法)），入参 `PluginLanEventRequest(eventType, role, peerId, payloadJson, timestampMillis)`，返回 `PluginLanEventResponse(outbound, refreshSourceIds)`。
  - `eventType`：`PEER_CONNECTED`、`PEER_MESSAGE`、`PEER_DISCONNECTED`、`SERVER_STOPPED`（房主侧）；`CLIENT_CONNECTED`、`CLIENT_DISCONNECTED`（客户端侧）；双向消息均为 `PEER_MESSAGE`。
  - `outbound`：宿主异步转发给对应 `peerId`，天然支持同一次处理同时返回本地刷新与对端视图（视角隔离由插件负责）；`refreshSourceIds` 非空时发布到页面刷新总线，驱动已打开页面重新拉取数据源。
  - 同一插件的事件严格串行投递，且不在 `HostApiProvider` 的 Binder 线程里回调插件 provider；所有握手、收发、超限断开与重连均异步执行。
- 生命周期与保活：同一插件同时最多一个会话（Host/Client 二选一），全局最多一个 Host 会话。存在活跃会话时宿主启动低打扰常驻通知（带「断开连接」操作），全部结束后立即停止前台服务；插件停用、隔离、卸载、重装或注册表刷新后会话立即关闭。前台服务启动失败（如后台限制）时保留会话并在 `lastError` 返回明确原因。
- 安全边界：单帧/单消息超限（>64 KiB）直接丢弃并关闭连接；心跳 15 秒、空闲 45 秒超时；4 个并发客户端上限；插件停用/隔离时不再回调该插件。

### 日历

- 需要 `READ_CALENDAR` 与 `WRITE_CALENDAR`；启用插件时宿主会请求。
- 不传 `calendarId` 时使用主日历；没有可写日历时返回错误。
- `endMillis` 必须晚于 `startMillis`；全天事件按本地日期换算为 UTC 日期。
- 标题最多 200 字，描述最多 4000 字，地点最多 500 字。

### 扫码

- 宿主支持 `qrCode` 节点：插件在数据源返回 `PluginDataResult.qrCode = PluginQrCodeData(payload, label, hint)`，宿主在本地生成二维码（`payload` 为空时不渲染）。
- 插件 action 返回 `PluginActionResult.RequestQrScan(onResultActionId, title, hint)` 时，宿主校验 `device.scan` 能力授权后打开内置扫码页（Camera2 预览 + ZXing 本地解码）；用户取消则不回调，识别成功则以 `actionId = onResultActionId` 再调用插件一次并附带 `qr_payload`。
- 宿主会申请 `CAMERA` 运行时权限；拒绝后扫码页提示授权失败并返回，不会崩溃。扫码识别完全在本地完成，不上传图像。

### 摄像头

- 宿主调起系统相机，不申请 `CAMERA` 权限；可选文件名最多 128 字符，仅用于生成 cache 文件名。
- 插件需注册 `exported=false` 的 `BroadcastReceiver`，并用显式 Intent 创建回调 `PendingIntent`；必须使用 `FLAG_MUTABLE`，否则宿主无法写入拍摄结果。
- 回调 extras：`resultCode`、`imageUri`（`content://`，带临时读权限）、`error`。
- 插件应在回调中立即读取并复制图片；URI 指向宿主 cache，最长保留 7 天。
- 用户取消或没有可用相机应用时，`resultCode != RESULT_OK`，并可能携带 `error`。

```kotlin
val uri = Uri.parse("content://$authority")
val bundle = contentResolver.call(
    uri,
    PluginHostProtocol.METHOD_NOTIFY,
    PluginHostProtocol.json.encodeToString(HostNotificationRequest("标题", "正文")),
    null,
)
val ok = bundle?.getBoolean(PluginHostProtocol.KEY_OK) == true
```

拍摄时把 `PendingIntent` 放入 extras 的 `PluginHostProtocol.KEY_PENDING_INTENT`，并传入可选请求 JSON：

```kotlin
val extras = Bundle().apply {
    putParcelable(PluginHostProtocol.KEY_PENDING_INTENT, callbackPendingIntent)
}
contentResolver.call(
    uri,
    PluginHostProtocol.METHOD_CAPTURE_PHOTO,
    PluginHostProtocol.json.encodeToString(HostCameraCaptureRequest("photo.jpg")),
    extras,
)
```

## 10. 错误与状态约定

- 未授权能力：`Failure("未授权...")` / `PluginDataResult(isError=true)`。
- 插件停用或隔离：宿主拒绝 action/data，不执行 handler。
- 未注册 action/source：明确返回“未注册的插件动作/数据源”。
- APK 调用失败：`ok=false`、`error=<消息>`；宿主转换为 Failure 或错误态。
- 分片校验失败：宿主丢弃 transfer 并返回错误，不截断数据。

## 11. 相关文档

- [插件开发指南](plugin-development.md)
- [页面 schema v1](plugin-schema-v1.md)
- [主页小组件 schema v1](home-widget-schema-v1.md)
- [APK 插件契约](apk-plugin-v1.md)
- [`.lhplugin` v1](lhplugin-v1.md)
- [备份档案格式 v1](backup-format.md)
- [插件索引 v1](plugin-index-v1.md)
