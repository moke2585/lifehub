# ADR-0013：AI 供应商档案与多协议适配

- 状态：已接受（2026-12-09 评审通过，随 [Plan 0013](../plans/0013-ai-harness-plan.md) 收口实施）
- 日期：2026-12-09
- 责任人：项目维护者
- 相关：[ADR-0011](0011-ai-tool-isolation.md)、[ADR-0012](0012-ai-assistant-ux.md)、[AI 工具契约](../ai-plugin-tools.md)
- 影响范围：`:app` 的 AI 设置、LLM 客户端与密钥存储；`:ai-harness` 不变

## 背景

[ADR-0011](0011-ai-tool-isolation.md) 与 [ADR-0012](0012-ai-assistant-ux.md) 落地后，AI 设置页只有一套「Endpoint + API Key + 模型名」。实际使用中有三个问题：

1. 用户会同时持有多个服务商账号（硅基流动、DeepSeek、OpenAI、Anthropic、Gemini 等），换服务必须逐字段重填，Key 也容易填错到另一家的 Endpoint 上。
2. 模型 ID 变化快，硬编码预设很快过期；用户不知道当前 Key 能用哪些模型。
3. 部分服务商不是 OpenAI 兼容协议（Anthropic Messages、Gemini generateContent），只能放弃或让用户自建中转。

参考 cc-switch 的「多供应商卡片 + 一键切换 + 模型列表」形态，本 ADR 冻结宿主侧的供应商档案模型与协议适配边界；工具授权、数据外发与确认卡片仍按 ADR-0011/0012 执行，不随协议变化。

## 决策

### 1. 多档案 + 单一激活档案

- 新增 `AiProviderProfile`：`id`、`name`、`baseUrl`、`model`、`wireFormat`、`presetId`、`models`（最近一次刷新的模型列表缓存）。
- `AiSettingsStore` 保存档案列表与当前激活档案 ID；对话始终使用激活档案。
- 最多 12 个档案；名称 ≤ 24 字符、模型名 ≤ 128 字符，档案 ID 匹配 `^[a-z0-9][a-z0-9_-]{1,31}$`。
- 旧版单配置在首次读取时迁移为 ID 为 `default` 的档案，名称取匹配到的预设名，否则为「默认配置」；用户已有开关与配置不变。
- 正在使用且仍有其它档案时不允许删除，需先切换；删除档案同时清除其 API Key。

### 2. API Key 按档案隔离

- `AiSecretStore` 改为按档案 ID 存取，仍使用 Android Keystore 的 AES/GCM 加密后写入 SharedPreferences。
- 迁移生成的 `default` 档案继续读取旧版无前缀键，保存时改写为按档案的键并清理旧键。
- 界面只显示「已保存 Key」，输入框不回显明文；日志、错误文案与模型上下文都不包含 Key。

### 3. 三种消息协议，工具语义不变

- `AiWireFormat`：`openai_chat`、`anthropic_messages`、`gemini`。
- 三种协议共用同一套工具描述、工具白名单、确认卡片与结果截断；差异只在请求体、鉴权头与响应解析，全部留在 `:app`。
- `RoutingLlmClient` 按激活档案的协议选择客户端；总开关与配置检查只做一次。
- Anthropic 使用 `x-api-key` + `anthropic-version`，工具结果块字段为 `tool_use_id`；Gemini 使用 `x-goog-api-key` 头（Key 不进 URL），工具结果以 `functionResponse` 回传，工具调用 ID 由宿主按顺序生成。
- 连续同角色消息在 Anthropic 与 Gemini 侧合并为一条，满足协议交替要求。

### 4. 模型列表刷新

- 新增 `AiModelCatalog`：对激活或编辑中的档案请求 `{base}/models`，解析 `data[].id`（OpenAI/Anthropic）与 `models[].name`（Gemini，去掉 `models/` 前缀）。
- 只读取模型 ID，不发送任何对话内容；鉴权头按协议区分，Key 不进入 URL。
- 结果去重、排序、截断到 200 条后缓存到档案，设置页可直接点选；本机端点允许不带 Key。
- 失败只返回脱敏文案（鉴权失败、余额不足、接口不存在、限流、服务不可用等）。

### 5. Endpoint 与模型名校验

- 继续强制 HTTPS，仅 debug 构建允许本机明文地址；不允许 URL 中携带账号、查询参数或片段。
- Gemini 的模型名会进入 URL 路径，因此单独使用 `^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$` 校验，拒绝 `..` 与 `/`。
- 三种协议共用同一套脱敏错误文案（`AiLlmErrors`），不返回服务端原始响应。

### 6. 非目标

- 不做本地路由、协议互转、故障转移队列与用量统计。
- 不做流式响应、多模态输入与提示词模板市场。
- 不把模型列表用于自动选择「最优模型」，只做展示与点选。

## 理由

- 多档案把「换服务」从重填表单变成一次点击，Key 与 Endpoint 的错配风险随之下降。
- 按档案隔离 Key 让删除/切换不会牵连其它服务，也保留了旧版本升级路径。
- 协议适配集中在 `:app`，`:ai-harness` 的工具白名单、确认与截断逻辑完全复用，避免为每种协议重复实现安全边界。
- 模型列表刷新只读 ID、不发对话内容，既解决「不知道有哪些模型」，又不扩大数据外发范围。

## 后果

- `:app` 新增 `AiProviderProfile`、`AiModelCatalog`、`AnthropicMessagesLlmClient`、`GeminiLlmClient`、`RoutingLlmClient`，设置页改为档案卡片 + 编辑弹窗。
- 旧版 `ai_base_url` / `ai_model` 键只在迁移时读取；`AiSettings` 快照新增 `profileId`、`profileName`、`wireFormat`。
- 预设模型 ID 会过期，界面提供刷新入口并提示「以控制台为准」。
- 本机明文端点（Ollama）只在 debug 构建可用，release 用户需自行提供 HTTPS 端点。

## 风险与缓解

| 风险 | 影响 | 缓解 |
|---|---|---|
| 协议字段差异导致工具调用失败 | 写工具无法执行或参数丢失 | 每个协议单独单测；工具结果块与合并规则显式校验 |
| Gemini 模型名进入 URL | 路径穿越或注入 | 严格正则校验，非法直接拒绝且不发请求 |
| 模型列表接口被用于探测 | Key 泄露或配额消耗 | Key 只走请求头；只读 ID；超时 15s；响应 512 KiB 上限 |
| 档案过多导致设置页臃肿 | 可用性下降 | 最多 12 个档案；卡片只展示关键信息 |
| 预设过期误导用户 | 配置失败 | 预设只给常用模型，文案提示以控制台为准并提供刷新 |

## 备选方案

| 方案 | 结论 |
|---|---|
| 继续单配置，仅加预设下拉 | 不采用；换服务仍需重填 Key，且无法覆盖非 OpenAI 协议 |
| 在宿主内做协议互转/本地路由 | 不采用；需要常驻服务与额外权限，复杂度与风险高于收益 |
| 模型列表写死在内置预设 | 不采用；模型 ID 变化快，预设很快失效 |
| 为每种协议复制一套工具授权逻辑 | 不采用；安全边界必须只有一份实现 |
| 把 API Key 明文存 SharedPreferences | 不采用；沿用 Keystore 加密 |

## 实施阶段

1. 数据层：档案模型、预设、存储与密钥隔离、旧配置迁移。
2. 协议层：Anthropic Messages、Gemini 客户端与路由客户端；模型列表刷新。
3. 界面层：设置页档案卡片、编辑弹窗、模型点选；聊天页顶栏展示「服务商 · 模型」。
4. 验证与文档：单元测试、ADR 与契约状态收口。

## 验证记录

- 单元测试：档案迁移、增删改与激活切换、档案数量与字段校验、模型列表解析与鉴权头、三种协议的请求构造与响应解析、协议路由、脱敏错误文案，全部通过（宿主共 249 项）。
- 兼容：旧版单配置与旧 Key 通过 `default` 档案继续生效；`:ai-harness` 接口与工具契约未改动。
- 真机（Samsung SM-X610 / Android 16，2026-12-09）：已用本机 OpenAI 兼容 mock（`adb reverse` + debug 明文端点）验证旧单配置迁移为 `default` 档案、档案新增/切换/删除与删除保护、模型列表刷新与点选、对话与写工具确认卡片；同日用真实 OpenAI 兼容服务（硅基流动 `Qwen/Qwen2.5-72B-Instruct`）验证模型列表刷新（91 个模型）、多轮对话与只读工具调用（`search_memos` 返回结果并回传给模型）。Anthropic Messages 与 Gemini 协议仍待真机联调。

## 变更方式

评审通过后状态改为「已接受」。协议集合、档案字段或密钥存储策略若需调整，新增 ADR 替代本记录并在索引中标注「被替代」；界面细节更新 [AI 工具契约](../ai-plugin-tools.md)，不重写本 ADR。
