# 插件页面 schema v2

- 状态：可用（2026-12-04）
- 对应实现：`plugin-api` 的 `PluginPageSchema.kt`、`PluginPageValidator.kt`、`PluginPageFields.kt`，以及 `app` 的 `PluginPageRenderer`
- 与 v1 的关系：**同一套节点模型的超集**。v2 文档可以使用 v1 的全部节点，并额外获得条件可见性、声明式分栏、卡片网格与更多 M3 控件。
- 兼容规则：宿主同时支持 `schemaVersion` 1 与 2；v2 专属节点与字段只允许出现在 `schemaVersion: 2` 的文档里，出现在 v1 文档中会被校验器拒绝。

## 版本协商与双轨发布

宿主的加载顺序：

1. 读 `manifest.json`；页面项的 `fileV2` 存在时优先读取它，否则读 `file`。
2. `file` **必须**指向旧宿主也能理解的版本（通常是 v1），`fileV2` 指向 v2。
3. 两条轨道描述同一个页面，`pageId`、输入 id、数据源 id 与 `actionId` 必须保持一致。

这样旧宿主（只认识 `file`）继续可用，新宿主读取 `fileV2` 获得新能力。导入 ZIP 插件时两条轨道都会校验，缺一即失败；`file` 必须为 schema 1，`fileV2` 必须为 schema 2，且两条轨道的输入 id、数据源 id 与动作引用必须一致。新宿主遇到 `fileV2` 缺失、解析或校验失败时会回退到 `file`。

### 能力协商评估

当前选择只依赖 schema 版本，简单但有两个限制：新增 v3 时 manifest 会继续增加 `fileV3`；同一 schema 版本内的可选能力无法协商。

建议：

- **短期保留 `file` / `fileV2`**，不引入 `hostFeatures`。现有双轨已能覆盖 v1→v2，额外能力协商会扩大 manifest 校验面。
- **引入 v3 时改为页面变体映射**：

  ```json
  {
    "id": "list",
    "title": "日常账本",
    "pageVariants": {
      "1": "pages/list.json",
      "2": "pages-v2/list.json",
      "3": "pages-v3/list.json"
    }
  }
  ```

  宿主选择自己支持的最高版本；旧字段 `file` / `fileV2` 作为兼容别名保留。这样不再为每个版本增加固定字段。
- **`hostFeatures` 暂不采用**。它适合“同一 schema 版本内的可选能力”（例如某个新节点仅在部分宿主可用），但当前新能力都随 schema 版本发布，按版本选择已足够。等出现真正正交的能力再评估，且应放在 `pageVariants` 之后。

```json
{
  "id": "edit",
  "title": "记账记录",
  "file": "pages/edit.json",
  "fileV2": "pages-v2/edit.json"
}
```

## 双轨页面生成

插件仓库中的 `pages-v2/` 是唯一源文件，`pages/` 由宿主仓库的 `tools/generate_v1_pages.py` 生成，**不要手工编辑 `pages/`**。

生成规则：

- `pane` 按 `primary`、`secondary` 顺序展平。
- `cardList` 转为 `recordList`，保留数据源、空态、折叠与 `carryInputs` 等 v1 字段；`columns` 与加载更多字段丢弃（有加载更多时要求覆盖）。
- `divider` 丢弃；`input.validation`、`recordList.loadMore*` 等 v2 字段移除。
- `when`、`tabs`、`banner`、`switch`、`slider`、`keyValue`、`progress`、`motionBoard` 无法无损投影，必须在 v2 页面中提供 `x-v1` 覆盖块：

  ```json
  {
    "x-v1": {
      "nodes": [ /* 旧宿主使用的完整节点树 */ ],
      "topBarActions": [ /* 可选，与 v2 不同时提供 */ ]
    }
  }
  ```

`x-v1` 只被生成器读取，v2 解析器会忽略该未知字段。

校验：

```powershell
python tools/generate_v1_pages.py --check
```

该命令仅用于开发期核对生成物（在宿主仓库运行）。CI 自 ADR-0016 起不再执行生成器检查；双轨一致性由各插件仓库的自检测试（dev-harness 构件，校验 v1/v2 语义契约相等）在 CI 中保证。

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
| `tabs` | `id`、`options[]`(2–6)、`defaultValue?`、`action?` | M3 标签页；选中值写入 `id` |
| `motionBoard` | `sourceId`、`layout?`(`GRID`/`NORMALIZED`)、`rows?`(1–12，默认 4)、`cols?`(1–12，默认 4)、`aspectRatio?`(0.4–2.5)、`swipeUpAction?`、`swipeDownAction?`、`swipeLeftAction?`、`swipeRightAction?`、`itemAction?`、`cellAction?`、`gapDp?`(0–24，默认 8)、`showEmptyCells?`(默认 true) | 数据源驱动的通用动效舞台；稳定 `item.id` 驱动宿主本地补间动画，不开放帧循环与任意色值。`motionBoard` 无法投影到 v1，必须提供 `x-v1` 覆盖块 |
| `qrCode` | `sourceId`、`sizeDp?`(96–320，默认 180) | 把数据源返回的 `PluginDataResult.qrCode` 文本在宿主本地渲染为黑白二维码（固定黑白以保证可扫描）；`payload` 为空或数据源错误时不渲染。`qrCode` 仅 v2 支持，无法投影到 v1，页面必须提供 `x-v1` 覆盖块 |

`calendar`、`actionButton` 与 `timePicker` 是 v1 原生节点（见 [plugin-schema-v1.md](plugin-schema-v1.md)），v1 与 v2 文档都可使用；`generate_v1_pages.py` 会把它们原样投影到 v1 页面，无需 `x-v1` 覆盖。

### 已有节点的 v2 扩展

| 节点 | 新字段 | 说明 |
|---|---|---|
| `input` | `validation` | `{ min?, max?, minLength?, maxLength?, pattern?, message? }`；提交前校验，失败时宿主显示内联错误并阻止动作 |
| `recordList` / `cardList` | `loadMoreAction`、`loadMoreLabel` | 列表末尾的「加载更多」；宿主触发时附带 `offset` 参数（当前已展示条目数） |
| `barChart` | `showStyleToggle` | 为 `true` 时在卡片标题右侧显示「柱状图 / 折线图」切换，默认柱状图；旧宿主忽略该字段，按柱状图渲染 |
| `section` / `title` / `input` / `switch` / `chips` / `dateWheel` / `timePicker` | `help` | 可选的功能说明文本。宿主在标签旁显示浅色小问号，点击弹出浮层展示说明，避免在页面正文堆放长段说明；旧宿主忽略该字段 |

### 数据源条目的 v2 字段

`PluginDataItem` 新增可选字段，旧插件不受影响：

- `badge`：卡片右上角短徽标。
- `progress`（0–1）与 `progressLabel`：卡片底部进度条。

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
- 元素：`shape` 取 `ROUNDED_RECT`/`CIRCLE`/`PILL`/`CARD`（`CIRCLE` 取短边保持正圆）；`tone` 取 `NEUTRAL`/`PRIMARY`/`SECONDARY`/`TERTIARY`/`POSITIVE`/`NEGATIVE`/`MUTED`，由宿主映射到 `MaterialTheme.colorScheme` 语义角色；`level`（0–12）用于色阶/描边；`artAsset` 为相对插件资产根目录的 PNG/WebP 路径（复用 `PluginArtRepository` 安全解码，缺失或失败时回退 `leadingText`/`label`）。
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

其余上限与 v1 相同，见 [plugin-schema-v1.md](plugin-schema-v1.md)。

## 迁移建议

1. 先在 `pages-v2/` 写 v2 页面，`pages/` 保持不动。
2. manifest 增加 `fileV2`，**不要**修改 `file`。
3. 用插件仓库的自检测试或 `:dev-harness:run --args=<插件目录>` 校验，两条轨道都会检查。
4. v2 页面里不要新增或改名输入 id、数据源 id 与 `actionId`，否则两条轨道的数据语义会分叉。
