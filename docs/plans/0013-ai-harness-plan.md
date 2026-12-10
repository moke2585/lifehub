# Plan 0013：AI Harness 与插件工具实施计划

- 状态：已完成（Phase 1–6 全部落地；多供应商档案与多协议收口见第 11 节）
- 日期：2026-12-07
- 关联：ADR-0011《AI 工具隔离、数据外发与分级授权》、ADR-0012《AI 助手交互与入口》、[AI 插件工具契约](../ai-plugin-tools.md)
- 影响范围：`plugin-api`、新增 `:ai-harness`、`:app`、memo / ledger / travel 插件、`dev-harness`
- 目标版本：宿主下一 minor（1.4.0），插件各自下一 minor

## 1. 已冻结的前提

1. `aiTools` / `aiToolsFile` 独立于 `PluginCapabilities`，不新增 `ai.tool`，不改 `PluginCapabilities.supported`。
2. AI 工具默认拒绝；只读工具需要插件级开关，写工具需要工具级授权且每次确认。
3. 插件协议保持 v1，新增 provider 方法 `aiTool`；单次参数 16 KiB、结果 64 KiB。
4. 工具描述与结果均视为不可信数据，只进入 `user` / `tool` 消息，不进入 system 指令。
5. UI 一期只做「首页顶栏入口 + 抽屉 AI 设置 + 全屏对话」，不新增底部 Tab；固定 Tab 留到只读链路验证后。
6. 助手头像与导航图标分离：全身版用于欢迎页/设置名片，头部版用于 36dp 聊天头像，`ic_hubby_ai.xml` 用于 24dp 单色导航位。

## 2. 阶段总览

```text
Phase 1  plugin-api 契约与独立校验          ← 当前
Phase 2  :ai-harness 接口与对话状态机
Phase 3  宿主授权、工具目录、执行器与 provider 桥接
Phase 4  LLM 客户端、AI 设置与聊天 UI
Phase 5  memo / ledger 只读工具与 dev-harness 契约测试
Phase 6  写工具、刷新总线、真机与旧宿主验证
```

每个阶段结束后必须满足该阶段的「退出条件」，再进入下一阶段。

## 3. Phase 1：plugin-api 契约与独立校验（已完成）

### 目标

- 让新宿主能解析 `aiTools` / `aiToolsFile`，旧宿主继续忽略。
- 提供宿主与插件共用的清单、Schema 子集与参数校验，不把 AI 错误升级为插件 `INCOMPATIBLE`。

### 交付物

- `PluginManifest` 增加：
  - `aiTools: List<PluginAiTool> = emptyList()`
  - `aiToolsFile: String? = null`
- 新增 `PluginAiTool`：`name`、`description`、`riskLevel`。
- 新增 `PluginAiToolLimits`：
  - 工具数 15
  - 索引 8 KiB
  - `ai_tools.json` 64 KiB
  - 单工具 `inputSchema` 8 KiB
  - 描述 200 字符
  - 参数 16 KiB
  - 结果 64 KiB
  - `summary` 2 KiB
- 新增 `PluginAiToolManifestValidator`：
  - 工具名 `^[a-z][a-z0-9_]{1,31}$`，插件内唯一
  - 描述非空、单行、≤200 字符
  - `riskLevel ∈ {read_only, mutate, destructive}`
  - 数量 ≤15，索引序列化后 ≤8 KiB
  - `aiTools` 非空时 `aiToolsFile` 必填且通过 `PluginPathRules`
  - 输出独立结果，不使用 `PluginIssue`，不影响插件状态
- 新增 `PluginAiToolsFileValidator`：
  - `version == 1`
  - 工具集合与 manifest `aiTools` 一一对应
  - `inputSchema` 必须是 object，≤8 KiB
  - 文件内可选 `riskLevel` 必须与 manifest 一致
  - 解析失败、集合不一致时只禁用 AI
- 新增 `PluginToolSchemaValidator`：
  - 支持契约第 5 节的 JSON Schema 子集
  - 拒绝 `$ref`、`oneOf`、`pattern` 等未支持关键字
  - `additionalProperties` 缺省按 `false`
  - 提供 `validateSchema(schemaJson)` 与 `validateArguments(schemaJson, argumentsJson)`
  - 不做默认值填充
- `dev-harness` 增加 AI 契约检查（WARNING 级别，不阻断插件本体）。

### 测试

- manifest 解析：新字段、缺省值、未知字段忽略。
- 清单校验：合法、重复名、非法名、过多、超长描述、非法风险、缺文件、非法路径、索引超限。
- 文件校验：版本错误、集合不一致、schema 非 object、riskLevel 冲突、文件超限。
- Schema 子集：合法嵌套、未支持关键字、`required` 与 `properties` 不一致、`additionalProperties: true`。
- 参数校验：对象/字符串/数字/整数/布尔/数组、必填缺失、额外字段、enum、最小值/最大值、长度、数组项。
- 旧宿主兼容：解析含 `aiTools` 的 manifest 不影响原有字段。

### 退出条件

- `:plugin-api:test` 全绿。
- `dev-harness:validatePlugins` 不因 AI 字段新增错误。
- 未修改 `PluginCapabilities.supported`。

## 4. Phase 2：`:ai-harness` 接口与对话状态机（已完成）

### 目标

- 建立不依赖 Android / Compose / `:app` 的纯 JVM 模块，承载工具契约与对话编排。

### 交付物

- `settings.gradle.kts` 增加 `:ai-harness`；模块只依赖 `plugin-api` 与序列化。
- 接口：
  - `PluginToolExecutor`：`catalog()`、`authorizedTools()`、`execute()`
  - `PluginToolDescriptor`、`PluginToolRequest`、`PluginToolResult`、`PluginToolErrorCode`
  - `PluginToolRisk`
- 对话状态机：
  - 消息序列：用户、助手、工具调用、工具结果、确认卡片
  - 每轮工具白名单只来自注入的 descriptor
  - `requestId` 生成与重试复用
  - 结果截断、错误映射、审计事件接口
- LLM 抽象：
  - `LlmClient` / `LlmMessage` / `LlmToolCall`
  - OpenAI 兼容请求体由 `:app` 适配，`:ai-harness` 不绑定厂商
- 单元测试：工具白名单、工具结果不可信、确认后执行、重复 `requestId`、结果超限、模型伪造确认无效。

### 退出条件

- `:ai-harness:test` 全绿。
- 模块不依赖 `:app`、Android SDK 或 Compose。

## 5. Phase 3：宿主授权、工具目录与执行器

### 目标

- `:app` 实现 Phase 2 接口，完成真实插件工具的安全执行链路。

### 交付物

- `AiToolGrantStore`：
  - 独立键空间，按插件保存总开关与工具名集合
  - 默认空；升级新增工具默认关闭
  - 插件禁用、卸载、隔离时清理
- `AiToolAuthorizer`：
  - 插件存在 → `ENABLED` → 未隔离 → `aiTools` 非空 → 插件级授权 → 工具级授权 → 写工具确认
  - 执行前重新读取 descriptor 与授权，防 TOCTOU
- `AiToolCatalog`：
  - 通过 `ApkPluginPackageSource.open()` 读取 `ai_tools.json`
  - 按插件版本缓存，升级失效
  - manifest 与文件不一致时只禁用该插件 AI
- `PluginToolExecutorImpl`：
  - provider `aiTool` 调用、15s/30s 超时、同插件串行
  - 参数二次校验、结果 64 KiB 截断与 `truncated`
  - 错误码映射、审计日志（不含参数/结果正文）
  - 刷新总线：写工具成功后刷新主页 Widget 与已打开页面
- `plugin-api` 增加 `METHOD_AI_TOOL` 请求/响应模型。
- `LifeHubApplication` 注入目录、授权、执行器；`PluginRegistryViewModel` 三处 `revokeAll` 旁增加 AI 授权清理。

### 测试

- 授权默认拒绝、只读/写工具分级、升级新增工具关闭、禁用/卸载/隔离清理。
- 目录缓存失效、清单/文件不一致、provider 缺失。
- 执行超时、未知工具、非法参数、结果超限、截断、重复 `requestId`。
- 同插件串行、不同插件并行。

### 退出条件

- 宿主单元测试全绿。
- 用 Fake provider 走通「目录 → 授权 → 执行 → 刷新」链路。

## 6. Phase 4：LLM 客户端、AI 设置与聊天 UI

### 目标

- 让用户能配置模型、授权插件、在对话中完成只读查询。

### 交付物

- `AiSettingsScreen`（抽屉入口）：
  - 总开关、Endpoint / API Key / 模型名
  - API Key 使用 Android Keystore；Base URL 强制 HTTPS，debug 才允许本地明文
  - 数据外发说明、清空对话/审计
  - 插件 AI 授权列表：工具名、描述、风险级别
- `AiAssistantScreen`：
  - 顶栏入口打开全屏对话
  - 空状态 Chip 只来自已授权工具
  - 工具状态胶囊：插件、工具、风险、耗时、截断/失败
  - 结果卡片 + 「去插件查看」跳转 `AppRouteKind.Page`
  - 确认卡片（写工具）带 `confirmationId`，重建后可恢复
- OpenAI 兼容 LLM 客户端：
  - 非流式首版，30s 超时
  - 工具描述与结果只进入 `user` / `tool` 消息
  - 错误文案统一脱敏
- `AppRouteKind.AiAssistant` 与返回栈、抽屉入口接入；不新增底部 Tab。

### 退出条件

- 空状态 Chip 仅显示已授权工具。
- 未授权插件不出现在工具列表，模型无法调用。
- API Key 不出现在日志、错误文案或 UI 明文回显。

## 7. Phase 5：memo / ledger 只读工具与 dev-harness

### 目标

- 用真实插件验证只读链路，优先 memo 搜索与 ledger 月度查询。

### 交付物

- memo：
  - `search_memos`（只读）
  - manifest `aiTools` + `ai_tools.json`
  - APK provider 实现 `aiTool`
- ledger：
  - `query_month_summary` / `search_entries`（只读）
  - manifest 与 `ai_tools.json`
  - APK provider 实现 `aiTool`
- `dev-harness`：
  - 校验工具清单、Schema 子集、工具集合一致性
  - 输出 AI 工具报告，不把 AI 问题升级为插件错误
- 契约测试：工具名映射、参数校验、结果截断、错误码。

### 退出条件

- 真机上完成「查本月支出」「搜备忘」两条只读对话。
- 旧宿主 1.3.0 仍能正常打开新插件。

## 8. Phase 6：写工具、刷新与发布验证

### 目标

- 验证写工具确认、幂等与刷新；完成发布前检查。

### 交付物

- memo `add_memo`（mutate）与 ledger 记账写工具（mutate）按需接入。
- 写工具确认卡片持久化、插件禁用后按钮失效。
- 刷新总线连接主页 Widget 与已打开插件页。
- 真机矩阵：
  - 旧宿主 + 新插件
  - 新宿主 + 旧插件
  - 只读查询、写操作确认、取消、重复 `requestId`
- 发布检查：隐私说明、版本号、APK 哈希、审计导出说明。

### 退出条件

- 验证矩阵全部通过。
- 文档、ADR 验证记录与发布说明更新完毕。

## 9. 非目标

- 不做系统级悬浮窗、悬浮球、通知栏快捷对话。
- 不做音频流直传、云端语音转写；一期只用系统输入法语音。
- 不做完整 JSON Schema 库、`$ref`、`pattern`、组合 schema。
- 不做多账本、跨设备同步、插件市场 AI 能力筛选。
- 不在本期支持第三方插件 `destructive` 工具默认开启。

## 10. 风险与缓解

| 风险 | 缓解 |
|---|---|
| 旧宿主把 `aiTools` 判为未知能力 | 独立字段，不进 `capabilities`；旧宿主 `ignoreUnknownKeys` |
| AI 校验拖垮插件 | 独立 validator，只禁用 AI，不产生 `PluginIssue` |
| 模型重复写 | `requestId` 幂等收据 + 每次确认 |
| 工具结果超限 | 64 KiB 截断 + `truncated`，禁止静默截断 |
| 授权与插件状态不一致 | 执行前重读 descriptor，禁用/卸载/隔离清理 |
| API Key 泄露 | Keystore、HTTPS、日志脱敏、UI 不明文回显 |
| `:ai-harness` 反向依赖 | 只依赖 `plugin-api`，`:app` 实现接口注入 |

## 11. 当前执行记录

- [x] 计划创建
- [x] ADR-0011 / ADR-0012 状态改为已接受
- [x] Phase 1：模型与限制常量
- [x] Phase 1：独立校验与 Schema 子集
- [x] Phase 1：单元测试与编译验证
Phase 1 结果：`plugin-api` 新增 `PluginAiTool`、`PluginAiToolLimits`、`PluginAiToolManifestValidator`、`PluginAiToolsFileValidator` 与 `PluginToolSchemaValidator`；`dev-harness` 增加 AI 警告检查。
`plugin-api` 97 项测试通过，`dev-harness:validatePlugins` 5/5 通过，未修改 `PluginCapabilities.supported`。下一步进入 Phase 2。
- [x] Phase 2：`:ai-harness` 模块
Phase 2 结果：新增 `:ai-harness` JVM 模块，落地 `PluginToolExecutor`、`LlmClient`、`AiChatMessage` 与 `AiConversationEngine`。已覆盖只读执行、写操作确认队列、取消、TOCTOU 复核、未知工具拒绝、结果 64 KiB 截断、摘要 2 KiB 截断与审计脱敏；16 项测试通过。下一步进入 Phase 3。
- [x] Phase 3：宿主授权与执行器
Phase 3 结果：`:app` 新增 `AiToolGrantStore`、`AiToolAuthorizer`、`AiToolCatalog`、`PluginToolExecutorImpl` 与 `AiToolRefreshBus`；`plugin-api` 增加 `METHOD_AI_TOOL` 及请求/响应模型；`ApkPluginPackageSource` 增加静态资产读取与 `callAiTool`；`LifeHubApplication` 完成注入，插件禁用、卸载、隔离三处清理 AI 授权。已覆盖默认拒绝、只读/写工具分级、风险不一致、目录版本缓存、参数二次校验、15s/30s 超时、未知工具、64 KiB 截断、审计脱敏、同插件串行、不同插件并行与刷新总线；App 侧 30 项测试通过，`plugin-api` 97 项测试通过，`dev-harness:validatePlugins` 5/5 通过。下一步进入 Phase 4。
- [x] Phase 4：LLM 与 UI
Phase 4 结果：`:app` 新增 `AiSettingsStore`、`KeystoreAiSecretStore`、`AiAuditStore`、`OpenAiCompatibleLlmClient`、`AiAssistantViewModel`、`AiSettingsViewModel` 与 `AiAssistantScreen`、`AiSettingsScreen`；首页顶栏增加 Hubby 入口，抽屉增加 AI 设置入口，根路由新增 `AiAssistant` / `AiSettings`，不新增底部 Tab。API Key 使用 Android Keystore AES/GCM 加密，界面只显示「已保存」；Endpoint 强制 HTTPS，仅 debug 允许本机明文；LLM 非流式 30s 超时，错误文案脱敏且不含 Key。空状态 Chip 来自 `authorizedTools()`，写操作使用带 `confirmationId` 的确认卡片。新增 14 项测试（Endpoint 规则 6、LLM 客户端 8），连同 Phase 2/3 共 60 项通过。下一步进入 Phase 5。
- [x] Phase 5：memo / ledger 只读工具
Phase 5 结果：memo 增加 `search_memos`，ledger 增加 `query_month_summary` / `search_entries`，均为 `read_only`；两个插件补充 manifest `aiTools` / `aiToolsFile` 与 `ai_tools.json`，APK provider 实现 `aiTool`（协议版本、requestId、schema 与会话参数二次校验，schema 直接读取 `ai_tools.json`）。插件版本升至 memo 1.2.1、ledger 1.9.1，APK versionCode 分别为 4 / 6。`dev-harness` 输出 `ai tools` 报告并继续把 AI 问题降级为 warning。新增 memo 7 项、ledger 8 项契约测试，两个插件既有 83 项测试无回归；`dev-harness:validatePlugins` 5/5、errors=0、warnings=0，两个 debug APK 构建成功且包含 `ai_tools.json`。真机「查本月支出」「搜备忘」对话因当前无连接设备暂未执行，待补验证。下一步进入 Phase 6。
- [x] Phase 6：写工具与发布验证
Phase 6 结果：memo 增加 `add_memo`，ledger 增加 `add_entry`（均为 `mutate`），插件侧校验 `confirmed` 并用 `requestId` + 24 小时幂等收据避免重复写入；成功后返回 `memo_entries/memo_summary` 或 `ledger_entries/ledger_summary/ledger_insights` 刷新源。插件版本升至 memo 1.2.2、ledger 1.9.2，APK versionCode 分别为 5 / 7。宿主新增 `AiConfirmationStore`（SharedPreferences，24 小时 TTL）与引擎 `restoreConfirmation()`：进程重建后恢复确认卡片，确认只执行本次工具调用且复用原 `requestId`；插件禁用、隔离或工具下架后确认按钮失效并提示。刷新总线通过 `PluginRegistryViewModel.aiRefreshTokens` 接入主页 Widget 与已打开插件页。发布检查写入 `docs/ai-plugin-tools.md` 第 13 节，ADR-0011 验证记录已更新。测试：会话引擎 19 项、memo AI 11 项、ledger AI 12 项、插件既有 83 项、宿主 44 项全部通过；`dev-harness:validatePlugins` 5/5、0 告警；debug APK SHA-256：memo `38702C8CB91309831B21633E7EE1A0B85C8CE22AEC92F0FB28423DD1307150DD`，ledger `78F438C8D08294558F58F2970DC6F449AA2C99F03F8C68A52900545DA55CF0F9`。真机（Samsung SM-X610，Android 16）已通过本地 OpenAI 兼容 mock（`adb reverse` + debug 明文端点）验证：`search_memos` 只读查询、memo/ledger 写确认执行、取消不落库、插件停用后确认按钮 `enabled=false` 并提示、刷新后 Widget 与插件页数据更新；旧宿主 1.3.0（HEAD 构建）可识别并打开新插件，新宿主可打开旧版 ledger 1.8.0 且 AI 授权列表为空。为让 debug 本地端点可用，新增 `app/src/debug/AndroidManifest.xml` 开启 cleartext，release 不受影响。旧宿主 1.2.4 不支持 APK 静态发现，未作为兼容基线。真机复测同时修复聊天页键盘遮挡：`MainActivity` 增加 `windowSoftInputMode="adjustResize"`，对话页保留 `imePadding()`；键盘展开时顶栏、空状态与输入框均可见，键盘弹出状态下发送消息可正常渲染。
- [x] 收口：多供应商档案、多协议、界面美化与文档状态
收口结果：新增 `AiProviderProfile` / `AiWireFormat` 与 11 个服务商预设；`AiSettingsStore` 改为多档案 + 激活切换并迁移旧单配置，`AiSecretStore` 按档案隔离 Key（旧 Key 由 `default` 档案继续读取）；新增 `AnthropicMessagesLlmClient`、`GeminiLlmClient`、`RoutingLlmClient` 与 `AiModelCatalog`（请求 `{base}/models` 刷新模型列表，Key 只走请求头）；设置页改为供应商卡片 + 编辑弹窗 + 模型点选，聊天页重做气泡、工具卡片、确认卡片参数表与输入栏，并重绘 `ic_hubby_ai.xml`。同步新增 [ADR-0013](../decisions/0013-ai-provider-profiles.md)，契约升为 v1.0，ADR-0011/0012 验证记录、privacy 与 README 已更新。宿主 249 项单测通过，`:dev-harness:validatePlugins` 5/5、errors=0、warnings=0。
收口遗留：Anthropic Messages 与 Gemini 协议尚未真机联调；宿主版本号按要求保持 1.3.0，发布时再升到目标版本 1.4.0。
收口真机复验（2026-12-09，Samsung SM-X610 / Android 16，本机 OpenAI 兼容 mock + `adb reverse`）：旧单配置迁移为 `default` 档案、多档案新增/切换/删除与「使用中」删除保护、模型列表刷新与点选、对话气泡与写工具确认卡片（含取消）均通过。复验中发现编辑弹窗保存时丢失刷新后的模型列表，已在 `ProviderEditorDialog.draft()` 补上 `models` 并重新安装复验通过；同时发现改完 `strings.xml` 后若沿用旧编译产物会出现资源 ID 错位（首页标题显示 `LifeHub %1$s`），清理重编后恢复正常。
收口真机复验（真实服务）：配置硅基流动 `Qwen/Qwen2.5-72B-Instruct` 后，模型列表刷新返回 91 个模型，多轮对话正常，只读工具 `search_memos` 被模型调用并把结果回传后生成最终回复；写工具 `add_memo` 经确认卡片执行成功（64 ms），随后用 `search_memos` 回读到同一任务 ID，首页「今日任务」小组件随刷新总线更新；Anthropic Messages 与 Gemini 协议仍未真机联调。
