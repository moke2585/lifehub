# ADR-0009：插件静态发现与懒加载 Provider

- 状态：已接受（Samsung 已验证；vivo 待验证）
- 日期：2026-12-06
- 责任人：项目维护者
- 相关：[ADR-0006](0006-external-plugin-packaging.md)、[ADR-0005](0005-signing-upgrade-and-failure.md)

## 背景

当前 APK 插件发现完全依赖 ContentProvider：

1. 宿主用 `queryIntentContentProviders` 找到插件 provider；
2. `acquireContentProviderClient` 拉起插件进程；
3. 通过 `VERSION` / `MANIFEST` 读取协议版本和插件清单。

部分厂商 ROM（如 vivo）默认关闭插件的“关联启动”权限。宿主虽然能在包管理中看到插件，但第 2 步会失败，结果是：

- 插件列表为空或插件显示为未安装；
- 用户必须先给插件开启关联启动，宿主才能发现它；
- 发现阶段就依赖插件进程启动，违背“懒加载”原则。

Komikku 等应用通过“读取应用列表 + 进程内加载插件代码”绕开该限制，但本项目的 APK 插件有独立数据库、独立进程和权限隔离，不适合把插件 dex 加载进宿主进程。

## 决策

采用 **静态 APK/Manifest 发现 + 懒加载 Provider**：

1. 插件 APK 在 `<application>` 中声明静态元数据，宿主只读包信息即可完成发现。
2. `manifest.json` 与页面 JSON 直接从已安装 APK 的 `assets` 读取，不启动插件进程。
3. `action`、`data`、`exportBackup`、`importBackup` 仍在真正需要时通过 ContentProvider 调用。
4. provider 调用失败时保留插件条目，并显示“已安装，但被系统限制启动”，而不是从列表消失。
5. 没有静态元数据的旧插件继续走现有 provider 发现作为兼容回退。

不引入 `QUERY_ALL_PACKAGES`，也不做进程内 dex 加载。

## 静态元数据契约

插件 APK 的 `<application>` 增加：

```xml
<meta-data
    android:name="com.lifehub.plugin.apk.id"
    android:value="com.lifehub.plugin.ledger" />
<meta-data
    android:name="com.lifehub.plugin.apk.protocol"
    android:value="2" />
<meta-data
    android:name="com.lifehub.plugin.apk.assets"
    android:value="plugins/com.lifehub.plugin.ledger" />
```

字段含义：

| key | 说明 |
|---|---|
| `com.lifehub.plugin.apk.id` | 插件 ID，必须与 `manifest.json` 的 `pluginId` 一致 |
| `com.lifehub.plugin.apk.protocol` | APK 插件协议版本，复用 `PluginApkProtocol.isCompatible` |
| `com.lifehub.plugin.apk.assets` | APK 内资产根目录，必须包含 `manifest.json` 与页面文件 |

约束：

- `assets` 必须是包内相对路径，不允许 `..`、绝对路径或反斜杠；
- `manifest.json` 固定为 `<assets>/manifest.json`；
- 现有 `file` / `fileV2` 页面路径相对于 `assets` 根目录解析；
- 缺失任一字段视为旧插件，不启用静态发现；
- 静态元数据与 provider authority 必须属于同一个包，且通过 APK 签名校验。

## 发现流程

```text
queryIntentContentProviders(ACTION_DISCOVER)
        │
        ├─ 读取 ProviderInfo.packageName / authority / applicationInfo.metaData
        ├─ 校验静态元数据、协议版本、签名者
        ├─ 从 APK assets 读取 manifest.json
        └─ 构建 ApkPluginHandle（不启动 provider）
```

要点：

- `queryIntentContentProviders` 本身不会启动插件进程；
- `PackageManager.getApplicationInfo(..., GET_META_DATA)` 只读包信息；
- APK 的 `sourceDir` 可读，通过 `ZipFile` 或 `AssetManager` 读取 `manifest.json` 和页面；
- `manifest.json` 的 `pluginId` 必须与静态元数据一致；
- 签名者、versionCode、首次安装时间沿用现有 `ApkPackageInspector` 逻辑；
- 同一 `pluginId` 重复时保持“先发现者优先”，并记录日志。

## 懒加载 Provider

发现阶段只创建句柄，不建立 Binder 连接。以下操作才连接 provider：

- `dispatchAction`
- `dispatchData`
- `exportBackup` / `importBackup`
- 大响应分片拉取

连接失败时：

- `dispatchAction` 返回 `PluginActionResult.Failure`，文案区分“未安装”和“已安装但被系统限制启动”；
- `dispatchData` 返回 `PluginDataResult` 错误态；
- 记录 `ApkLaunchBlock`，插件详情页提供“打开系统设置/查看启动限制”的引导；
- 不删除插件配置，也不把插件标记为未安装。

## 兼容与迁移

1. 宿主仍保留现有 provider 发现逻辑，作为无静态元数据插件的回退。
2. 记账、任务清单、旅迹 APK 增加静态元数据；插件版本号递增。
3. 旧宿主不认识 `fileV2` 时继续读 `file`，不受影响。
4. 新宿主对旧 APK 插件仍可用；若厂商限制启动，则只能显示“已安装但不可用”。
5. 插件升级不改变 `pluginId`、签名者与数据目录。

## 理由

- 发现不再依赖插件进程启动，解决 vivo 等 ROM 安装后列表为空的问题。
- 页面骨架和 manifest 来自已签名 APK，不执行插件代码，安全边界不变。
- 数据与动作仍通过 Binder 隔离，保留独立数据库、独立 UID 与能力授权。
- 不需要 `QUERY_ALL_PACKAGES`，继续使用自定义 intent 的精确可见性。
- 比 Komikku 的进程内加载更适合本项目的有状态插件模型。

## 后果

- 插件 APK 需要声明三个静态元数据字段；`dev-harness` 与发布检查表需校验。
- 宿主需要新增 APK assets 读取与路径安全校验；页面 JSON 的读取不再经过 provider。
- manifest 与页面更新必须随 APK 一起签名，不能再依赖 provider 动态生成页面。
- provider 首次调用仍可能被拦截；用户体验从“插件消失”变为“可见但受限”，需要在 UI 与文案中明确。
- 需要真机验证：vivo（关闭关联启动、仅开应用列表）、Samsung、插件升级/卸载/重装。

## 备选方案

| 方案 | 结论 |
|---|---|
| 申请 `QUERY_ALL_PACKAGES` 全量扫描 | 不采用；扩大可见性，且仍然解决不了 provider 启动限制 |
| 进程内加载插件 dex | 不采用；破坏进程隔离，安全与崩溃风险进入宿主 |
| 插件改为纯声明式 ZIP | 不采用作为替代；现有 APK 插件需要 SQLite 与原生能力 |
| 只显示 provider 发现结果 | 维持现状，无法解决 vivo 列表为空 |
| 要求用户手动开启关联启动 | 作为兜底提示，不作为唯一方案 |

## 实施计划

1. **协议与文档**：新增静态元数据常量、路径规则、`apk-plugin-v1.md` 与开发文档。
2. **插件侧**：记账、任务清单、旅迹 APK 增加元数据；dev-harness 校验字段与 assets 目录。
3. **宿主发现**：`ApkPluginPackageSource` 改为静态发现；`open` 从 APK assets 读取 manifest/页面；保留 provider 回退。
4. **懒加载错误态**：`dispatchAction` / `dispatchData` 区分启动限制，记录并展示 `ApkLaunchBlock`。
5. **测试**：元数据解析、路径穿越、签名/版本不匹配、重复 pluginId、旧插件回退、provider 首次失败。
6. **真机验证**：vivo 关闭关联启动、仅开应用列表；Samsung 正常路径；插件升级、卸载重装、备份恢复。

## 验证记录

2026-12-06，Samsung SM-X610（Android 16）：

- 新宿主 Debug：记账 1.8.2、任务清单 1.1.1 静态发现成功，发现阶段没有 `version` / `manifest` / `page` provider 调用；页面按 APK assets 渲染，`data` / action 正常。
- 冷启动任务清单未拉起插件进程；记账进程仅由既有数据迁移的 `exportBackup` 调用触发，发现流程未连接 provider。
- 旅迹（无静态元数据）按旧逻辑通过 provider 发现，旧包回退正常。
- 旧宿主 1.2.4 仍能通过 provider 发现记账 1.8.2 与任务清单 1.1.1，插件升级向后兼容。
- vivo（关闭关联启动）场景未验证：当前仅连接 Samsung 设备，「已安装但受限」与重试路径需连接 vivo 后补测。

## 变更方式

实现并完成真机验证后，将本 ADR 状态改为“已接受”；若方案调整，新增 ADR 替代并更新索引。
