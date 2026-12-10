# ADR-0014：AI 对话流式输出与停止生成

- 状态：已接受（2026-12-09 评审通过，随流式改造实施）
- 日期：2026-12-09
- 责任人：项目维护者
- 相关：[ADR-0011](0011-ai-tool-isolation.md)、[ADR-0012](0012-ai-assistant-ux.md)、[ADR-0013](0013-ai-provider-profiles.md)、[AI 工具契约](../ai-plugin-tools.md)
- 影响范围：`:ai-harness` 的 `LlmClient` 与 `AiConversationEngine`；`:app` 的三种协议客户端、传输层、聊天页与 ViewModel；插件契约不变

## 背景

ADR-0011/0012/0013 落地后，Hubby 的模型请求只有非流式 `complete()`：客户端一次性读完响应体，引擎拿到完整结果后才决定文本、工具调用或确认卡片，聊天页要等整段回复结束才渲染。真机验证（硅基流动）表明链路正确，但长回答等待感明显，且生成过程中无法中断。

## 决策

### 1. 契约：回调式流式，默认回落到非流式

- `LlmClient` 新增带默认实现的 `suspend fun stream(request, onTextDelta, stopped): LlmResponse`；默认实现调用 `complete()` 并把整段文本作为一次增量回调，因此只实现 `complete()` 的客户端（含现有测试替身）无需改动。
- 不引入 `Flow`：避免把 `:ai-harness` 的 coroutines 依赖从 `implementation` 提升为 `api`，也避免 Flow 取消与「停止生成」信号的双重语义。
- `LlmResponse` 不新增分支；被停止时实现返回已生成的 `Assistant(partialText, accumulatedCalls)`，由引擎丢弃工具调用。

### 2. 传输：SSE 逐行回调，按字节累积

- `:app` 新增 `LlmStreamTransport`（与 `LlmHttpTransport` 并列）与 `HttpUrlLlmStreamTransport`。
- 按字节读取并自行累积换行，不用 `BufferedReader.readLine()`：读超时抛异常会丢掉半行，导致跨 TCP 分片的 JSON 或被拆包的多字节字符损坏。
- 不跟随重定向；`connectTimeout` 沿用配置超时，`readTimeout` 固定 1s 只用于轮询「停止生成」，累计空闲 60s 判失败；总量上限 4MiB；非 2xx 只把状态码交给脱敏文案，错误体不进界面与日志。

### 3. 三协议解析与回退

- OpenAI：`stream: true`，`choices[0].delta.content` 增量回调，`delta.tool_calls[]` 按 `index` 归并 id、名称与增量参数，收尾复用现有 `parseToolCall`；兼容无空格 `data:`、注释行与 `[DONE]`。
- Anthropic：`stream: true`，`content_block_start` 记录 `tool_use`，`text_delta` 增量回调，`input_json_delta` 拼接参数。
- Gemini：`{base}/models/{model}:streamGenerateContent?alt=sse`，模型名沿用同一套严格校验；`parts[].text` 增量回调，`functionCall` 整块收集，ID 仍按顺序生成。
- 服务商忽略 `stream`（200 但整段不是 SSE）时，按非流式响应解析。
- 回退集中在 `RoutingLlmClient.stream`：**仅在尚未输出任何增量**、未停止且不是配置类错误时，回退到 `complete()` 重试一次；已输出部分文本后失败不回退，避免内容重复。

### 4. 引擎：草稿消息与停止语义

- 增量回调在 IO 线程，只写 `@Volatile` 草稿字段；`messages` 在草稿激活时末尾附带一条 `Assistant(draft)`，`messageList` 仍只在引擎协程里修改。
- `send/confirm/cancel` 增加 `onUpdate` 与 `stopped` 默认参数；`runToolLoop` 改用 `llm.stream(...)`。
- 收尾：正常 → 用完整文本落成一条助手消息；失败 → 先把草稿落成助手消息再追加错误；被停止 → 保留已输出文本、**丢弃全部工具调用**、不追加错误并返回 `Completed(partial)`。

### 5. 界面：停止生成与跟随滚动

- 生成中发送按钮改为「停止生成」（新增 `ic_stop` 与 `ai_stop`），输入框保持禁用；确认卡片在生成中天然禁用。
- ViewModel 用 `AtomicBoolean` 传 `stopped`，增量刷新按 50ms 节流并在收尾补一次；聊天列表在草稿文本增长时滚到末条底部。

## 后果

- 长回答可边收边看，且可随时中断；已输出内容不会丢失。
- 停止有最多约 1s 的轮询延迟；回退会多一次请求，需注意 429 限流。
- 半截工具参数一律丢弃，写操作不会因停止而误执行。

## 验证记录

- 单元测试：`:ai-harness` 新增 `AiConversationEngineStreamingTest`（8 项）；`:app` 新增 `HttpUrlLlmStreamTransportTest`（4 项，含跨 TCP 分片与半行）、三种协议的流式测试（10 / 8 / 7 项，含「尾部断连后已收到结束标记按正常结束」与「中途断连报错」）与 `RoutingLlmClientTest` 回退用例（5 项）；宿主与 `:ai-harness` 共 310 项通过；`:dev-harness:validatePlugins` 为 `packages=5 ok=5 errors=0 warnings=0`。
- 真机（Samsung SM-X610 / Android 16，硅基流动 `Qwen/Qwen2.5-72B-Instruct`）：长回答边收边渲染且列表跟随滚动；生成中点「停止生成」保留已输出文本、无错误气泡；流式下只读工具 `search_memos` 正常执行并回传；200 词长回答完整结束且不再出现尾部断连导致的错误提示。Anthropic 与 Gemini 的流式仍待有 Key 时补验。

## 变更方式

协议集合、回退条件或停止语义若需调整，新增 ADR 替代本记录并在索引中标注「被替代」；界面细节更新 [AI 工具契约](../ai-plugin-tools.md)，不重写本 ADR。
