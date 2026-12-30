# 插件开发指南

本文面向在 LifeHub 中开发插件的作者。工具页面由 manifest 与页面 schema 描述，宿主使用 Compose 渲染；游戏与创意交互页面可使用离线沙箱 `webStage` 节点加载插件包内本地 HTML/CSS/JS（默认阻断外网与跨插件访问，通过 `window.LifeHub` JSBridge 通信），宿主始终不执行任意远程脚本或动态 dex/so。插件可以是内置声明式模块、`.lhplugin` 离线包，或独立 headless APK。

当前插件 SDK 主版本为 **v1**（发布构件版本以宿主 `gradle.properties` 的 `lifehubSdkVersion` 为准，当前 `1.6.0`），页面 schema 为 **v2**（纯 v2 单轨，同时兼容 v1），APK 插件协议为 **v2**（兼容 v1）。宿主提供摄像头、通知、日历、扫码、文件分享、局域网联机（`network.lan`）、后台环境音、强制专注与悬浮窗等受控能力，见 [插件 API 参考第 9 节](api.md#9-宿主设备服务apk-插件) 与 [页面 schema v2](plugin-schema-v2.md)。本地自动化验证工具链（`PluginContractAuditor`、Compose JVM 渲染回归、WebStage 三端巡检、美术审计与难度评估）见 [tools/webstage-dev/README.md](../tools/webstage-dev/README.md)。

## 1. 选择插件形态

| 形态 | 适用场景 | 代码位置 | 发布方式 |
|---|---|---|---|
| 内置声明式 | 宿主自带示例、极小型工具 | 宿主或插件仓库的 `assets/plugins/<pluginId>/` | 随宿主 APK |
| `.lhplugin` | 纯声明式、需要离线分发的插件 | ZIP：manifest + pages + 资源 + `manifest.sig` | 索引 + 文件下载 |
| APK 插件 | 需要 Kotlin、SQLite、Android API 或宿主设备服务的插件 | 独立 application 模块 + `ContentProvider` | 独立 APK Release |

第一方业务插件（记账、任务清单、旅迹、月芽、玩趣、番茄钟、心迹手账）均以 APK 插件分发，不编译进宿主 APK。纯声明式模板无法凭空产生业务数据；需要动态数据的插件应使用 APK 形态或由宿主注册数据源。

## 2. 包结构

```text
com.example.myplugin/
├── manifest.json
├── pages/
│   ├── home.json
│   └── edit.json
├── data/              # 可选，只读静态资源（例如地图边界）
├── manifest.sig       # 可选；打包为 .lhplugin 时必需
└── README.md          # 可选，不参与渲染
```

目录名必须与 `manifest.json` 中的 `pluginId` 完全一致。页面文件路径必须是包内相对路径，不能包含绝对路径、反斜杠、`.` 或 `..`。

最小模板见 [samples/com.lifehub.plugin.template](../samples/com.lifehub.plugin.template)。

## 3. manifest 字段

```json
{
  "pluginId": "com.example.myplugin",
  "name": "我的插件",
  "version": "1.0.0",
  "description": "一句话说明这个插件解决什么问题。",
  "publisher": "LifeHub",
  "icon": "plugin",
  "minHostVersion": 1,
  "pluginSdkVersion": 1,
  "capabilities": [
    { "id": "ui.action", "reason": "处理新增与编辑" },
    { "id": "storage.private", "reason": "保存插件数据" },
    { "id": "notification.send", "reason": "在到期时提醒" }
  ],
  "entryPage": "home",
  "quickCreate": { "pageId": "edit", "label": "新建记录" },
  "homeWidgets": [
    {
      "id": "today_summary",
      "type": "summary",
      "title": "今日",
      "size": "small",
      "priority": 100,
      "sourceId": "home_summary",
      "action": { "type": "navigate", "pageId": "home" }
    }
  ],
  "search": { "sourceId": "search_results" },
  "pages": [
    { "id": "home", "title": "首页", "file": "pages/home.json" }
  ],
  "dataSchemaVersion": 1
}
```

- `pluginId`：小写反向域名，发布后不可复用。
- `icon`：小写字母开头的标识；未识别时使用默认图标。
- `minHostVersion` / `maxHostVersion`：宿主 `versionCode` 范围；不满足时插件不可启用。
- `pluginSdkVersion`：插件使用的 SDK 主版本；与宿主不兼容时禁止运行，不降级。
- `capabilities`：只声明实际使用的能力，每项必须有 `reason`。
- `quickCreate`：可选；主页卡片上的快捷新建按钮。
- `homeWidgets`：可选；主页小组件，字段见 [主页小组件 schema v1](home-widget-schema-v1.md)。
- `search`：可选；全局搜索数据源。
- `dataSchemaVersion`：插件数据版本，升级时必须提供迁移。

## 4. 页面与动作

页面节点包括标题、正文、按钮、分组、静态列表、输入框、五星评分、日期条、快捷选择、周期导航、记录列表、指标卡、柱状图、环图、行政区划地图和空/加载态。完整字段与限额见 [plugin-schema-v1.md](plugin-schema-v1.md)；条件容器、分栏、卡片网格、开关、滑杆等 v2 节点见 [plugin-schema-v2.md](plugin-schema-v2.md)。

页面 schema 版本口径：

- `PluginSchemaLimits.SUPPORTED_SCHEMA_VERSIONS = {1, 2}`：宿主当前能解析的版本集合。
- `PluginSchemaLimits.LATEST_SCHEMA_VERSION = 2`：新页面应使用的最高版本。
- `PluginSchemaLimits.SUPPORTED_SCHEMA_VERSION` 仅为兼容旧代码保留，等同于“最高支持版本”；新代码请使用 `LATEST_SCHEMA_VERSION` 或直接写目标版本，不要用宿主运行时常量生成页面。
- 纯 v2 单轨发布（推荐）：所有第一方插件均直接将 `schemaVersion: 2` 页面放在 `pages/<id>.json`，`manifest.json` 仅声明 `file` 即可；宿主同时保持对旧版 v1 插件及历史 `file` + `fileV2` 双轨包的向后兼容。详情见 [plugin-schema-v2.md](plugin-schema-v2.md)。
- `plugin-api` 的 golden fixtures（`plugin-api/src/test/resources/fixtures/pages/`）会随 `:plugin-api:test` 在 CI 中执行，用于冻结 v1/v2 解析、校验与契约行为。

`geoMap` 用归一化多边形环绘制省/市/区县地图，支持省界粗线、市县界细线、点亮填充、名称标签与点选；区域可携带 `params`，宿主点选时会自动合并区域 id、名称、层级、父级与省市信息。声明 `zoomable` 后地图支持双指缩放、拖动与复位。

动作分两类：

- `navigate`：跳转到 manifest 已声明的页面，参数作为目标页面输入框初值。
- `host`：交给宿主或 APK provider 注册的 `PluginActionHandler`，例如保存、删除。

按钮触发时，页面内所有输入值会合并进参数；必填项为空会阻止动作并提示。`confirm` 存在时先展示宿主确认对话框。

## 5. 动态数据源

`recordList`、`metrics`、`barChart`、`donutChart`、`geoMap` 和 `periodNav` 通过 `sourceId` 引用 `PluginPageDataHandler`。宿主在页面打开、导航参数变化或收到 `Refresh` 时重新加载。

- 数据源需要 `ui.action` 与 `storage.private` 授权。
- 数据只能来自该插件的私有存储或包内只读资产。
- 单个数据源最多返回 200 条记录、31 个柱状图条目、8 个环图分类、5 个指标、500 个地图区域与 40000 个地图坐标点。
- 记录可带 `groupTitle`、`groupTotal`、`leadingText` 与 `tone`；同日记录会合并为卡片。
- 记录左右滑动的动作可通过 `swipeRightAction`/`swipeLeftAction` 的 `swipePositionalThreshold`（0..1 行宽比例）与 `swipeVelocityThreshold`（dp/s）覆盖默认阈值；未填写时使用宿主默认 0.6 与 500dp/s。`actionsInMenu = true` 可把动作收进行尾三点菜单。
- 指标可用 `ratio` 显示单色进度条；预算等“已用/剩余”场景改用 `consumedRatio`（0..1 已用比例），宿主会绘制左侧红色已用、右侧绿色剩余的双色条，交界处带短渐变。
- 数据源可通过 `PluginPageDataContext.assetReader(path)` 读取包内资产，例如 `data/china.json`；宿主拒绝绝对路径与 `..`，不提供网络访问。
- 提升 `manifest.dataSchemaVersion` 时必须提供 `PluginDataMigration`；迁移在事务中执行，失败会隔离插件而不是清空数据。

## 6. 能力与用户同意

插件启用前，宿主展示 manifest 声明的能力清单与用途说明，用户确认后才授予。禁用、卸载或自动隔离会撤销授权。新增能力必须重新征得同意，不能沿用旧授权。

能力代理在每次 action 和数据请求时同时检查：插件状态、manifest 声明、用户授权。未声明、未授权或已停用的调用都会失败。

APK 插件还可以申请宿主设备能力：

| 能力 | 用途 | Android 权限 |
|---|---|---|
| `device.camera` | 通过宿主调起系统相机拍摄 | 无（使用系统相机 Intent） |
| `device.scan` | 通过宿主内置扫码页扫描二维码（Camera2 预览 + 本地解码） | `CAMERA`（宿主扫码时申请） |
| `notification.send` | 通过宿主发送通知 | `POST_NOTIFICATIONS`（Android 13+） |
| `calendar.write` | 通过宿主写入日历事件 | `READ_CALENDAR`、`WRITE_CALENDAR` |
| `network.lan` | 通过宿主创建或加入手机热点 / 局域网双人联机会话 | 无运行时权限（宿主统一管理 `INTERNET` 与 `connectedDevice` 前台服务） |

这些能力通过宿主导出的 ContentProvider 调用，协议与示例见 [插件 API 参考第 9 节](api.md#9-宿主设备服务apk-插件)。启用插件时宿主会在能力确认后请求对应的 Android 运行时权限；用户拒绝后调用会返回明确错误，插件应提示用户到系统设置授权。

## 7. 生命周期与数据

| 操作 | 行为 |
|---|---|
| 启用 | 校验能力并授权，插件可打开 |
| 停用 | 撤销能力，插件页面不可打开，数据保留 |
| 卸载 | 移除入口，数据保留（内置/`.lhplugin`） |
| 重新安装 | 恢复为“未启用”，数据仍可读（内置/`.lhplugin`） |
| 永久删除数据 | 独立操作，二次确认后不可恢复 |

宿主统计未预期异常：10 分钟内 3 次会自动停用插件并撤销能力。一次成功运行或用户显式重新启用会清零。

APK 插件的“卸载”由系统包管理器完成：入口与占位都不再保留，插件数据库被系统删除；重新安装后重新发现，旧数据通过插件迁移或备份恢复。

## 8. 数据迁移

`dataSchemaVersion` 大于 1 时，宿主必须提供对应的 `PluginDataMigration`。迁移在事务中执行；失败会回滚版本与数据、保留旧数据并隔离插件，不会覆盖现有记录。

APK 插件自行负责跨进程数据迁移；升级插件时应在 `importBackup` 或数据库 `onUpgrade` 中处理旧版本快照。

## 9. 签名与信任

内置插件随已签名的 APK 分发，APK v2+ 签名是信任锚；外部 `.lhplugin` 使用 `manifest.sig` 中的 ECDSA P-256 签名，导入时校验并固定签名者；独立 APK 插件由 Android 包管理器验证签名，升级必须使用同一签名。不要把私钥、口令或签名材料提交到仓库。

签名者连续性规则：

- 首次导入时展示签名者指纹，用户确认后按 `pluginId` 固定。
- 同一 `pluginId` 的后续版本必须使用同一签名者；指纹变化直接拒绝。
- 版本不得降级。
- 外部插件导入后保持未启用，仍需用户显式启用并授权能力。

`.lhplugin` 的 ZIP 布局、资源限额、签名 JSON 字段与签名载荷见 [`.lhplugin` v1 规范](lhplugin-v1.md)。

## 10. 校验与测试

```powershell
# 校验宿主内置示例插件包（ADR-0016 起宿主 CI 只校验内置范围）
.\gradlew.bat :dev-harness:validatePlugins

# 校验单个插件目录
.\gradlew.bat :dev-harness:run --args="samples/com.lifehub.plugin.template"

# 校验 .lhplugin（含结构与签名）
.\gradlew.bat :dev-harness:run --args="path\to\plugin.lhplugin"

# 插件单元测试与包自检（在插件仓库内独立执行，以记账为例）
cd ..\lifehub-plugin-ledger
.\gradlew.bat testDebugUnitTest
```

插件仓库的自检测试使用 dev-harness 的 Maven 构件校验自己的 manifest 与页面 schema（含 v1/v2 双轨语义一致性）。

选项：

- `--host-version <n>`：模拟宿主 `versionCode`。
- `--deny-capabilities`：模拟用户拒绝能力授权。
- `--strict`：warning 也返回非零退出码，适合 CI。

## 11. APK 插件

需要 Kotlin 代码、私有数据库或 Android API 的插件应发布为独立 headless APK。宿主仍负责页面渲染，插件通过 `ContentProvider` 返回 manifest/页面 JSON，并处理 `action`、`data`、`exportBackup`、`importBackup`。

以任务清单为例：

- 共享库：插件仓库 `lifehub-plugin-memo` 根项目（handler + manifest + pages，独立构建）
- APK 模块：`:plugins:memo-apk`（application + provider + 自有 SQLite）
- 构建：在 `lifehub-plugin-memo` 内执行 `.\gradlew.bat :plugins:memo-apk:assembleDebug`
- 安装：`adb install -r lifehub-plugin-memo/apk/build/outputs/apk/debug/memo-apk-debug.apk`

APK 协议 v2 支持大响应分片：单次 Binder 仍为 512 KiB，超过时 provider 写入私有 cache，宿主按 256 KiB 分片拉取并校验 SHA-256，单次传输上限 32 MiB。旅迹的全国地图与高清 PNG 导出都使用该通道。

完整契约见 [APK 插件契约](apk-plugin-v1.md)。

## 12. 常见错误

| 现象 | 原因 | 处理 |
|---|---|---|
| `目录名 ... 与 pluginId ... 不一致` | 文件夹与 manifest ID 不同 | 改成一致 |
| `页面文件不存在` | `pages[].file` 路径错误 | 检查相对路径与大小写 |
| `页面文件路径不安全` | 使用了 `..`、绝对路径或反斜杠 | 使用包内相对路径 |
| `UNSUPPORTED_SCHEMA_VERSION` | 页面 schema 版本不受支持 | 新页面使用 `LATEST_SCHEMA_VERSION`（当前 2）；旧宿主回退页必须为 1 |
| `UNKNOWN_CAPABILITY` | 声明了宿主不支持的能力 | 删除或改用已支持能力 |
| `HOST_VERSION_TOO_LOW` | 插件要求更高的宿主 | 调低 `minHostVersion` 或升级宿主 |
| `未注册的插件动作` | 使用了 `host` action 但未注册 | 注册 `PluginActionHandler` 或改用 `navigate` |
| `未注册的数据源` | 使用了 `sourceId` 但未注册 | 注册 `PluginPageDataHandler` |

## 13. 发布前检查

- [ ] `:dev-harness:validatePlugins` 通过，且 `--strict` 无 warning。
- [ ] 页面覆盖加载、空、失败状态，支持字体放大与暗色模式。
- [ ] 新增能力有用途说明和负向测试。
- [ ] `dataSchemaVersion` 变更提供迁移与回滚测试。
- [ ] 备份/恢复、禁用/卸载/重装路径验证通过。
- [ ] 不记录数据正文、金额、任务内容或备份口令。
- [ ] APK 插件验证 `versionCode` 单调、签名连续、分片响应校验通过。
- [ ] 使用宿主设备服务时，验证能力授权、系统权限拒绝与摄像头回调路径。

## 14. 插件上架与索引

插件市场从 [lifehub-plugin-index](https://github.com/moke2585/lifehub-plugin-index) 的 `registry.json` 发现版本。第三方插件必须通过索引仓库的 PR 审核，合并后由受保护工作流签名 `registry.json`；App 内置索引公钥，验签失败会回退缓存。

- `.lhplugin` 条目：`artifactType=lhplugin`，`signerSha256` 为签名公钥 DER 的 SHA-256。
- APK 条目：`artifactType=apk`，必须提供 `applicationId`、`versionCode`，并与 APK 内证书指纹一致。
- 每个 `pluginId` 只保留一条最新版本；版本与 `versionCode` 必须单调递增，签名者必须连续。
- 索引只作发现，宿主安装前仍会校验包结构、SHA-256、签名者与版本策略。

字段、签名载荷与发布流程见 [插件索引 v1](plugin-index-v1.md)。

## 15. 参考

- [插件 API 文档](api.md)
- [页面 schema v1](plugin-schema-v1.md)
- [页面 schema v2](plugin-schema-v2.md)
- [APK 插件契约](apk-plugin-v1.md)
- [`.lhplugin` v1](lhplugin-v1.md)
- [备份档案格式 v1](backup-format.md)
- [插件索引 v1](plugin-index-v1.md)
