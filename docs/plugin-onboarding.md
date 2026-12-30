# 插件开发入门指南（Onboarding）

> 本文件是第一方/第三方插件开发者与 AI 助手的**单一入口**：一份文件覆盖项目地图、可用 API、硬性规则、验证与发布、提交与 PR 规定。深入细节请按文中链接跳转对应文档。

## 0. 环境前提（任何电脑）

- JDK 17；Android SDK `platforms;android-36`、`build-tools;35.0.0` 或更高；Git。
- 构建可用 Android Studio 或命令行 Gradle Wrapper（每个插件仓库自带 wrapper，无需本机装 Gradle）。
- Python 3 仅在需要重新生成 v1 回退页面时使用（见第 7 节，可选）。
- Windows 中文路径/用户名环境的兼容配置已内置在各仓库 `gradle.properties`；Linux/macOS 无需处理。
- SDK 构件版本以宿主仓库 [`gradle.properties`](https://github.com/moke2585/lifehub/blob/main/gradle.properties) 的 `lifehubSdkVersion` 为准；若构建时解析不到 `com.lifehub:*`，先确认该版本已随宿主 Release 发布。

## 1. 项目地图

| 仓库 | 地址 | 说明 |
|---|---|---|
| 宿主 | <https://github.com/moke2585/lifehub> | 渲染、能力授权、存储、备份、市场（本仓库） |
| 插件索引 | <https://github.com/moke2585/lifehub-plugin-index> | `registry.json` + `registry.sig`，第一方与第三方插件的**统一检索入口** |
| 记账 | <https://github.com/moke2585/lifehub-plugin-ledger> | 第一方插件（最佳复杂范例） |
| 任务清单 | <https://github.com/moke2585/lifehub-plugin-memo> | 第一方插件 |
| 旅迹 | <https://github.com/moke2585/lifehub-plugin-travel> | 第一方插件（协议 v2 分片范例） |
| 月芽 | <https://github.com/moke2585/lifehub-plugin-lunasprout> | 第一方插件（**最小最规范，推荐作脚手架与范例**） |
| 玩趣 | <https://github.com/moke2585/lifehub-plugin-playfun> | 第一方插件（`webStage` 沉浸舞台 + `network.lan` 联机 + 21 款游戏范例） |
| 番茄钟 | `lifehub-plugin-pomodoro`（本地仓库） | 第一方插件（`webStage` + 后台环境音 + 强制专注 + 悬浮窗范例） |
| 插件 SDK | <https://moke2585.github.io/lifehub/maven> | Maven 构件仓库：`com.lifehub:plugin-api` / `plugin-runtime` / `plugin-testing` / `dev-harness` |

## 2. 架构 60 秒

- **一切皆插件**：业务功能全部由插件提供；宿主只负责发现、能力授权、声明式页面渲染（Jetpack Compose）、私有存储、加密备份与市场。插件不注入任何自定义 UI。
- **三种形态**：① 内置声明式（仅示例）；② `.lhplugin` 离线 ZIP 包（ECDSA P-256 签名）；③ **独立 headless APK**（推荐：自有 Application + ContentProvider + 自有 SQLite）。
- **通信**：宿主通过静态元数据发现 APK 插件，经 `ContentResolver.call` 以 JSON 交换 manifest / 页面 / action / data / 备份快照；单次 Binder 载荷 512 KiB，超限走协议 v2 分片（256 KiB/片、SHA-256 校验、上限 32 MiB）。
- **数据隔离**：插件数据存自有 SQLite（APK 形态）或宿主按插件 ID 隔离的库（内置/ZIP 形态）；跨插件访问被禁止。
- **信任链**：市场索引由 ECDSA P-256 签名（App 内置公钥验签）；插件下载后仍校验 SHA-256、包名、版本与签名者连续性，禁止降级。

### 能力边界（我能不能……）

| 想做的事 | 结论 |
|---|---|
| 自绘 Canvas / 原生 View / 离线 WebView | **工具页走声明式，游戏/创意页可用离线沙箱 `webStage`**。工具页面应优先使用宿主 Compose 声明式节点（表单、图表、地图、日历、翻书等）；需要高自由度画布/物理/音效交互的页面可使用 schema v2 的 `webStage` 节点加载插件包内本地 HTML/CSS/JS（默认阻断外网与跨插件访问，通过 `window.LifeHub` JSBridge 通信），仍不允许直接注入自定义 Android View 或动态 dex/so |
| 联网查数据 | 插件是独立 APK，技术上可自行声明 `INTERNET` 并在自己进程内联网；但**必须在 README 与索引 PR 中披露数据外发用途**（审核重点项），参考第一方地图插件选择完全离线 |
| 后台任务（WorkManager 等） | 技术上可用（独立应用）；但发通知请走宿主设备服务 `notify`（能力授权 + 统一渠道），自行发通知会绕过授权语义，索引审核重点关注 |
| 访问其他插件或宿主的数据 | **不可能**：按插件 ID 独立 SQLite + 能力代理强制隔离 |

## 3. 从零建仓库（脚手架）

**不要从空白目录开始**：克隆 [月芽仓库](https://github.com/moke2585/lifehub-plugin-lunasprout) 作模板，全局替换插件 ID（`com.lifehub.plugin.lunasprout` → 你的 ID，反向域名格式）与模块名，然后逐项核对：

| 文件 | 必改点 |
|---|---|
| `settings.gradle.kts` | `rootProject.name`；`include(":plugins:<x>-apk")` 的模块名 |
| `gradle.properties` | `lifehubSdkVersion`（与宿主一致，见宿主 `gradle.properties`）；`lifehubSdkRepoUrl` 不变 |
| `gradle/libs.versions.toml` | 通常无需改（AGP/Kotlin 需与宿主同步） |
| `build.gradle.kts`（根） | namespace；`api("com.lifehub:plugin-api:...")` 版本来自 `lifehubSdkVersion` |
| `apk/build.gradle.kts` | namespace、`applicationId`、`versionCode`/`versionName` |
| `src/main/assets/plugins/<pluginId>/manifest.json` | pluginId、名称、能力、页面（`pages/*.json` 纯 v2 单轨） |
| `apk/.../AndroidManifest.xml` | 三个静态元数据 `com.lifehub.plugin.apk.id/protocol/assets` + provider authority |
| `src/test/.../XxxPackageValidationTest.kt` | 类名（dev-harness 自检，`testDebugUnitTest` 自动执行） |
| `.github/workflows/release.yml` | 产物名 `<x>-apk-release.apk`、manifest 路径、Release 说明文案 |
| `README.md` / `CLAUDE.md` / `AGENTS.md` / `CONTRIBUTING.md` | 全部替换为你的插件信息 |

另外：本仓库 `local.properties`（写入本机 `sdk.dir`）不要提交。正常情况下 SDK 构件直接从第 1 节的远程 Maven 仓库解析；**仅当需要联调未发布的 SDK 改动时**，才克隆宿主仓库并执行 `.\gradlew.bat publishToMavenLocal`（插件构建会优先解析 Maven Local）。共享库与 SDK 依赖均为纯 JVM/Android library，**不得引入宿主 Compose、市场或备份管理器**。

**签名（第三方必读）**：发布 APK 需要你**自己生成的正式签名密钥**——与 LifeHub 官方签名无关，不得复用或冒用任何他人密钥，冒充第一方签名者在索引审核中会被直接拒绝：

```bash
keytool -genkeypair -v -keystore my-release.jks -alias my-plugin \
  -keyalg RSA -keysize 4096 -validity 10000
```

在自己的 GitHub 仓库配置 4 个 Repository Secrets（名称与工作流引用保持一致）：`LIFEHUB_KEYSTORE_BASE64`（keystore 文件的 Base64）、`LIFEHUB_RELEASE_STORE_PASSWORD`、`LIFEHUB_RELEASE_KEY_ALIAS`、`LIFEHUB_RELEASE_KEY_PASSWORD`。证书 SHA-256 即索引条目的 `signerSha256`；同一插件的所有后续版本**必须由同一签名者签署**，否则宿主按签名者变化拒绝升级。私钥与口令绝不入库、绝不入 CI 日志。

提取 `signerSha256`（**64 位小写十六进制、无冒号**——`keytool -list -v` 与 `apksigner` 默认输出带冒号大写，直接复制会被 `validate.py` 拒绝）：

```bash
apksigner verify --print-certs app-release.apk \
  | sed -n 's/.*certificate SHA-256 digest: //p' | head -n1 \
  | tr -d ':' | tr 'A-Z' 'a-z'
```

## 4. manifest 与页面（速览）

manifest 声明：`pluginId`、名称、版本、`minHostVersion`、`pluginSdkVersion`、**capabilities（每个能力必须写 `reason`）**、`entryPage`、`pages`（每页 `id`/`title`/`file`）、`dataSchemaVersion`、可选 `quickCreate` / `homeWidgets` / `search` / `aiTools`。

页面为 JSON 声明式 schema，采用**纯 v2 单轨**：直接将 `"schemaVersion": 2` 页面放在 `pages/<pageId>.json`，`manifest.json` 仅需填写 `file`（无需 `pages-v2/`、`fileV2` 或 `x-v1`）。

节点全集、字段与限额见 [页面 schema v2](plugin-schema-v2.md) / [v1](plugin-schema-v1.md)；主页小组件见 [home-widget-schema-v1.md](home-widget-schema-v1.md)。

### 4.1 最小可运行示例（三件套）

以下均摘自真实源码（模板插件 + 月芽），可直接照抄：

**① `manifest.json`**（摘自 [samples/com.lifehub.plugin.template](https://github.com/moke2585/lifehub/blob/main/samples/com.lifehub.plugin.template/manifest.json)）：

```json
{
  "pluginId": "com.lifehub.plugin.template",
  "name": "插件模板",
  "version": "1.0.0",
  "description": "最小声明式插件模板",
  "publisher": "LifeHub",
  "icon": "plugin",
  "minHostVersion": 1,
  "pluginSdkVersion": 1,
  "capabilities": [],
  "entryPage": "home",
  "pages": [
    { "id": "home", "title": "模板首页", "file": "pages/home.json" }
  ],
  "dataSchemaVersion": 1
}
```

**② `pages/home.json`**（`schemaVersion: 2` 单轨页面）：

```json
{
  "schemaVersion": 2,
  "pageId": "home",
  "title": "插件模板",
  "nodes": [
    { "type": "title", "text": "你好，插件开发者", "level": 1 },
    { "type": "text", "text": "宿主使用 Compose 渲染本页面，不执行任意远程 HTML 或脚本。" },
    { "type": "input", "id": "name", "label": "你的名字", "placeholder": "请输入" },
    { "type": "button", "label": "打招呼",
      "action": { "type": "host", "actionId": "com.lifehub.plugin.template.greet" } }
  ]
}
```

**③ Kotlin 模块入口**（摘自月芽 `LunaSproutPlugin.kt` 的真实注册写法）：

```kotlin
object HelloPlugin : PluginModule {
    override val pluginId: String = "com.lifehub.plugin.template"

    override val actionHandlers: Map<String, PluginActionHandler> = mapOf(
        "com.lifehub.plugin.template.greet" to PluginActionHandler { context ->
            // context.storage 为授权后的 PluginStorage；返回值常见：
            // PluginActionResult.Refresh / Navigate(pageId, params) / Failure(msg)
            PluginActionResult.Refresh
        },
    )

    override val dataHandlers: Map<String, PluginPageDataHandler> = mapOf(
        // 仅动态数据页（recordList/metrics 等节点）需要；纯静态页面可整个省略。
        dataSourceKey(pluginId, "hello_home") to PluginPageDataHandler { context ->
            TODO("返回 PluginDataResult；字段与限额见 docs/api.md")
        },
    )
}
```

provider 与宿主的绑定（`XxxApkProvider` + 三个静态元数据）不需要手写理解，直接从月芽 `apk/` 模块整体拷贝改名。

## 5. 可用 API

### 存储 `PluginStorage`

| 方法 | 说明 |
|---|---|
| `insert / update / get / list / delete` | 集合级 KV-JSON 存储，参数化查询，按插件隔离 |
| `transaction(block)` | 事务（默认实现向后兼容） |

限额：**单记录 64 KiB、单集合 5000 条、分页上限固定**；超限返回结构化错误。完整契约见 [api.md](api.md)。

### Action 与 Data

- 在 `PluginModule` 中注册 `PluginActionHandler` / `PluginPageDataHandler`；页面 JSON 中所有 `host` action 与 `sourceId` 必须有对应注册，否则校验报错。
- 改变视图状态的动作（翻月、筛选、排序）应返回 `PluginActionResult.Navigate(pageId, 新参数)`——数据源参数来自页面导航参数，不是实时输入值。
- 单页面动作 **≤ 3**（`leadingAction` 不计入）；列表滑动动作的阈值可经 schema 的 `swipePositionalThreshold` / `swipeVelocityThreshold` 自定义。

### 宿主设备服务（APK 插件可调用）

`notify`（通知）、`insertCalendarEvent`（日历写入）、`capturePhoto`（系统相机）、`qrScanSupported`（扫码页探测）、`shareFile`（宿主代发系统分享面板）。调用方必须是已发现、已启用且被授权对应能力（`notification.send` / `calendar.write` / `device.camera` / `ui.action`）的插件；扫码能力 `device.scan` 在插件返回 `RequestQrScan` 时由宿主页面校验；宿主按调用方包名 + 能力代理校验。插件进程没有可见 Activity，分享文件必须走 `shareFile`，不能自行 `startActivity` 启动分享面板。见 [api.md 第 9 节](api.md#9-宿主设备服务apk-插件)。

**定时通知**（`notification.schedule` 能力，SDK 1.4.2 起）：插件实现 provider 方法 `schedule`（返回 `PluginSchedule(enabled, nextRunAt)`）与 `scheduledTask`（入参 `PluginScheduledTaskRequest(firedAt)`，返回通知内容与下次触发时间），宿主负责排闹钟、开机重建与发送通知；插件保存提醒设置后调用宿主 `scheduleSync` 重新排程。插件进程不常驻，也不自行发通知。

**局域网双人联机**（`network.lan` 能力，随宿主新版 SDK 提供）：插件通过宿主 `lanHostStart` / `lanClientJoin` / `lanSend` / `lanStatus` 等方法创建或加入热点/局域网 WebSocket 会话，宿主通过 provider 方法 `lanEvent` 回调 `PluginLanEventRequest`，插件返回 `PluginLanEventResponse(outbound, refreshSourceIds)` 完成定向推送与页面刷新。插件不持有网络权限，不解析游戏业务；详细限制与事件类型见 [插件 API 参考第 9 节](api.md#9-宿主设备服务apk-插件)。

### AI 工具（可选）

manifest 的 `aiTools` 声明 + 独立 `ai_tools.json`（≤ 64 KiB）；命名空间 `pluginId__toolName`；标注 `read_only` / `MUTATE` / `DESTRUCTIVE`；**默认拒绝**，用户在宿主 AI 设置中逐级开启；写操作每次执行前有确认卡片。见 [ai-plugin-tools.md](ai-plugin-tools.md) 与 [ADR-0011](decisions/0011-ai-tool-isolation.md)。

### 主页小组件 / 全局搜索 / 快捷创建

以 manifest 声明 `summary` / `progress` / `list` / `quick_actions` 等模板类型与数据源，宿主统一渲染；搜索数据由宿主聚合。见 [home-widget-schema-v1.md](home-widget-schema-v1.md)。

## 6. 硬限制与红线

| 项 | 限制 |
|---|---|
| 单次 provider 响应 | 512 KiB（超限升级协议 v2 分片，单次传输 ≤ 32 MiB） |
| 备份单文件 | 512 KiB，超限明确报错，禁止静默截断 |
| 单页面动作 / 指标 | ≤ 3 / ≤ 5 |
| `badge` / `progressLabel` / `progress` | ≤ 24 字符 / ≤ 80 字符 / 0–1 有限值 |
| calendar 节点 | 最多 42 天、单日 ≤ 2 条标记、仅主题 tone 不可自定义颜色 |
| 未知节点 | 降级为占位提示，不整页失败；结构错误仍报错 |
| 正则校验 | 禁止嵌套量词、反向引用、量词修饰 alternation（ReDoS） |

**安全红线**：

- 日志与错误文案不输出金额、任务内容、备注正文、口令；不把服务端原始响应透传给用户或模型。
- 金额用最小货币单位 `Long`，禁止浮点。
- 不读取其他插件数据，不绕过宿主存储与能力代理。
- 不提交 keystore、口令、token；签名只走 Secrets 或本机 Gradle 属性。
- 不改变 `dataSchemaVersion` / 集合名 / payload 字段，除非配套迁移与回滚测试。
- `plugin-api` 不依赖 Android API；Android 相关代码放 `plugin-runtime` 或插件 APK 模块。

## 7. 验证闭环

```powershell
# 1. 单元测试 + 包自检（dev-harness 校验本插件 manifest/页面/资源）
.\gradlew.bat testDebugUnitTest

# 2. 调试 APK
.\gradlew.bat :plugins:<x>-apk:assembleDebug

# 3. 真机：先装宿主，再装插件
#    宿主从 https://github.com/moke2585/lifehub/releases 下载 app-release.apk（仅 arm64-v8a）；
#    联调也可本地构建宿主 debug 包（com.lifehub.app.debug，可与 Release 宿主并存）。
adb install -r app-release.apk          # 宿主
adb install -r apk/build/outputs/apk/debug/<x>-apk-debug.apk   # 你的插件
#    同一 pluginId 换签名重装前先卸载旧包。

# 4. 排查白屏 / 插件不显示 / 校验失败：宿主日志统一走 LifeHub tag
adb logcat -s LifeHub
#    关注：插件发现与注册、schema 校验拒绝原因、迁移与 apk_plugin_transfer 分片事件。

# 5. 单包深度校验（可选；需本地克隆宿主仓库，日常开发用步骤 1 的自检即可）
.\gradlew.bat :dev-harness:run --args="path\to\plugin"   # 在宿主仓库执行
```

页面文件直接编辑 `pages/<pageId>.json`（`schemaVersion: 2`）即可，无需再维护双轨回退文件。

## 8. 发布（第一方）

1. `manifest.version` 与 `apk/build.gradle.kts` 的 `versionName` 一致，发布前提升 `versionCode`。
2. 推送 `v*` 标签 → 仓库 release.yml 独立构建签名 APK（需 4 个签名 Secrets；第三方用自备密钥，见第 3 节），上传 APK + `.sha256` + `plugin-release.json` 到 GitHub Release。
3. 索引仓库 `scan.yml` 扫描后自动开 PR → 维护者按模板审核 → 合并 → `sign.yml` 在 `index-signing` 环境审批签名 → App 市场可见。
4. 索引中每个 `pluginId` 只保留最新版本；每表最多 200 条。

## 9. 第三方插件收录（索引 PR 规定）

第三方插件与第一方走**同一条索引通道**：发布 Release → 进入索引 PR → 人工审核 → 签名上架。扫描工作流不会自动合并任何条目。

**收录前提**：

1. 插件源码仓库公开（`repo` 字段必须 HTTPS 且可访问）。
2. 产物发布在 GitHub Release（`url` 必须是 Release 资产的 HTTPS 直链）。
3. APK 使用正式签名且可验证（`signerSha256` 为证书 SHA-256；`.lhplugin` 需 ECDSA P-256 `manifest.sig`）。
4. 遵守本指南第 6 节全部红线；涉及隐私敏感能力（日历、通知、相机、AI）需在 README 中说明用途与数据边界，参照 [ADR-0007](decisions/0007-third-party-distribution.md) 的合规边界。

**PR 要求**（提交到 [lifehub-plugin-index](https://github.com/moke2585/lifehub-plugin-index)）：

- 方式 A：把插件仓库加入 `scripts/sync_releases.py` 的扫描列表，由 `scan.yml` 自动生成条目并开 PR（推荐）。
- 方式 B：直接提交 `registry.json` 条目变更，并在 PR 描述中给出 Release 链接、SHA-256 与签名者指纹供复核。
- 条目必须通过 `python3 scripts/validate.py`：`pluginId` 反向域名且全表唯一；`version` 语义化；`sha256`/`signerSha256` 为 64 位小写十六进制；`url`/`repo` 必须 HTTPS；`capabilities` 非空、不重复、与 manifest 一致；`artifactType` 为 `apk`（必填 `applicationId`/`versionCode`）或 `lhplugin`（`applicationId` 必须等于 `pluginId`）；**不接受未知字段**。
- 审核清单（维护者）：来源可信、哈希与 Release 资产一致、签名者连续、能力最小化、隐私/许可证说明、版本不降级。
- 合并后由 `sign.yml` 签名；**未签名的索引 App 拒绝采用**。签名私钥仅存于 `index-signing` 环境审批，任何人不得提交私钥。

## 10. 提交与 PR 通用规定

- Commit 格式：`[type]: 中文描述`，type ∈ `feat / fix / chore / docs / refactor / test / build / ci / perf / revert`；禁止 `update`、`修改`、`fix bug` 这类标题。
- **一个提交只做一件事**；宿主、各插件、索引仓库互相独立，**不跨仓库混提交**。
- 分支约定（仅第一方仓库）：工作分支 `develop`，验证后快进合并到 `main`；**第三方插件仓库无此要求**，用自己的默认分支即可。任何仓库都禁止 `git push --force` 覆盖 main、禁止绕过分支保护。
- 提交前必须完成第 7 节验证闭环；涉及协议/迁移/备份/市场的改动需在 PR/提交说明中写明真机验证结果。
- 协议版本、数据 schema、备份格式、签名体系、新增 Android 权限的变更，**先开讨论/ADR 再动手**。
- 所有仓库提供 `CLAUDE.md` 与 `AGENTS.md`；AI 协作改动必须遵守其修改流程与禁止事项。

## 11. 给 AI 助手的喂文档顺序

1. 本文件（全量）→ 2. 新仓库 `CLAUDE.md` + `AGENTS.md` → 3. 宿主 [plugin-development.md](plugin-development.md) → 4. 宿主 [api.md](api.md) → 5. 月芽仓库的 `manifest.json` + 一个页面 JSON + 插件入口类（few-shot）→ 按场景补充 [plugin-schema-v2.md](plugin-schema-v2.md)、[apk-plugin-v1.md](apk-plugin-v1.md)、[ai-plugin-tools.md](ai-plugin-tools.md)、[backup-format.md](backup-format.md)。

## 12. 延伸阅读（远端地址）

正文中的相对链接在 GitHub 网页与本地仓库内均可跳转；若本文件被单独分发，请使用下列远端地址：

| 文档 | 地址 |
|---|---|
| 宿主 README | <https://github.com/moke2585/lifehub/blob/main/README.md> |
| 插件开发指南 | <https://github.com/moke2585/lifehub/blob/main/docs/plugin-development.md> |
| API 字典 | <https://github.com/moke2585/lifehub/blob/main/docs/api.md> |
| APK 插件契约 | <https://github.com/moke2585/lifehub/blob/main/docs/apk-plugin-v1.md> |
| 页面 schema v2 / v1 | <https://github.com/moke2585/lifehub/blob/main/docs/plugin-schema-v2.md> / [v1](https://github.com/moke2585/lifehub/blob/main/docs/plugin-schema-v1.md) |
| 主页小组件 schema | <https://github.com/moke2585/lifehub/blob/main/docs/home-widget-schema-v1.md> |
| AI 插件工具契约 | <https://github.com/moke2585/lifehub/blob/main/docs/ai-plugin-tools.md> |
| `.lhplugin` 规范 | <https://github.com/moke2585/lifehub/blob/main/docs/lhplugin-v1.md> |
| 备份格式 | <https://github.com/moke2585/lifehub/blob/main/docs/backup-format.md> |
| 索引规范 | <https://github.com/moke2585/lifehub/blob/main/docs/plugin-index-v1.md> |
| 隐私说明 | <https://github.com/moke2585/lifehub/blob/main/docs/privacy.md> |
| ADR 目录 | <https://github.com/moke2585/lifehub/blob/main/docs/decisions/README.md> |
| └ 0004 数据生命周期 / 0007 第三方分发 / 0011 AI 工具隔离 / 0016 SDK 独立发布 | 同目录下 `0004-*` / `0007-*` / `0011-*` / `0016-*.md` |
| 索引仓库说明（含第三方收录） | <https://github.com/moke2585/lifehub-plugin-index> |
