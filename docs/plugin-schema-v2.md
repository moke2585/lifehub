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

```json
{
  "id": "edit",
  "title": "记账记录",
  "file": "pages/edit.json",
  "fileV2": "pages-v2/edit.json"
}
```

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

### 已有节点的 v2 扩展

| 节点 | 新字段 | 说明 |
|---|---|---|
| `input` | `validation` | `{ min?, max?, minLength?, maxLength?, pattern?, message? }`；提交前校验，失败时宿主显示内联错误并阻止动作 |
| `recordList` / `cardList` | `loadMoreAction`、`loadMoreLabel` | 列表末尾的「加载更多」；宿主触发时附带 `offset` 参数（当前已展示条目数） |

### 数据源条目的 v2 字段

`PluginDataItem` 新增可选字段，旧插件不受影响：

- `badge`：卡片右上角短徽标。
- `progress`（0–1）与 `progressLabel`：卡片底部进度条。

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

其余上限与 v1 相同，见 [plugin-schema-v1.md](plugin-schema-v1.md)。

## 迁移建议

1. 先在 `pages-v2/` 写 v2 页面，`pages/` 保持不动。
2. manifest 增加 `fileV2`，**不要**修改 `file`。
3. 用 `:dev-harness:validatePlugins` 校验，两条轨道都会检查。
4. v2 页面里不要新增或改名输入 id、数据源 id 与 `actionId`，否则两条轨道的数据语义会分叉。
