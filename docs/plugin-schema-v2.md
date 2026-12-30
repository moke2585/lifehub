# 插件页面 schema v2

- 状态：可用（2026-12-04）
- 对应实现：`plugin-api` 的 `PluginPageSchema.kt`、`PluginPageValidator.kt`、`PluginPageFields.kt`，以及 `app` 的 `PluginPageRenderer`
- 与 v1 的关系：**同一套节点模型的超集**。v2 文档可以使用 v1 的全部节点，并额外获得条件可见性、声明式分栏、卡片网格与更多 M3 控件。
- 兼容规则：宿主同时支持 `schemaVersion` 1 与 2；v2 专属节点与字段只允许出现在 `schemaVersion: 2` 的文档里，出现在 v1 文档中会被校验器拒绝。

## 版本协商与单轨 v2 发布（兼容双轨）

当前第一方插件已统一采用**纯 v2 单轨**：`manifest.json` 的页面项只需声明 `file: "pages/<id>.json"`，文件本身直接写 `"schemaVersion": 2`，不再需要维护 `pages-v2/`、`fileV2` 与 `x-v1` 覆盖块。

```json
{
  "id": "edit",
  "title": "记账记录",
  "file": "pages/edit.json"
}
```

宿主仍保留对历史双轨（`file` + `fileV2`）与纯 v1 插件的向后兼容：

1. 读 `manifest.json`；若页面项声明了 `fileV2`，优先读取 `fileV2`，缺失或失败时回退到 `file`。
2. 当同时声明 `file` 与 `fileV2` 时，`dev-harness` 会校验 `file` 为 schema 1、`fileV2` 为 schema 2，且两条轨道的输入 id、数据源 id 与动作引用一致。
3. 仅声明 `file`（`schemaVersion: 2`）时按纯 v2 单轨校验，无需生成或维护 v1 文件。

## 未知节点的降级

解析器逐节点解码：

- `type` 不在已知集合里 → 降级为占位节点，页面其余部分照常渲染，宿主显示一行「此内容（xxx）需要更新宿主后显示」。**不再让整个插件进入 `INCOMPATIBLE`。**
- `type` 已知但结构错误（缺必填字段、类型不对）→ 仍然报错，避免把真正的配置问题静默吞掉。
- 未知字段一律忽略。

`PluginPageValidator.unknownNodeTypes(document)` 返回被降级的类型列表，宿主记日志，`dev-harness` 给出警告。

## v2 新增节点

| type | 字段 | 说明 |
|---|---|---|
| `when` | `condition`、`children` | 条件容器；条件成立时才渲染子节点。条件不成立时，子节点里的输入**不参与必填校验，也不会随动作提交** |
| `pane` | `primary`、`secondary`、`primaryWeight?`(0.2–0.8，默认 0.38) | 声明式分栏：宽屏左主右副，窄屏按主、副顺序堆叠 |
| `cardList` | `sourceId`、`columns?`(1–4，默认 2)、`emptyTitle?`、`emptyMessage?`、`emptyActionLabel?`、`emptyAction?`、`carryInputs?`、`collapsedCount?`、`loadMoreAction?`、`loadMoreLabel?` | 数据源驱动的卡片网格；窄屏按 `columns` 列，宽屏自动 +1（最多 4） |
| `switch` | `id`、`label`、`defaultValue?`、`action?` | M3 开关；值以 `"true"`/`"false"` 写入 `id` |
| `slider` | `id`、`label`、`min?`、`max?`、`step?`、`defaultValue?`、`unit?`、`action?` | M3 滑块；值以字符串写入 `id` |
| `divider` | `inset?` | 分隔线 |
| `banner` | `tone`(`info`/`success`/`warning`/`danger`)、`title`、`message?`、`actionLabel?`、`action?` | 提示横幅 |
| `keyValue` | `items[]`：`label`、`value` | 键值列表，值右对齐 |
| `progress` | `label?`、`value`(0–1)、`valueLabel?`、`tone?` | 静态进度条 |
| `tabs` | `id`、`options[]`(2–6)、`defaultValue?`、`action?` | M3 胶囊分段标签页；选中值写入 `id` |
| `motionBoard` | `sourceId`、`layout?`(`GRID`/`NORMALIZED`)、`rows?`(1–12，默认 4)、`cols?`(1–12，默认 4)、`aspectRatio?`(0.4–2.5)、`swipeUpAction?`、`swipeDownAction?`、`swipeLeftAction?`、`swipeRightAction?`、`itemAction?`、`cellAction?`、`dropAction?`、`gapDp?`(0–24，默认 8)、`showEmptyCells?`(默认 true) | 数据源驱动的通用动效舞台；稳定 `item.id` 驱动宿主本地补间动画与 60fps 自由/编组拖拽，不开放帧循环与任意色值 |
| `qrCode` | `sourceId`、`sizeDp?`(96–320，默认 180) | 把数据源返回的 `PluginDataResult.qrCode` 文本在宿主本地渲染为黑白二维码（固定黑白以保证可扫描）；`payload` 为空或数据源错误时不渲染 |
| `bookReader` | `sourceId`、`aspectRatio?`(0.45–1.6，默认 0.72)、`flipAction?`、`emptyTitle?`、`emptyMessage?`、`emptyActionLabel?`、`emptyAction?` | 数据源驱动的通用 3D 立体翻书阅读器；保留四周桌面背景、立体精装封面、纸张底纹、自由贴纸图层与跟手 3D 翻页动效，适用于手账本、游记画册、读书笔记与图鉴等场景 |
| `webStage` | `sourceId`、`entryAsset`、`aspectRatio?`、`minHeightDp?`、`fillViewport?`、`backgroundHex?` | 离线沙箱沉浸舞台：加载插件包内本地 HTML/CSS/JS/Canvas/SVG/音图资产，通过 `window.LifeHub` JSBridge 与插件 Kotlin 后端通信；`backgroundHex`（`#RRGGBB`）用于消除首次加载与旋转切屏瞬间的白闪，配合宿主跨视口复用保活避免切换分栏或横竖屏时重载页面 |

`calendar`、`actionButton` 与 `timePicker` 是 v1 原生节点（见 [plugin-schema-v1.md](plugin-schema-v1.md)），v1 与 v2 文档都可使用；`generate_v1_pages.py` 会把它们原样投影到 v1 页面，无需 `x-v1` 覆盖。

### 已有节点的 v2 扩展

| 节点 | 新字段 | 说明 |
|---|---|---|
| `input` | `validation` | `{ min?, max?, minLength?, maxLength?, pattern?, message? }`；提交前校验，失败时宿主显示内联错误并阻止动作 |
| `recordList` / `cardList` | `loadMoreAction`、`loadMoreLabel` | 列表末尾的「加载更多」；宿主触发时附带 `offset` 参数（当前已展示条目数） |
| `barChart` | `showStyleToggle` | 为 `true` 时在卡片标题右侧显示「柱状图 / 折线图」切换，默认柱状图；旧宿主忽略该字段，按柱状图渲染 |
| `section` / `title` / `input` / `switch` / `chips` / `dateWheel` / `timePicker` | `help` | 可选的功能说明文本。宿主在标签旁显示浅色小问号，点击弹出浮层展示说明，避免在页面正文堆放长段说明；旧宿主忽略该字段 |
| `PluginPageDocument` / `section` | `backgroundAsset` | 可选相对路径 PNG/WebP 材质底图（如木质书桌/书架纹理、手账纸面底纹），宿主安全加载并按主题亮度自适应浅/暗色柔和叠底遮罩（深色主题加深底膜以保障标题文字 WCAG 对比度） |
| `topBarActions` | `icon: "savings"` | 顶栏图标支持新增 `savings`（存钱罐），顶栏总动作数上限提升至 6 个（含右下角浮动按钮） |

### 数据源条目的 v2 字段

`PluginDataItem` 新增可选字段，旧插件不受影响：

- `badge`：卡片右上角短徽标。
- `progress`（0–1）与 `progressLabel`：卡片底部进度条。
- `coverAsset`：可选相对路径 PNG/WebP 封面插画，`cardList` 渲染为带书脊压痕阴影与右侧纸页厚度边的立体封面卡片（适合书架精装手账本、画册、明信片等）。
- `leadingArtAsset`：可选相对路径 PNG/WebP 前置手绘插画/贴纸，在 `recordList` 与 `cardList` 中优先于 `leadingText` 展示。

### 翻书阅读器数据（bookReader）

`PluginDataResult.book` 返回 `PluginBookData(title, subtitle, deskAsset?, coverAsset?, coverBadge, initialPageIndex, pages[])`：

- `deskAsset`：四周桌面底纹（如木纹桌面），保留桌面留白营造实体书立体感。
- `coverAsset`：第 0 页精装封面图，点击或左滑可 3D 翻开至第 1 页。
- `pages[]`（最多 120 页）：每页包含 `paperAsset`（单页纸张底纹）、`headerArtAsset`（右上角心情/印章贴纸）、`dateStamp`、`badge`、`title`、`body`（最长 4000 字）、`tags`、`stickers[]`（最多 24 枚自由坐标+旋转角贴纸）与页底上下文 `actions`。

### 二维码数据（qrCode）

`PluginDataResult.qrCode` 返回 `PluginQrCodeData(payload, label, hint)`（与 `metrics` 等可共用同一数据源）。宿主在本地用 ZXing 生成二维码，不上传或请求网络；`payload` 最长 512 字符、`label` 40 字符、`hint` 120 字符，超限按数据校验错误处理。

配合扫码回调用法：插件动作先返回 `PluginActionResult.RequestQrScan(onResultActionId, title?, hint?)`（需在 manifest 声明并获授权 `device.scan`），宿主打开内置扫码页，识别成功后以 `actionId = onResultActionId` 再调用插件一次，并把二维码文本放在 `params["qr_payload"]`；用户取消则不回调。旧宿主没有扫码页时，插件可用 `HostApiProvider` 的 `qrScanSupported` 探测并回退手输。

### 动效舞台数据（motionBoard）

`PluginDataResult.motionBoard` 返回 `PluginMotionBoardData`（与 `metrics` 等可共用同一数据源）。插件只在交互/事件后返回一次新状态（元素带稳定唯一 `id`），宿主 Compose 在本地做 60fps 补间；**不要逐帧推送坐标**，宿主不执行脚本或物理引擎。

```json
{
  "layout": "GRID",
  "rows": 4,
  "cols": 4,
  "revision": 12,
  "defaultMotion": "SLIDE",
  "defaultDurationMs": 140,
  "subtitle": "合并相同数字",
  "locked": false,
  "items": [
    {
      "id": "tile-7",
      "row": 0,
      "col": 2,
      "label": "2048",
      "subLabel": "Lv.11",
      "tone": "TERTIARY",
      "level": 11,
      "shape": "CARD",
      "motion": "ARC",
      "spawned": false,
      "merged": true,
      "zIndex": 3,
      "params": { "tile": "7" }
    }
  ]
}
```

- 布局：`GRID` 使用 `row/col/rowSpan/colSpan`（适用于 2048、华容道、数独、扫雷）；`NORMALIZED` 使用中心点 `x/y`（0–1）与 `widthFraction/heightFraction`（0 < v ≤ 1，缺省 0.16）。
- 元素：`shape` 取 `ROUNDED_RECT`/`CIRCLE`/`PILL`/`CARD`（`CIRCLE` 取短边保持正圆）；`tone` 取 `NEUTRAL`/`PRIMARY`/`SECONDARY`/`TERTIARY`/`POSITIVE`/`NEGATIVE`/`MUTED`，由宿主映射到 `MaterialTheme.colorScheme` 语义角色；`level`（0–12）用于色阶/描边；`artAsset` 为相对插件资产根目录的 PNG/WebP 路径（复用 `PluginArtRepository` 安全解码，缺失或失败时回退 `leadingText`/`label`；`CARD` 带贴图时默认无灰白外框与底色）；`rotation`（-180..180°）用于手贴贴纸或扇形卡牌的自然微倾角；`draggable: true` 配合舞台 `dropAction` 与可选 `dragGroupId` 支持 60fps 跟手单卡/整叠子栈拖拽与弹簧归位。
- 舞台底图：`backgroundAsset`（可选）为相对插件资产根目录的 PNG/WebP 路径（最大 1440×1440，复用 `PluginArtRepository` 安全解码）；加载成功时铺满舞台并自动隐藏默认空网格（配合 `gapDp: 0` 可让棋子与棋盘交叉线精确对齐），缺失、非法或旧宿主自动回退默认空网格。
- 动效：`motion` 缺省继承 `defaultMotion`，取 `SLIDE`（直线 tween）、`SPRING`（弹性）、`ARC`（抛物线弧度跳跃）、`FADE_SCALE`（原地淡入缩放）；`defaultDurationMs` 钳制到 80–600ms。`spawned: true` 首次进入播放弹出动画；`merged: true` 按 `revision` 播放轻弹脉冲。
- 手势：按主轴锁定四向滑动，只有该方向绑定了 `swipe*Action` 才消费手势，未绑定时页面仍可正常滚动；同一次动作 + 数据刷新在途时按 FIFO 缓冲最多 3 个待执行方向动作（超容量淘汰最旧动作）。`itemAction` 点选元素时附带 `itemId`、`row`、`col` 与元素 `params`；`cellAction` 在 GRID 空白区域触发（含格间细缝自动吸附最近格）并附带 `row`、`col`；`locked: true` 禁用全部滑动与点击。
- 局部刷新：动作返回 `PluginActionResult.Refresh(sourceIds = listOf("<boardSourceId>"))` 时宿主只刷新该数据源；收到新数据后释放缓冲并派发缓存动作。
- 无障碍：舞台注册上/下/左/右滑的 `CustomAccessibilityAction`，TalkBack 用户可使用等价操作。
- 数据校验（宿主安全降级）：`items` 最多 144；重复/空白 `id`、越界坐标或超出网格跨度的元素被丢弃；非法比例字段置空回退默认值；`label` 截断到 24 字、`subLabel` 16 字、`level` 钳制 0–12；不合法 `artAsset` 置空回退文字。

## 条件表达式

```json
{
  "type": "when",
  "condition": { "type": "equals", "inputId": "category", "value": "借钱" },
  "children": [ { "type": "section", "title": "借贷", "children": [] } ]
}
```

| type | 字段 | 成立条件 |
|---|---|---|
| `all` | `conditions[]` | 全部成立 |
| `any` | `conditions[]` | 任一成立 |
| `equals` / `notEquals` | `inputId`、`value` | 输入值等于 / 不等于 `value` |
| `in` | `inputId`、`values[]` | 输入值在候选列表中 |
| `notEmpty` / `empty` | `inputId` | 输入值非空 / 为空 |

限制：嵌套深度 ≤ 4，引用的输入 id 总数 ≤ 12，且必须都在本页声明过。

## 局部刷新与分页

`PluginActionResult.Refresh` 新增：

- `sourceIds`：只刷新这些数据源；为空表示整页刷新。
- `append`：为 `true` 时把重新加载的条目**追加**到现有列表之后。

配合 `loadMoreAction` 与 `PluginPageDataRequest.offset`（宿主传入当前条目数）实现分页。

## 资源上限（v2 新增）

| 项 | 上限 |
|---|---|
| 条件引用的输入 id | 12 |
| 条件嵌套深度 | 4 |
| 键值项 | 50 |
| 标签页选项 | 6 |
| 卡片列数 | 4 |
| 校验正则长度 | 200 |
| 动效舞台行列数（rows / cols） | 12 |
| 动效舞台元素数量 | 144 |
| 动效舞台标签 / 副标签长度 | 24 / 16 |
| 动效舞台 level | 0–12 |
| 动效舞台过渡时长 | 80–600ms |
| 二维码尺寸 `sizeDp` | 96–320 |
| 二维码内容 / 标题 / 说明长度 | 512 / 40 / 120 |
| 翻书阅读器页数 / 单页贴纸数 / 正文长度 | 120 / 24 / 4000 |
| 离线沙箱舞台 `webStage` 单文件上限 | 4 MiB（仅限当前插件包内安全相对路径） |
| `PluginDataResult.webPayload` 大载荷上限 | 256 KiB UTF-8 JSON（专供 `webStage` 传输复杂状态，绕开 `fieldValues` 单字段 500 字符上限） |

其余上限与 v1 相同，见 [plugin-schema-v1.md](plugin-schema-v1.md)。

## 渲染架构演进：三轨分层设计

为兼顾“高频工具页面的零负担一致性”与“游戏/剧本杀/创意插件的极高画面自由度”，宿主采用三轨分层演进架构：

1. **工具轨（SDUI 声明式积木，当前主力）**：记账、备忘、经期、表单、设置与历史记录页继续使用 schema v2 声明式节点，秒开、低内存、全平台 Material 3 视觉统一。
2. **沉浸轨（离线沙箱 `webStage`，已落地）**：
   - 节点类型 `"webStage"`，通过 `entryAsset` 加载当前插件包内的本地 HTML/CSS/JS/Canvas/SVG/图片/音频，可选 `backgroundHex` 无缝匹配舞台底色；
   - 宿主以 `https://plugin.lifehub.local/` 虚拟域名拦截映射插件资产（支持 HTTP `Range` 音频流），**默认阻断外网加载、禁止 `file://` 与跨插件访问**，并在横竖屏切换或宽屏分栏切换时跨容器复用同一 WebView 实例以避免重载白屏；
   - 数据传输除 `fieldValues`（每字段上限 500 字符）外，新增 `PluginDataResult.webPayload`（上限 256 KiB UTF-8 JSON）供复杂游戏或交互应用传递完整快照；
   - 通过 `window.LifeHub` JSBridge 暴露受控宿主能力：
     - **核心通信**：`callAction(actionId, params)`、`callActionAsync(actionId, params)`（Promise 回调拿到执行结果）、`navigate(pageId, params)`、`getData()`、`onData(cb)`（监听 `lifehub:data`）、`getEnv()`（视口/主题/安全区）、`setBackIntercept(enabled)` / `onBackNotConsumed()`、`reportError(...)`、`haptic(style)`；
     - **用户媒体与后台环境音**：`pickMedia(mimeType)`、`listMedia()`、`deleteMedia(id)`、`renameMedia(id, newName)`、`audioSetMix(mixJson)`、`audioPlayChime(kind)`、`timerSync(timerJson)`、`audioGetState()`；
     - **专注守护与屏幕常亮**：`focusGetStatus()`、`focusRequestDndPermission()`、`focusSetStrictMode(enabled)`、`setKeepScreenOn(enabled)`；
     - **全局悬浮窗**：`overlayGetStatus()`、`overlayRequestPermission()`、`overlayUpdate(specJson)`、`overlayHide()`；
   - 所有存储、权限审批与联机同步仍由插件 Kotlin 逻辑与宿主沙箱统一管控；Debug 构建下支持 `tools/webstage-dev/dev-device.ps1` 通过 `127.0.0.1` 回环实现秒级热重载。
3. **高性能原生轨（原生 Android `View` / `Canvas` 接口，预留方向）**：
   - 面向未来 60–120fps 重度游戏或专业画板场景，预留由插件提供标准 Android `View` / `SurfaceView`（**不直接暴露 `@Composable`**，以规避 Compose 编译器 ABI 强耦合崩溃风险）的扩展方向；按需引入时复用宿主现有权限与生命周期管理。

## 编写建议

1. 直接在 `pages/<pageId>.json` 编写 `"schemaVersion": 2` 页面，`manifest.json` 仅填 `file`。
2. 运行插件仓库自检测试（`dev-harness`）确认 schema、动作引用与资源路径全部通过。
