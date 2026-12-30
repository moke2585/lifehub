# CLAUDE.md — LifeHub 宿主

本文件供 AI 助手快速理解仓库。开始修改前，同时阅读 `README.md`、`docs/plugin-development.md`、`docs/api.md` 与 `docs/apk-plugin-v1.md`。

## 项目定位

LifeHub 是一个 Android 插件化生活聚合宿主（Kotlin + Jetpack Compose Material3）。宿主负责插件发现、能力授权、声明式与离线沙箱页面渲染、私有存储、后台环境音/专注守护/悬浮窗服务、加密备份、插件市场与安全隔离；业务插件（记账、任务清单、旅迹、月芽、心迹手账、玩趣、番茄钟）由同级独立仓库以 headless APK 分发，宿主 APK 不内置业务插件。

- 包名：Release `com.lifehub.app`，Debug `com.lifehub.app.debug`
- minSdk 26，targetSdk/compileSdk 36；Release 仅 `arm64-v8a`
- 插件 SDK v1，页面 schema v2（纯 v2 单轨，兼容 v1），APK 协议 v2（兼容 v1），宿主设备服务协议 v1

## 仓库拓扑

```text
lifehub/                    本仓库：宿主、plugin-api、plugin-runtime、dev-harness
../lifehub-plugin-ledger/   记账插件（共享库 + apk 模块）
../lifehub-plugin-memo/     任务清单插件（共享库 + apk 模块）
../lifehub-plugin-travel/   旅迹插件（共享库 + apk 模块）
../lifehub-plugin-lunasprout/ 月芽插件（共享库 + apk 模块）
../lifehub-plugin-mindtrace/ 心迹手账插件（共享库 + apk 模块）
../lifehub-plugin-playfun/  玩趣小游戏合集插件（21 款游戏，共享库 + apk 模块）
../lifehub-plugin-pomodoro/ 番茄钟专注插件（星露谷田园风 + 白噪音/悬浮窗，共享库 + apk 模块）
../lifehub-plugin-index/    索引 registry.json 与签名
```

`settings.gradle.kts` 不再引入插件目录（ADR-0016）：宿主把插件契约发布为 Maven 构件，插件仓库独立构建。单独签出本仓库即可完成宿主的构建、测试与发布。

## 构建环境

- JDK 17；Android SDK `platforms;android-36`、`build-tools;35.0.0+`
- `local.properties` 写 `sdk.dir`，不要提交
- 中文路径已通过 `android.overridePathCheck=true` 放行；Kotlin 使用 in-process 编译
- 本机低内存时：

```powershell
$env:JAVA_HOME="C:\path\to\jdk-17"
.\gradlew.bat --% :app:assembleDebug -Dorg.gradle.jvmargs=-Xmx1024m
```

## 模块

| 模块 | 作用 |
|---|---|
| `:app` | 宿主 UI、注册表、市场、备份、页面渲染 |
| `:plugin-api` | 插件契约、页面/数据模型、APK 协议、宿主设备服务协议、分片、备份快照 |
| `:plugin-runtime` | `PluginModule`、存储工具、ZIP 读取/验签、`ApkTransferStore` |
| `:plugin-testing` | 测试内存存储与 `PluginContractAuditor` 契约/限额静态审计器 |
| `:dev-harness` | 插件包校验与生命周期模拟 |
| `tools/webstage-dev/` | 本地 WebStage 模拟器、无头三端巡检（`audit.mjs`）、美术品质审计（`art-audit.mjs`）、JS 物理 AI 平衡评估（`balance-audit.mjs`）与真机热重载（`dev-device.ps1`） |
| Maven 构件 | `plugin-api`/`plugin-runtime`/`plugin-testing`/`dev-harness` 随宿主发布（`lifehubSdkVersion`），插件仓库独立构建（ADR-0016） |

## 关键文件

| 文件 | 作用 |
|---|---|
| `app/src/main/java/com/lifehub/app/LifeHubApplication.kt` | 依赖装配、插件源、迁移器、备份桥 |
| `.../plugin/PluginRegistry.kt` | 发现、去重、状态、生命周期 |
| `.../plugin/PluginActionDispatcher.kt` | action 授权与分发；APK 优先走 provider |
| `.../plugin/PluginDataDispatcher.kt` | data 授权、分发与限额校验 |
| `.../plugin/apk/ApkPluginPackageSource.kt` | APK 发现、provider 调用、分片合并、备份 |
| `.../host/HostApiProvider.kt` | 宿主设备服务 provider：摄像头、通知、日历、分享文件、局域网联机 |
| `.../host/HostCameraActivity.kt` | 系统相机中转与结果回传 |
| `.../host/media/HostAmbientAudioService.kt` | 后台多轨白噪音/环境音播放与前台保活服务 |
| `.../host/media/PluginUserMediaStore.kt` | 插件隔离的用户自定义音频导入存储 |
| `.../host/focus/HostFocusGuard.kt` | 强制专注防打扰（DND 权限与专注守护） |
| `.../host/overlay/HostOverlayManager.kt` | 系统悬浮窗管理与防误触/状态同步 |
| `.../render/PluginWebStageView.kt` | 离线沙箱 `webStage` 渲染、`window.LifeHub` JSBridge、跨配置变更防重载复用与媒体/专注/悬浮窗桥接 |
| `.../render/DebugWebStageHotReload.kt` | Debug 专用的本机 `127.0.0.1` WebStage 秒级热重载 |
| `plugin-api/.../PluginDataValidator.kt` | 宿主与单测同源的数据限额校验器（含 `webPayload` 256 KiB 与 `fieldValues` 500 字符校验） |
| `plugin-testing/.../PluginContractAuditor.kt` | 无头插件契约、资产存在性与宿主同源限额静态审计器 + Fixture 导出 |
| `app/src/test/.../PluginPageJvmTestHarness.kt` | 原生 Compose 插件页 Robolectric JVM 像素渲染、真实 `art/` 挂载与语义树无障碍审计 |
| `plugin-api/.../PluginHostProtocol.kt` | 宿主设备服务协议 v1 常量与请求模型 |
| `.../plugin/apk/LedgerApkMigration.kt` | 记账旧库迁移 |
| `.../plugin/apk/TravelApkMigration.kt` | 旅迹旧库迁移 |
| `.../plugin/apk/TravelLegacyMigration.kt` | 旅迹 v1/v2 → v3 数据迁移 |
| `.../backup/PluginBackupManager.kt` | 加密备份、externalPayload、旧备份桥接 |
| `.../market/MarketplaceViewModel.kt` | 市场条目、安装、迁移触发 |
| `plugin-api/.../PluginApkProtocol.kt` | APK 协议 v2 常量 |
| `plugin-api/.../PluginApkTransfer.kt` | 分片计算与 SHA-256 校验 |
| `plugin-runtime/.../apk/ApkTransferStore.kt` | provider 侧分片文件存储 |

## 插件运行时要点

### 三种形态

1. **内置声明式**：assets 插件，代码编译进宿主；当前只保留示例插件，业务插件不内置。
2. **`.lhplugin`**：ZIP + `manifest.sig`，ECDSA P-256，导入后原子安装。
3. **APK 插件**：独立 Application + `ContentProvider`，宿主 `ContentResolver.call`；插件自有 SQLite。

### APK 协议 v2

- 方法：`version`、`manifest`、`page`、`action`、`data`、`exportBackup`、`importBackup`、`chunk`、`chunkDone`。
- 单次 Binder 载荷 512 KiB；大响应由 provider 写 cache，宿主按 256 KiB 分片拉取，SHA-256 校验，单次传输上限 32 MiB。
- 宿主 `isCompatible(1..2)`；memo/ledger/lunasprout 返回 v1，travel 返回 v2。
- `PluginActionDispatcher`/`PluginDataDispatcher` 对 `EXTERNAL_APK` **优先走 provider**，不能回落到同 ID 内置 handler。
- 未安装插件不再保留首页占位；`ApkPluginPackageSource.placeholders()` 返回空。

### 宿主设备服务

- 插件通过发现 action `com.lifehub.host.apk.PROVIDER` 找到 `HostApiProvider`，调用 `notify`、`insertCalendarEvent`、`capturePhoto`。
- 宿主按 `callingPackage` 反查已发现的 APK 插件，再经能力代理校验 `notification.send`、`calendar.write`、`device.camera`。
- 摄像头由 `HostCameraActivity` 调起系统相机，通过插件传入的 mutable `PendingIntent` 回传 cache 图片 URI；宿主不申请 `CAMERA`。
- 通知与日历分别依赖 `POST_NOTIFICATIONS`、`READ_CALENDAR`/`WRITE_CALENDAR`，启用插件确认能力后请求。

### 迁移

- 记账：宿主旧库 `entries`/`entries_trash`/`budget`/`categories` → APK。
- 旅迹：`travel_places`/`travel_ratings`/`travel_reviews`，先经 `TravelLegacyMigration` 升到 v3 再导入。
- 迁移按 APK `firstInstallTime` 幂等；卸载重装会重新迁移。
- 迁移失败保留旧库，但宿主已无内置回退；不要写入空快照。

## 市场与索引

- `PluginIndexRepository`：网络 → 有效缓存 → 内置快照；ETag/304。
- `registry.sig` 为 ECDSA P-256，签名载荷 `"lifehub-index-v1\n<registry.json SHA-256>"`。
- APK 安装校验：SHA-256、applicationId、versionName、versionCode、证书 SHA-256、签名者连续、禁止降级。
- `PackageInstaller` 状态 `PendingIntent` 在 Android 12+ 必须 mutable；receiver 显式、`exported=false`。

## 测试与验证

```powershell
.\gradlew.bat :app:testDebugUnitTest
.\gradlew.bat :app:lintDebug
.\gradlew.bat :dev-harness:validatePlugins
```

本地无头可视化/体验回归工作流（详见 `tools/webstage-dev/README.md`）：
- 原生 Compose 插件页 JVM 多视口 + 暗/浅色截图与无障碍审计：`.\gradlew.bat :app:testDebugUnitTest --tests "com.lifehub.app.render.LunaSproutJvmVisualAndBehaviorTest" --tests "com.lifehub.app.render.PluginPageJvmPreviewAndBehaviorTest"`
- WebStage 三端自动巡检 / 美术品质审计 / JS 物理 AI 平衡评估：`node tools/webstage-dev/audit.mjs`、`art-audit.mjs`、`balance-audit.mjs`

涉及插件协议/迁移/市场/备份的改动必须真机验证：

- `adb install -r app/build/outputs/apk/debug/app-debug.apk`
- 观察 `adb logcat -s LifeHub`：`ledger_apk_migration_done`、`travel_apk_migration_done`、`apk_plugin_transfer`。
- 卸载/重装插件验证迁移与入口行为。

## 代码约定

- 中文注释与文档；Kotlin 4 空格缩进。
- 只做最小必要改动；不要引入未要求的抽象。
- 不把业务插件代码、页面、数据模型写回宿主。
- 日志不记录金额、任务内容、评论正文或备份口令。
- 修改协议/API/备份格式时同步 `docs/api.md`、`docs/apk-plugin-v1.md`、`docs/plugin-development.md`。

## 常见陷阱

- 同 `pluginId` 同时存在内置与 APK 会冲突；当前业务插件只走 APK。
- 宿主设备服务 provider 只接受已发现插件的包名；插件在宿主注册表加载前调用会被拒绝。
- 插件仓库独立构建（ADR-0016）：SDK 版本 `lifehubSdkVersion` 修改 plugin-api/plugin-runtime 后必须随宿主发版提升；插件仓库首次构建需自己的 `local.properties`（`sdk.dir`）。
- 本机 Gradle daemon 可能 OOM；使用 `-Dorg.gradle.jvmargs=-Xmx1024m` 或 `--no-daemon --max-workers=1`。
- Debug/Release 签名不同；切换插件安装前先卸载旧包。
- 备份导入仍受 512 KiB 限制，导出已支持分片。
- 不要在 `plugin-api` 引入 Android 依赖（纯 JVM）；Android 相关分片存储在 `plugin-runtime`。

## 文档索引

- `README.md`：宿主概览
- `docs/plugin-onboarding.md`：插件开发单一入口（新人/AI 首读）
- `docs/plugin-development.md`：插件开发
- `docs/api.md`：插件 API
- `docs/plugin-schema-v1.md` / `home-widget-schema-v1.md`
- `docs/lhplugin-v1.md` / `apk-plugin-v1.md`
- `docs/backup-format.md` / `plugin-index-v1.md` / `privacy.md`
- `docs/decisions/`：ADR
- `CONTRIBUTING.md`：提交规范
- `AGENTS.md`：AI 协作约束

## 提交格式

```text
[feat]: 支持旅迹 APK 分片传输
[fix]: 修复卸载插件后首页残留占位
[docs]: 完善插件 API 文档
[chore]: 索引扫描加入旅迹仓库
```
