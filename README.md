# 生活聚合（LifeHub）

一个“一切皆插件”的 Android 生活聚合宿主。宿主负责插件发现、能力授权、声明式页面渲染、私有存储、加密备份与插件市场；业务功能以独立插件仓库分发，宿主 APK 不内置业务插件。

- 最低 Android 8.0（API 26），目标 API 36；Debug 额外支持 x86_64，Release 仅 `arm64-v8a`
- 页面声明式 + 离线沙箱双轨渲染：工具页返回页面 JSON 由宿主 Jetpack Compose 渲染；游戏/创意页支持离线沙箱 `webStage`（仅加载插件包内本地资产，默认阻断外网与跨插件访问，不执行任意远程脚本或动态 dex/so）
- 三种插件形态：内置声明式插件、`.lhplugin` 离线包、独立 APK 插件（headless provider）
- 插件市场：从签名索引发现插件，应用内下载并安装 `.lhplugin` / APK，支持缓存、离线回退与签名者展示

[![Release](https://github.com/moke2585/lifehub/actions/workflows/release.yml/badge.svg)](https://github.com/moke2585/lifehub/actions/workflows/release.yml)

## 宿主能力

- 插件注册表：发现、启用、停用、卸载、重装、版本与 SDK 兼容检查
- 能力代理：`ui.action`、`storage.private`、`device.camera`、`device.scan`、`notification.send`、`notification.schedule`、`calendar.write`、`network.lan` 在每次调用前校验声明、授权与插件状态
- 设备服务：APK 插件可通过宿主调起系统相机、发送通知、写入日历与发起受控的局域网双人联机会话，权限与数据由宿主统一管理
- 声明式与沉浸式渲染：标题、列表、表单、指标卡、柱状图、环图、行政区划地图、日历、3D 翻书阅读器（`bookReader`）、动效舞台（`motionBoard`）、离线沙箱沉浸舞台（`webStage`，支持 `256 KiB` 大载荷 `webPayload`、视口旋转/分屏防重载保活与 `backgroundHex` 无缝底色）
- 专注与媒体宿主服务：多轨后台环境音/白噪音播放与用户自定义音频导入、强制专注防打扰（DND + 锁屏常亮）、可拖拽全局悬浮窗（支持插件按状态启停）
- 存储隔离：每个插件独立 SQLite 数据库，集合/记录/载荷限额，无 SQL 透传
- 加密备份：口令加密、插件数据快照、旧备份迁移与失败回滚
- 插件市场：签名索引、ETag 缓存、离线快照、ZIP/APK 安装、SHA-256 与证书校验
- 宿主集成：全局搜索、主页小组件、快捷创建、浅色/深色/动态取色、减少动效
- AI 助手：多供应商档案一键切换、OpenAI / Anthropic / Gemini 三种消息协议、模型列表刷新、插件工具分级授权与写操作确认
- 稳定性：异常计数与自动隔离，不删除用户数据

## 仓库布局

宿主与每个插件都是同级、独立的 Git 仓库：

| 仓库 | 说明 |
|---|---|
| [lifehub](https://github.com/moke2585/lifehub) | 宿主、插件 SDK、本地测试审计工具链与文档（本仓库） |
| [lifehub-plugin-ledger](https://github.com/moke2585/lifehub-plugin-ledger) | 第一方插件仓库（记账） |
| [lifehub-plugin-memo](https://github.com/moke2585/lifehub-plugin-memo) | 第一方插件仓库（任务清单） |
| [lifehub-plugin-travel](https://github.com/moke2585/lifehub-plugin-travel) | 第一方插件仓库（旅迹） |
| [lifehub-plugin-lunasprout](https://github.com/moke2585/lifehub-plugin-lunasprout) | 第一方插件仓库（月芽） |
| [lifehub-plugin-playfun](https://github.com/moke2585/lifehub-plugin-playfun) | 第一方插件仓库（玩趣 · 21 款小游戏合集） |
| `lifehub-plugin-pomodoro` | 本地第一方插件仓库（番茄钟 · 专注与白噪音） |
| `lifehub-plugin-mindtrace` | 本地第一方插件仓库（心迹手账） |
| [lifehub-plugin-index](https://github.com/moke2585/lifehub-plugin-index) | 插件索引 `registry.json` 与签名 |

插件仓库自 ADR-0016 起独立构建：宿主把 `plugin-api` / `plugin-runtime` / `plugin-testing` / `dev-harness` 作为 Maven 构件发布（版本 = `gradle.properties` 的 `lifehubSdkVersion`，渠道为 GitHub Pages Maven 仓库），插件仓库声明 `lifehubSdkVersion` 独立编译——Git 历史互不包含，构建互不依赖。业务插件不编译进宿主 APK，安装后由 APK provider 提供页面与数据。

## 快速开始

```powershell
git clone https://github.com/moke2585/lifehub.git

cd lifehub
# local.properties（不要提交）：sdk.dir=C\:\\Android\\Sdk
$env:JAVA_HOME="C:\path\to\jdk-17"
.\gradlew.bat :app:assembleDebug
```

插件仓库独立构建，宿主开发无需克隆插件仓库。

环境要求：

- JDK 17
- Android SDK：`platforms;android-36`、`build-tools;35.0.0` 或更高
- SDK 路径写入 `local.properties`（已忽略）

调试 APK 输出在 `app/build/outputs/apk/debug/`。工程位于含中文的路径时，`gradle.properties` 已设置 `android.overridePathCheck=true` 并在 Gradle 进程内编译 Kotlin。

## 模块

| 模块 | 作用 |
|---|---|
| `:app` | 宿主：Compose 主题、插件注册表、列表/详情/页面路由、市场、备份、错误页 |
| `:plugin-api` | 插件 SDK 契约：manifest、描述符、action、页面数据、APK 协议、宿主设备服务协议、分片传输、备份快照 |
| `:plugin-runtime` | `PluginModule` 契约、存储工具、`.lhplugin` 读取与验签、APK 分片存储 |
| `:plugin-testing` | 插件单元测试内存存储与 `PluginContractAuditor` 契约静态审计器 |
| `:dev-harness` | 插件包校验与生命周期模拟工具 |
| `tools/webstage-dev/` | 本地无头提效工具链：电脑端 WebStage 模拟器、三端多视口巡检、反 AI 味美术审计、物理 AI 平衡评估与真机热重载 |
| Maven 构件 | `plugin-api` / `plugin-runtime` / `plugin-testing` / `dev-harness` 随宿主发布到 GitHub Pages Maven 仓库，供插件仓库独立构建（ADR-0016） |

## 插件运行时

### 形态

- **内置声明式**：插件代码编译进宿主，页面与 manifest 放在 `src/main/assets/plugins/<pluginId>/`。当前宿主只保留示例插件用于校验；业务插件默认不内置。
- **`.lhplugin` 离线包**：ZIP 内含 manifest、页面、资源与 `manifest.sig`（ECDSA P-256）；宿主校验结构、路径、限额与签名后原子安装。规范见 [`.lhplugin` v1](docs/lhplugin-v1.md)。
- **APK 插件**：独立应用通过自定义 intent action 暴露 `ContentProvider`，宿主经 `ContentResolver.call` 获取 manifest/page 并分发 action/data；插件使用自己的 SQLite。宿主不加载动态 dex/so。契约见 [APK 插件契约](docs/apk-plugin-v1.md)。

### APK 协议 v2

- 单次 Binder 请求/响应仍按 512 KiB 保护。
- 超过 512 KiB 的响应由 provider 写入私有 cache 并分片返回；宿主按 256 KiB 分片拉取，拼接后校验 SHA-256，单次传输上限 32 MiB。
- 协议版本为 2，宿主兼容 v1/v2 插件；v1 插件不参与分片。
- 大页面、备份导出与高清图片导出都通过同一分片通道，不需要额外文件权限。

### 宿主设备服务

APK 插件可通过宿主导出的 provider 调用摄像头、通知与日历：

- 调用方必须是已发现、已启用且已授权对应能力的插件；宿主按调用方包名与能力代理校验。
- 摄像头使用系统相机与临时 content URI 回传图片，不申请 `CAMERA` 权限。
- 通知使用宿主统一渠道；日历事件写入用户可写的本地日历账户。
- 协议、方法、请求模型与限制见 [插件 API 第 9 节](docs/api.md#9-宿主设备服务apk-插件)。

### 能力与生命周期

插件启用前展示 manifest 声明的能力与用途，用户确认后才授予。禁用、卸载或自动隔离会撤销授权；新增能力必须重新征得同意。连续异常会停用插件并撤销能力，不删除数据。设备服务能力还会在确认后请求对应的 Android 运行时权限。

## AI 助手（Hubby）

首页顶栏打开全屏对话，抽屉进入「AI 设置」；一期不新增底部 Tab。

- **多供应商档案**：可保存多套「名称 / Endpoint / 协议 / 模型 / API Key」，对话始终使用「使用中」的那一套，一键切换；内置 11 个服务商预设，也支持完全自定义。
- **三种消息协议**：OpenAI Chat Completions、Anthropic Messages、Google Gemini generateContent，共用同一套工具描述、授权与确认逻辑。
- **流式输出与停止生成**：回复边收边渲染，生成中可点「停止生成」并保留已输出文本；服务商不支持流式时自动回退到非流式。
- **对话界面**：轻量 Markdown 渲染（标题、列表、引用、代码块带语言标签与复制）、流式光标与「思考中」占位、输入栏聚焦描边；宽屏下内容列收敛到 840dp、气泡放宽到 480dp；手动上滑后停止自动跟随并出现「回到底部」。
- **图片输入**：输入栏左侧可从系统照片选择器挑选图片（每条消息最多 4 张，无需存储权限），宿主自动按最长边 1024px、JPEG 质量 80 压缩后随消息发送；OpenAI 兼容、Anthropic Messages 与 Gemini 三种协议分别适配为 `image_url`、`image` base64 块与 `inlineData`，图片会随会话持久化并在气泡中预览。模型需支持视觉输入。
- **模型列表刷新**：在编辑弹窗中请求服务商的 `{base}/models`，只读取模型 ID 后用「下拉 + 搜索」选择器点选；API Key 只走请求头，不进入 URL。
- **插件工具**：`aiTools` 独立于 `capabilities`，默认拒绝；只读工具随插件级开关放行，写工具需单独授权且每次执行前确认，确认卡片可取消并在进程重建后恢复。
- **数据边界**：API Key 使用 Android Keystore 加密并按档案隔离；Endpoint 强制 HTTPS（debug 才允许本机明文）；错误文案统一脱敏；对话与审计记录可随时清空。

契约见 [AI 插件工具契约](docs/ai-plugin-tools.md)，决策见 [ADR-0011](docs/decisions/0011-ai-tool-isolation.md)、[ADR-0012](docs/decisions/0012-ai-assistant-ux.md)、[ADR-0013](docs/decisions/0013-ai-provider-profiles.md)、[ADR-0014](docs/decisions/0014-ai-streaming.md)、[ADR-0015](docs/decisions/0015-ui-polish-and-wide-layout.md)。

## 数据与备份

- 内置与 `.lhplugin` 插件共用宿主 `PluginStorage`（每插件独立数据库、集合/记录限额、无 SQL 透传）。
- APK 插件使用自己的 SQLite；宿主备份通过 provider 的 `exportBackup` / `importBackup` 读写 `PluginDataSnapshot`。
- 备份格式 v1 使用口令加密；APK 插件快照写入 `externalPayload`，旧备份的集合数据可自动迁移，见 [备份档案格式 v1](docs/backup-format.md)。
- 插件卸载后入口与占位不再保留；重装后从插件市场安装，旧数据由插件迁移或备份恢复。

## 插件市场与索引

- 市场从 `lifehub-plugin-index` 的签名索引读取插件版本；索引由 `registry.sig`（ECDSA P-256）保护。
- 下载 APK 时边写边计算 SHA-256，校验 `applicationId`、`versionCode`、`versionName` 与证书指纹；拒绝降级与签名者变化。
- 索引只用于发现，不作为信任根；包结构与签名仍由宿主校验。
- 规范见 [插件索引 v1](docs/plugin-index-v1.md)。

## 构建与测试

```powershell
# 宿主单元测试
.\gradlew.bat :app:testDebugUnitTest

# 插件 SDK 与运行时测试
.\gradlew.bat :plugin-api:test :plugin-runtime:test

# 校验宿主内置示例插件包
.\gradlew.bat :dev-harness:validatePlugins

# lint
.\gradlew.bat :app:lintDebug
```

插件自身测试、构建与发布在各自仓库执行；宿主聚合命令仅用于联调。

## 发布

签名参数只从 Gradle 属性或环境变量读取，私钥与口令不入库：

```properties
# ~/.gradle/gradle.properties
lifehub.release.storeFile=/path/to/lifehub-release.jks
lifehub.release.storePassword=...
lifehub.release.keyAlias=...
lifehub.release.keyPassword=...
```

```powershell
.\gradlew.bat :app:checkReleasePrerequisites -PlifehubRequireReleaseSigning=true :app:assembleRelease
```

产物：`app/build/outputs/apk/release/app-release.apk`。

CI：宿主 `.github/workflows/release.yml` 构建宿主 APK，并把插件 SDK 构件发布到 GitHub Pages Maven 仓库（同版本禁止覆盖）；插件仓库各自独立构建并发布 APK；索引仓库 `scan.yml` 扫描 Release 开 PR，合并后 `sign.yml` 在 `index-signing` 环境签名 `registry.json`。需要配置 `LIFEHUB_KEYSTORE_BASE64`、`LIFEHUB_RELEASE_STORE_PASSWORD`、`LIFEHUB_RELEASE_KEY_ALIAS`、`LIFEHUB_RELEASE_KEY_PASSWORD`。

## 文档

| 文档 | 内容 |
|---|---|
| [docs/plugin-onboarding.md](docs/plugin-onboarding.md) | **插件开发单一入口**：项目地图、可用 API、硬性规则、验证发布与 PR 规定（新人/AI 从这里开始） |
| [docs/plugin-development.md](docs/plugin-development.md) | 插件开发指南：形态、结构、动作、数据、测试与发布 |
| [docs/api.md](docs/api.md) | 插件 API：manifest、action、页面数据、存储、APK 协议、宿主设备服务、限额 |
| [docs/plugin-schema-v1.md](docs/plugin-schema-v1.md) | 页面 schema v1 |
| [docs/plugin-schema-v2.md](docs/plugin-schema-v2.md) | 页面 schema v2（双轨、pane、cardList 等 v2 节点） |
| [docs/home-widget-schema-v1.md](docs/home-widget-schema-v1.md) | 主页小组件 schema v1 |
| [docs/lhplugin-v1.md](docs/lhplugin-v1.md) | `.lhplugin` v1 规范 |
| [docs/apk-plugin-v1.md](docs/apk-plugin-v1.md) | APK 插件契约、分片传输与宿主设备服务 |
| [docs/backup-format.md](docs/backup-format.md) | 备份档案格式 v1 |
| [docs/plugin-index-v1.md](docs/plugin-index-v1.md) | 插件索引、签名与缓存规则 |
| [docs/privacy.md](docs/privacy.md) | 隐私、数据与能力说明 |
| [docs/ai-plugin-tools.md](docs/ai-plugin-tools.md) | AI 插件工具契约：manifest 声明、授权、provider 协议与限额 |
| [docs/plans/0013-ai-harness-plan.md](docs/plans/0013-ai-harness-plan.md) | AI Harness 实施计划与执行记录 |
| [tools/webstage-dev/README.md](tools/webstage-dev/README.md) | 本地多层级提效、Compose JVM 渲染回归、美术审计与游戏难度评估工作流 |
| [docs/release-checklist.md](docs/release-checklist.md) | 发布检查表与真机回归矩阵 |
| [docs/decisions](docs/decisions/README.md) | 架构决策记录（ADR） |
| [CONTRIBUTING.md](CONTRIBUTING.md) | 分支、提交规范与发布流程 |
| [AGENTS.md](AGENTS.md) | AI 协作约束与验证流程 |
| [CLAUDE.md](CLAUDE.md) | 项目速览与关键上下文 |

## 已知限制

- 仅支持 API 26 及以上；Release 仅打包 `arm64-v8a`。
- 插件市场仅访问签名索引与 GitHub Release 下载地址；断网时回退缓存/内置快照。
- APK 插件单次 Binder 载荷为 512 KiB；协议 v2 分片传输上限 32 MiB。
- APK 插件卸载后入口不保留；插件数据库由系统删除，旧数据需通过插件迁移或备份恢复。
- APK provider 与宿主设备服务 provider 当前按调用方包名校验，尚未启用签名级权限与证书固定。
- 设备服务的通知需要系统通知权限，日历写入需要日历读写权限；用户拒绝后对应调用会返回错误。摄像头依赖设备上的系统相机应用。
- Debug 包名为 `com.lifehub.app.debug`，Release 为 `com.lifehub.app`，可并存安装。
- Anthropic 与 Gemini 协议（含流式）尚未在真机上联调；流式输出、停止生成、工具调用与写操作确认已在真机用 OpenAI 兼容服务验证。
- AI 对话保存在应用私有存储中，进程被杀或重启后可恢复并继续对话，可在聊天页清空；卸载应用或清除应用数据后一并清除。
- AI 助手在 release 构建只接受 HTTPS Endpoint，本机明文端点（如 Ollama）仅 debug 可用。

## 设计参考与素材授权

- Material 3 使用 [Jetpack Compose Material3](https://developer.android.com/jetpack/compose/designsystems/material3)、[Material Symbols](https://fonts.google.com/icons) 与 [Material Color Utilities](https://github.com/material-foundation/material-color-utilities)（Apache 2.0）。
- 主页壁纸、插件页背景与空态插画由 SiliconFlow 文生图生成，作为静态素材内置，运行时无生成能力。
- 各插件的交互参考与地图数据授权见对应插件仓库的 README。

## 贡献

提交前请阅读 [CONTRIBUTING.md](CONTRIBUTING.md)。Commit 信息统一使用 `[type]: 内容`，例如 `[feat]: 支持旅迹 APK 分片`。
