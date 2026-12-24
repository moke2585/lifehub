# APK 插件契约（v2）

- 状态：v2 已实现（协议分片，2026-11-30 真机验证）
- 关联：[ADR-0006](decisions/0006-external-plugin-packaging.md)、[ADR-0007](decisions/0007-third-party-distribution.md)

APK 插件是独立安装的 headless App，通过 `ContentProvider` 向宿主提供 manifest、页面 JSON、action、动态数据与备份。页面仍由宿主渲染，插件不依赖 Compose。

## 1. 进程与发现

```text
LifeHub 宿主进程                    插件 APK 进程
─────────────────                  ─────────────────
PluginRegistry                      TravelApkProvider
  └─ ApkPluginPackageSource  ──Binder──> provider.call(...)
       manifest / page                    ├─ manifest.json（assets）
       action / data                      ├─ pages/*.json（assets）
       chunk / chunkDone                  ├─ data/*.json（assets）
       export / import backup             └─ SQLite（插件私有）
```

- 插件在 `<provider>` 上声明 intent-filter：
  ```xml
  <action android:name="com.lifehub.plugin.apk.PROVIDER" />
  ```
- 宿主在 `<queries>` 中声明同一 action，Android 11+ 才可见。
- 新宿主用 `PackageManager.queryIntentContentProviders`（`GET_META_DATA`）读取插件静态元数据，再从 `PackageManager.getResourcesForApplication(packageName).assets` 读取 `manifest.json` 与页面，**不启动插件进程**。
- 没有静态元数据的旧插件继续调用 `version`、`manifest`、`page`，作为兼容回退。
- provider 的 authority 不写死；宿主使用 `ProviderInfo.authority`。
- 宿主只接受 `exported=true` 且声明发现 action 的 provider。

### 1.1 静态元数据

插件 APK 的 `<application>` 声明：

```xml
<meta-data
    android:name="com.lifehub.plugin.apk.id"
    android:value="com.lifehub.plugin.ledger" />
<meta-data
    android:name="com.lifehub.plugin.apk.protocol"
    android:value="1" />
<meta-data
    android:name="com.lifehub.plugin.apk.assets"
    android:value="plugins/com.lifehub.plugin.ledger" />
```

| key | 说明 |
|---|---|
| `com.lifehub.plugin.apk.id` | 插件 ID，必须与 `manifest.json` 的 `pluginId` 一致 |
| `com.lifehub.plugin.apk.protocol` | 该 APK 实际实现的 provider 协议版本，取值受 `PluginApkProtocol.isCompatible` 限制 |
| `com.lifehub.plugin.apk.assets` | APK 内资产根目录，必须包含 `manifest.json`，页面 `file` / `fileV2` 相对该目录解析 |

- 三个字段必须同时存在；缺失任一字段视为旧插件，走 provider 回退。
- `assets` 必须是包内安全相对路径（不允许绝对路径、反斜杠、`.`、`..`）。
- 宿主校验元数据完整性、协议兼容、`manifest.pluginId` 与 `apk.id` 一致、APK 签名可读取；协议或资产异常时插件标记为「已安装但受限」，不会启动 provider。

## 2. Provider 方法

| 方法 | `arg` | 返回 Bundle | 说明 |
|---|---|---|---|
| `version` | `null` | `version: Int` | 协议版本；v1 或 v2 |
| `manifest` | `null` | `json: String` | `manifest.json` 原文 |
| `page` | 页面相对路径 | `json: String` | 页面 JSON 原文 |
| `action` | `PluginActionRequest` JSON | `json: PluginActionResult` | 执行 action |
| `data` | `PluginPageDataRequest` JSON | `json: PluginDataResult` | 动态数据源 |
| `exportBackup` | `null` | `json: PluginDataSnapshot` | 导出全部数据 |
| `importBackup` | `PluginDataSnapshot` JSON | `ok: Boolean` | 覆盖导入数据 |
| `schedule` | `null` | `json: PluginSchedule` | 定时任务：是否启用与下次触发时间；未实现时宿主视为未启用 |
| `scheduledTask` | `PluginScheduledTaskRequest` JSON | `json: PluginScheduledTaskResult` | 定时任务到点回调：返回通知内容与下次触发时间 |
| `lanEvent` | `PluginLanEventRequest` JSON | `json: PluginLanEventResponse` | 局域网联机事件异步回调：返回 outbound 消息与待刷新 sourceIds；旧插件未实现时宿主仅记日志并忽略 |
| `chunk` | `"<transferId>:<index>"` | `ok: Boolean`、`data: Base64` | 拉取大响应分片 |
| `chunkDone` | `transferId` | `ok: Boolean` | 释放分片缓存 |

错误响应：`ok=false`、`error=<消息>`。宿主的 `ContentResolver.call` 超时、进程崩溃或返回非法 JSON 时，按 `PluginActionResult.Failure` / `PluginDataResult(isError=true)` 处理，不阻断宿主。

JSON 序列化使用 `plugin-api` 中的 `PluginActionRequest`、`PluginActionResult`、`PluginPageDataRequest`、`PluginDataResult` 与 `PluginDataSnapshot`；`PluginApkProtocol` 定义方法名、Bundle key、版本、分片大小与上限。

## 3. 协议版本与兼容

| 版本 | 能力 | 宿主兼容 |
|---|---|---|
| v1 | 内联 JSON，单次 ≤512 KiB | 是 |
| v2 | 大响应分片，单次 ≤512 KiB，单传输 ≤32 MiB | 是 |

- 宿主 `PluginApkProtocol.isCompatible(version)` 接受 `1..2`。
- 任务清单、记账与月芽 provider 显式返回 `1`，不使用分片，保持与旧宿主兼容。
- 旅迹 provider 返回 `2`，使用分片。
- 旧宿主只接受 `version == 1`，因此不会发现 v2 插件；这避免旧宿主收到无法解析的分片响应。
- 静态元数据中的 `protocol` 与 provider `version` 语义一致（记账、任务清单、月芽为 `1`，旅迹为 `2`）；新宿主在发现阶段即可完成兼容性判断。

### 3.1 懒加载与受限状态

- 发现、`manifest` 与页面加载只读包信息与 APK assets，不连接 provider。
- `action`、`data`、`exportBackup`、`importBackup` 在真正需要时才连接 provider。
- provider 连接失败（例如 vivo 关闭「关联启动」）时，插件条目保留在列表，宿主记录 `ApkLaunchBlock` 并展示「已安装但受限」，提供重新检测与系统设置入口；不删除插件配置，也不视为未安装。
- 重新发现时宿主会复核此前记录的启动限制：探测成功才清除提示，探测失败继续展示受限状态。

## 4. 分片传输

当 provider 的 JSON 响应超过 `MAX_PAYLOAD_BYTES`（512 KiB）时：

1. provider 把完整 UTF-8 JSON 写入插件 `cacheDir/apk_transfers/<uuid>.json`。
2. 返回 Bundle：
   - `ok=true`
   - `transfer=<uuid>`
   - `chunks=<分片数>`
   - `totalBytes=<总字节数>`
   - `sha256=<完整 JSON 的 SHA-256>`
3. 宿主按 `chunk` 方法逐片拉取，每片最多 `CHUNK_BYTES`（256 KiB），provider 返回 Base64 字符串。
4. 宿主拼接后校验分片数量、每片长度、总长度与 SHA-256，失败即丢弃。
5. 宿主调用 `chunkDone` 释放文件；provider 也会在新传输时清理超过 1 小时的旧文件。

约束：

- 单个传输上限 `MAX_TRANSFER_BYTES` = 32 MiB，超过则返回错误。
- `chunk` 的 `transferId` 必须是 UUID；provider 拒绝路径穿越。
- 分片只用于**响应**方向；`importBackup` 等请求仍受 512 KiB 限制。
- 宿主合并后生成普通 `json` Bundle，上层 action/data 分发不需要感知分片。

## 5. 信任与安全

- APK 由 Android 包管理器验证签名；升级必须使用同一签名，降级由系统拒绝。
- 宿主只接受 `exported=true` 且声明发现 action 的 provider。
- 插件 provider 校验调用方：包名白名单之外，还比对调用方 APK 签名证书的 SHA-256 指纹与插件自身是否一致（包名可伪造，签名不可）。正式构建只放行 `com.lifehub.app`，`com.lifehub.app.debug` 仅在插件自身 `BuildConfig.DEBUG` 下放行；读不到调用方签名按不可信处理；插件进程内自调用（同一 UID）直接放行。
- 宿主发现 APK 插件时核对 `signerFingerprint`（`ApkSignerTrust`）：只信任与宿主同一签名、官方签名集合，或 `PluginSignerStore` 中已为该插件固定的指纹（市场安装校验通过后自动固定）。未通过校验的第三方 APK 不进入发现结果，也就不会被标记为 `APK_PLUGIN_SIGNED`。
- 反向调用宿主设备服务时，宿主 provider 按 `callingPackage` 反查已发现的插件并复核能力授权；缓存中查不到（宿主进程刚被系统回收）时，按包名做一次只读静态发现：先验签名，再读包内 `manifest.json` 核对 `pluginId`，全程不回调插件 provider，避免跨进程互等。
- 宿主信任等级为 `APK_PLUGIN_SIGNED`，来源显示“外部安装 · 代码插件”。
- APK 卸载后宿主不保留入口或占位；重新安装后重新发现。
- 生产版仍需：可选签名级权限、安装来源提示与恶意 provider 限流。

## 6. 数据与存储

- 插件拥有独立 SQLite 数据库，宿主不能直接读写。
- 表结构：`records(collection, id, payload, created_at, updated_at)`。
- 集合名、记录 ID、payload 大小与每集合记录数沿用宿主 `PluginStorageLimits`。
- 宿主通过 provider 的 `data` / `action` 访问数据，不注入宿主 `PluginStorage`。
- `dataSchemaVersion` 变更由插件自己负责；升级时在 `onUpgrade` 或 `importBackup` 中迁移。

## 7. 备份

- 插件导出 `PluginDataSnapshot(pluginId, dataSchemaVersion, collections)`。
- 宿主备份 v1 的 `BackupPluginData` 新增可选 `externalPayload`，保存该快照；`collections` 为空。
- 导入时宿主直接调用 provider 的 `importBackup`，不经过宿主数据库。
- 旧备份（`collections` 非空、无 `externalPayload`）在导入到 APK 插件时，由宿主转换为快照 JSON 后交给 provider，实现旧数据迁移。
- 备份记录数预览使用快照中的记录总数；插件 APK 未安装时导入该插件会失败并提示，不影响其他插件。
- 导出快照支持分片；导入快照仍受 512 KiB 限制。

## 8. 应用内安装与索引

插件市场从签名索引读取 APK 条目，安装流程：

1. 索引条目包含 `applicationId`、`versionCode`、`sha256`、`signerSha256` 与下载地址；索引本身由 `registry.sig` 签名。
2. 宿主通过 HTTPS 下载 APK，边写边计算 SHA-256；不匹配立即删除。
3. `PackageManager.getPackageArchiveInfo` 校验包名、`versionName`、`versionCode` 与证书 SHA-256；与已安装版本签名者不一致或 `versionCode` 降级时拒绝。
4. 使用 `PackageInstaller` 创建会话并交给系统确认界面；需要 `REQUEST_INSTALL_PACKAGES`，用户未授权时引导到系统设置。状态接收器的 `PendingIntent` 必须是 mutable（系统会写入 `EXTRA_STATUS`），目标 receiver 保持显式且 `exported=false`。
5. 安装成功后刷新 APK 发现与插件注册表；失败状态通过广播回传市场界面。

索引只用于发现，不作为信任根；包内签名、SHA-256、签名者连续性与版本策略仍由宿主校验。索引格式见 [插件索引 v1](plugin-index-v1.md)。

## 9. 实测数据

Samsung SM-X610 / Android 16，Debug 构建：

| 插件 | 调用 | 负载 | 分片 |
|---|---|---|---|
| 任务清单 | version 冷启动 | 0 | 1 |
| 任务清单 | data | 0.1–5.1 KiB | 1 |
| 记账 | data | 0.9 KiB | 1 |
| 记账 | 迁移导入 | 3,076 B | 1 |
| 旅迹 | 全国地图 data | 915,624 B | 4 |
| 旅迹 | 导出 PNG action | 4,392,550 B | 17 |

冷启动主要耗时在拉起插件进程；分片本身在本地进程间通常为 100ms 量级。

2026-12-06 阶段 3（静态发现）Samsung SM-X610 / Android 16，Debug 宿主：

- 记账 1.8.2、任务清单 1.1.1 冷启动发现无 `version` / `manifest` / `page` provider 调用，页面由 APK assets 渲染。
- 冷启动任务清单未拉起插件进程；记账仅有既有数据迁移的 `exportBackup` 调用，发现阶段未连接 provider。
- 旅迹（无静态元数据）按旧逻辑通过 provider 发现，旧包回退正常。
- 旧宿主 1.2.4 仍可通过 provider 发现记账 1.8.2 与任务清单 1.1.1。

## 10. 宿主设备服务（反向调用）

除宿主调用插件外，插件也可通过宿主导出的 provider 调用设备能力：

```text
插件 APK 进程                         LifeHub 宿主进程
TravelApkProvider  ──Binder──>  HostApiProvider
  notify                          ├─ 校验 callingPackage 对应已发现插件
  insertCalendarEvent             ├─ 校验能力声明与用户授权
  capturePhoto                    ├─ NotificationManager / CalendarContract
  shareFile                       ├─ HostCameraActivity → 系统相机
  lan*                            ├─ 复制插件只读 URI → 宿主 FileProvider → 系统分享面板
                                  └─ LanSessionManager → 局域网 WebSocket + 前台服务保活 → 异步 lanEvent
```

- 发现 action：`com.lifehub.host.apk.PROVIDER`；authority 由插件查询获得，不写死。
- 宿主按 `callingPackage` 反查已发现的 APK 插件，并调用 `PluginCapabilityBroker` 复核启用状态、manifest 声明与授权。
- 通知、日历直接执行；摄像头由 `HostCameraActivity` 调起系统相机，通过插件传入的 mutable `PendingIntent` 异步回传临时图片 URI。
- 文件分享由宿主代发：插件进程没有可见 Activity，直接 `startActivity` 会被 Android 10+ 后台启动限制拦截；插件用自身 FileProvider 暴露只读 URI 并授权给宿主，宿主复制到自身 cache 后再调起系统分享面板（`ui.action`，上限 8 MiB）。
- 局域网联机（`network.lan`）：插件通过 `lanHostStart`/`lanClientJoin`/`lanSend`/`lanStatus` 等方法提交请求，宿主异步维护 WebSocket 会话并通过 `lanEvent` 回调插件，插件返回 `PluginLanEventResponse(outbound, refreshSourceIds)` 完成定向推送与页面刷新；插件本身不持有网络权限。
- 完整方法、模型与限制见 [插件 API 参考第 9 节](api.md#9-宿主设备服务apk-插件)。

## 11. 后续

- provider 请求方向分片，支持大于 512 KiB 的备份导入。
- 安装来源提示与恶意 provider 限流。
- 更细的协议版本协商与能力声明。
- 统一的插件 APK 构建、签名与 Release 模板。
