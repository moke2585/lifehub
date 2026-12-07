# ADR-0010：记账存钱罐与月度结转机制设计

- 状态：已接受（阶段 0 契约冻结）
- 日期：2026-12-07
- 责任人：项目维护者
- 相关：[ADR-0004](0004-data-lifecycle-and-backup.md)、[ADR-0006](0006-external-plugin-packaging.md)、[Plan 0010](../plans/0010-savings-pot-plan.md)
- 影响范围：`lifehub-plugin-ledger`、`plugin-api`、宿主备份链路

## 背景

记账插件已有月度预算与「预算结转」（`carryMode = off / positive / both`），但：

1. 没有储蓄能力，预算结余只能被动留在下月预算里，无法形成目标明确的存钱罐。
2. `budgetCarryMinor` 是**动态计算**：只在查看真实当前月时读取上月预算与支出，不持久化任何月结事实，因此无法幂等、无法追溯，也无法支撑「结余转存钱罐」。
3. `PluginStorage` 没有事务 API，多集合写入（转账流水 + 月结记录）无法保证原子性。
4. APK 插件备份 `dataSchemaVersion = 1`，新增集合需要版本升级与旧备份兼容。

本 ADR 冻结存钱罐的数据模型、结转口径、事务与备份契约，作为 Plan 0010 阶段 1–4 的实现依据。

## 决策

### 1. 存钱罐是内部资金划转

- 存入 / 取出只写 `savings_transfers`，**不写** `entries`，不计入收入、支出、分类统计与趋势图。
- 核销支出（`spend_redeem`）例外：它同时写一条真实 expense 和一条 `direction = out` 的转账，两者在同一事务内完成。

### 2. 结转口径使用「预算结余」

```text
budgetSurplus(M) = budget(M) + carryIn(M) - expense(M)
```

- 只有 `budgetSurplus > 0` 才允许「存入存钱罐」或「结转下月」。
- 现金净结余 `income - expense` 只作为展示指标，不参与预算结转。
- **`expense(M)` 维持现有全量口径，包含「借钱」「还钱」记录。** 借出本金（`category = 借钱, loanKind = lend, direction = expense`）、归还借入（`category = 还钱, direction = expense`）都会减少预算结余；借入与收回借出会增加收入侧现金，但不增加预算。
- 预算页需标注口径说明，避免用户把「预算结余」与「现金结余」混淆。

### 3. `savings_months` 是已关闭月份的事实来源

`budgetCarryMinor(anchor)` 改造为：

```text
close = savings_months[anchor - 1 month]
if close exists:
  close.mode == "to_pot"     -> 0
  close.mode == "reset"      -> 0
  close.mode == "carry_next" -> close.amountMinor   // 允许为负
else:
  保持现有动态计算（兼容尚未结算的月份）
```

- 已写入 `savings_months` 的月份不因补记账自动修改。
- 历史月份回看不触发结算，也不重新计算 carry。

### 4. 引入 `PluginStorage.transaction`

```kotlin
fun <T> transaction(block: () -> T): T = block()
```

- 默认实现直接执行，保证旧实现与旧插件兼容。
- 支持事务的实现必须覆盖：块内全部提交或全部回滚。
- 允许嵌套：内层复用外层事务，内层异常向上传播并回滚整个外层事务。
- 月结、补存差额、`spend_redeem` 必须在事务内完成多集合写入。

### 5. 备份升级为 schema v2，接受 v1/v2

- `LedgerApkStorage.DATA_SCHEMA_VERSION` 从 `1` 升到 `2`，`manifest.json` 的 `dataSchemaVersion` 同步为 `2`。
- `importSnapshot` 接受 `dataSchemaVersion in 1..2`；v1 备份把 `savings_pots`、`savings_transfers`、`savings_months` 视为空集合。
- 导出仍为全量集合快照；单 Bundle 上限沿用 `PluginApkProtocol.MAX_PAYLOAD_BYTES = 512 KiB`，超限返回明确错误，不静默截断。
- 本期不做协议 v2 分片；通过 Round-up 聚合控制流水增长。

### 6. 结转去向：`carryDestination` + `carryMode`

`LedgerBudget` 增加：

```text
carryDestination: "budget" | "pot"   // 默认 budget
carryPotId: String?                  // carryDestination == pot 时必填
```

保留现有 `carryMode`，不新增并行开关。组合规则冻结如下：

| carryMode | carryDestination | budgetSurplus > 0 | budgetSurplus <= 0 |
|---|---|---|---|
| off | 任意 | 不自动结转；展示一次性结算卡供手动选择 | 写 `reset`，carry = 0 |
| positive | budget | `carry_next` 到下月预算 | 写 `reset`，carry = 0 |
| positive | pot | `to_pot` 存入指定罐 | 写 `reset`，carry = 0 |
| both | budget | `carry_next` 到下月预算 | `carry_next` 负数倒扣 |
| both | pot | `to_pot` 存入指定罐 | 不从罐扣款；`carry_next` 负数留在预算侧 |

- `to_pot` 只允许在 `budgetSurplus > 0` 时写入。
- `carryPotId` 只能有一个默认接收罐；切换只影响未来结算，不改历史流水。
- 用户关闭结算卡不写入 `savings_months`，下次进入当前月时再次提示。

### 7. Round-up 按日累计、月末汇总

- 每日把当日支出向上取整到元，差额累计到当日汇总。
- 月末生成一条 `source = round_up` 的转账存入指定罐。
- 不按每笔消费生成流水，避免 `savings_transfers` 快速逼近备份容量上限。

## 口径定义

```text
potBalance(p)    = sum(in) - sum(out)
totalSaved       = Σ potBalance(所有罐，包含归档罐)
netCashflow      = Σ income - Σ expense
availableBalance = netCashflow - totalSaved
```

- `availableBalance` 允许为负；存入超过可用余额时二次确认。
- 归档罐仍计入 `totalSaved` 与 `availableBalance`，只是不出现在默认列表。
- `progress = clamp(potBalance / targetMinor, 0, 1)`；`targetMinor` 为空时显示「自由罐」。
- `requiredPerMonth`：有目标与截止日期且未到期时，按剩余月份向上取整；已到期显示「已到期」，不再计算月计划。

## 数据模型（冻结）

所有时间字段使用 `Long` 毫秒，与 `LedgerEntry`、`PluginRecord` 保持一致；不引入 `bookId`。

### `savings_pots`

```json
{
  "id": "pot_...",
  "name": "换电脑基金",
  "emoji": "💻",
  "targetMinor": 1200000,
  "deadline": "2027-06-01",
  "monthlyPlanMinor": 100000,
  "autoSaveDay": 10,
  "archived": false,
  "createdAt": 1765000000000,
  "updatedAt": 1765000000000
}
```

- `targetMinor`、`deadline`、`monthlyPlanMinor`、`autoSaveDay` 可空。
- 不使用 `isBudgetCarryTarget`；默认接收罐由 `LedgerBudget.carryPotId` 指定。

### `savings_transfers`

```json
{
  "id": "st_...",
  "potId": "pot_...",
  "direction": "in",
  "amountMinor": 150000,
  "occurredOn": "2026-12-01",
  "source": "manual",
  "linkedEntryId": null,
  "note": "11月预算结余转入",
  "createdAt": 1765000000000
}
```

`source` 取值：`manual` | `budget_close` | `spend_redeem` | `auto` | `round_up`。

- `budget_close` 流水不可编辑 / 删除；删除需先反结算（本期不提供）。
- `spend_redeem` 必须关联真实 expense 的 `linkedEntryId`。
- 删除 / 修改关联 expense 时联动删除或调整 transfer；无法联动时禁止该操作。

### `savings_months`

```json
{
  "id": "2026-11",
  "month": "2026-11",
  "mode": "to_pot",
  "potId": "pot_...",
  "amountMinor": 150000,
  "snapshotBudgetMinor": 500000,
  "snapshotCarryMinor": 20000,
  "snapshotIncomeMinor": 1000000,
  "snapshotExpenseMinor": 470000,
  "closedAt": 1765000000000
}
```

- `id` 直接使用 `YYYY-MM`。
- `mode` 取值：`to_pot` | `carry_next` | `reset`。
- `amountMinor` 为预算结余：`to_pot` 时为正数；`carry_next` 记录实际值（可为负）；`reset` 为 0。
- 用于幂等与差额检测，不随补记账自动修改。

### `LedgerBudget` 扩展

```text
carryDestination: "budget" | "pot"   // 默认 budget
carryPotId: String?                  // carryDestination == pot 时必填
```

保留 `carryOver` 仅用于旧数据映射：`carryOver = true` 且 `carryMode` 为空时按 `positive` 处理。

## 核心流程

### 月度结算（幂等）

触发条件：

- 页面 `anchor` 属于真实当前月；
- 上个月 `savings_months` 不存在；
- 上个月预算 > 0，或存在可展示的结余。

流程：

1. 计算 `budgetSurplus`。
2. `budgetSurplus > 0`：展示一次性结算卡，提供「结转到本月预算 / 存入存钱罐 / 清零不结转」。
3. `budgetSurplus <= 0`：不自动从存钱罐扣款；按 `carryMode` 决定 `carry_next`（both）或 `reset`。
4. 事务内写入 `savings_months` 与对应的 `budget_close` / `round_up` 转账。
5. 已写入后再次进入、刷新、重启不再弹出。

### 历史补记账差额

- 已关闭月份不修改 `savings_months` 和 `budget_close` 转账。
- 预算页展示非阻塞提示：「上月补记账使预算结余变动 +¥200」。
- 用户选择补存时生成新的 `budget_close` 转账，`occurredOn` 为当前月，备注记录被调整月份。

### 核销支出（`spend_redeem`）

1. 校验金额 ≤ `potBalance`。
2. 事务内写入 expense（计入预算与支出统计）与 `direction = out`、`source = spend_redeem`、`linkedEntryId = entry.id` 的转账。
3. 结果校验：`netCashflow -X`、`totalSaved -X`、`availableBalance` 不变。
4. 重试幂等：请求携带 `requestId`，或检测 `linkedEntryId` 已存在则直接返回成功。

## 事务契约

### 接口

```kotlin
interface PluginStorage {
    // 现有方法不变

    /**
     * 在单个事务中执行 [block]。块内写入要么全部提交，要么在抛异常时全部回滚。
     * 默认实现直接执行，供不支持事务的实现保持兼容。
     */
    fun <T> transaction(block: () -> T): T = block()
}
```

### 各实现

| 实现 | 方案 |
|---|---|
| `SqlitePluginStorage`（宿主） | 已有 `PluginDataSchemaStore.transaction` 的 SQLite 实现；接口增加同名方法后由同一个 `override` 覆盖，`beginTransaction` / `setTransactionSuccessful` / `endTransaction` |
| `LedgerApkStorage`（记账 APK） | 新增 `override`，使用插件私有 SQLite 的同一 `writableDatabase`；嵌套调用依赖 Android SQLite 的引用计数 |
| 测试 Fake | 默认 `block()`；需要断言原子性时使用记录调用次数的 Fake |

约束：

- 事务只在宿主后台 action / data 线程执行，不跨线程、不跨进程。
- 事务块内禁止调用provider 或长耗时 IO，避免持有数据库锁。
- 事务内抛异常时保留原始异常，回滚后向上抛出。

## 备份与迁移

| 项 | 决策 |
|---|---|
| `DATA_SCHEMA_VERSION` | `1` → `2` |
| `manifest.json` | `dataSchemaVersion` 同步为 `2` |
| 导入 | 接受 `1..2`；v1 缺新集合视为空；v2 往返一致 |
| 导出 | 全量集合快照，仍走单 Bundle |
| 容量 | 上限 `512 KiB`；超限返回明确错误，不截断 |
| 迁移 | 不重写旧记录；新集合按需创建 |
| 回滚 | 旧版本插件忽略未知集合；数据库结构无需降级 |

新集合记录数沿用 `PluginStorageLimits.MAX_RECORDS_PER_COLLECTION = 5000`、单条 `64 KiB`、分页 `200`。Round-up 聚合与流水字段裁剪用于控制备份体积；协议 v2 分片作为后续版本评估项。

## 页面与兼容

- 新增 `savings`、`savings-detail`、`savings-edit` 页面；v2 使用 `progress`、`cardList`、`loadMoreAction`。
- `pages/` 提供真实 v1 投影（metrics / text / recordList），不依赖 `x-v1` 运行时提示。
- 旧宿主加载 v1 页面时隐藏存钱罐入口，不影响原有记账功能。
- 预算页增加「本月结余去向」与默认接收罐设置；`metrics` 不超过 5 个。
- 双轨生成后执行 `python tools/generate_v1_pages.py --check`。

## 理由

- 用持久化 `savings_months` 取代纯动态 carry，才能做到幂等、可追溯、可解释。
- 预算结余口径与现有预算页一致，避免引入第二套「可花金额」。
- 存钱罐作为内部划转，不污染收入 / 支出 / 分类统计。
- 事务接口默认实现成本低，可先只覆盖两个 SQLite 实现。
- v2 备份接受 v1，保证已发布用户可无损升级。

## 后果

- 借贷记录（借钱 / 还钱）会按现有口径影响预算结余；预算页必须提示，否则用户会认为结转金额「算错了」。
- 月结与核销的写入路径变长，必须有事务与幂等测试，否则可能出现半写入。
- `savings_transfers` 会持续增长；备份容量是本期的硬约束。
- `PluginStorage` 接口变更需要同步宿主、记账 APK、dev-harness 与测试 Fake。
- 旧宿主只看到 v1 投影，存钱罐入口隐藏；跨版本数据不受影响。

## 风险与缓解

| 风险 | 影响 | 缓解 |
|---|---|---|
| 事务 API 跨仓库改动 | 中 | 接口默认实现；先只覆盖 `LedgerApkStorage`，宿主已有事务实现 |
| 现有 carry 改造回归 | 高 | 已结算月份走 `savings_months`，未结算月份保留动态逻辑；单测覆盖 |
| 借贷计入预算导致困惑 | 中 | 预算页标注「含借钱 / 还钱」；文档与结算卡说明 |
| 备份超 512 KiB | 中 | Round-up 按日 / 月末汇总；明确错误；后续协议 v2 分片 |
| 用户混淆预算结余与现金结余 | 高 | 预算页明确标注「预算结余」；现金结余单独展示 |
| 旧宿主页面不兼容 | 中 | 提供 v1 投影；隐藏入口；双轨生成校验 |

## 备选方案

| 方案 | 结论 |
|---|---|
| 继续使用动态 carry，不写月结记录 | 不采用；无法幂等，也无法解释「已存金额」 |
| 用现金结余 `income - expense` 作为可存金额 | 不采用；与预算口径冲突 |
| 结余转入存钱罐时自动扣减下月预算 | 不采用；用户无法选择去向，且历史月份不可解释 |
| 预算支出排除借贷 | 未采用；阶段 0 确认维持现状全量计入，降低本次改动范围 |
| Round-up 按笔生成流水 | 不采用；流水与备份容量不可控 |
| 备份直接升到协议 v2 分片 | 本期不采用；成本高于收益，先聚合与报错 |
| 引入 `bookId` 多账本 | 本期不做；不在存钱罐范围内 |

## 实施计划

1. **阶段 0（本 ADR）**：冻结口径、数据模型、事务与备份契约。
2. **阶段 1**：`PluginStorage.transaction`、`DATA_SCHEMA_VERSION = 2`、v1/v2 导入迁移、备份超限错误。
3. **阶段 2**：存钱罐页面与动作、手动存取、余额派生、v1 投影。
4. **阶段 3**：`carryDestination` / `carryPotId`、`budgetCarryMinor` 读月结、结算卡幂等、补记账差额。
5. **阶段 4**：`spend_redeem` 事务与幂等、自动存入、Round-up 月末汇总、小组件提醒。

## 验证记录

2026-12-07，阶段 1：

- `LedgerApkStorageTest`（Robolectric）：事务提交、事务回滚、v1 备份导入后新集合为空、v2 备份往返、未来版本拒绝、导出超限拒绝，共 6 项通过。
- `PluginBackupManagerTest`：APK 插件 v1 旧备份可导入 v2 宿主并交给插件迁移，共 11 项通过。
- 插件既有 `LedgerPluginTest` 43 项通过；`dev-harness:validatePlugins` 5 个插件包校验通过。
- 真机备份导入补测：2026-12-07 由 instrumentation 覆盖（见下）。

2026-12-07，阶段 2–4（Samsung SM-X610，旧宿主 1.2.4 加载 v1 页面）：

- 新建 TestPot（目标 ¥1200），手动存入 ¥300，详情页余额、进度、流水正确。
- 使用存款记一笔 ¥120 支出：存钱罐余额降至 ¥180，记账支出增加 ¥120，预算剩余同步减少。
- 将 2026-11 预算结余 ¥2527.50 存入存钱罐：结算卡消失，存钱罐总额变为 ¥2707.50，目标达成徽标出现。
- 开启零钱攒入成功；因可用余额为负，上一月汇总按规则跳过。
- `LedgerPluginTest` 扩展到 53 项，覆盖存取、归档、月结幂等、补记账差额、`spend_redeem` 幂等、自动存入与 Round-up。

2026-12-07，缺口专项（Samsung SM-X610，Android instrumentation 直连真机）：

- 真机 instrumentation 4 项通过：`importsV1BackupOnDevice`、`v2BackupRoundTripsOnDevice`、`oversizedExportFailsWithClearMessage`、`providerExportReturnsErrorWhenBackupTooLarge`。
- 宿主备份导出遇到插件超限错误时改为透传插件文案（`响应 xxxxx 字节超过 Binder 负载上限`），不再只显示“无法从插件 APK 导出数据”。
- `LedgerPluginTest` 56 项通过；新增跨年月结与 UTC+14 时区下 `todayProvider` 驱动的 2027-01-01 自动存入用例。
- 竖屏 + `font_scale=1.3`：宿主首页、记账列表、月度预算、存钱罐、详情、新建表单逐页截图，无溢出或按钮截断；验证后恢复自动旋转与 1.0 字体。
- 工资日转入：工资收入保存后同事务生成 `source=auto`、`linkedEntryId` 指向工资记录的流水（单测覆盖），存钱罐页提供「工资日转入」开关。
- 系统通知：真机构造目标达成罐，通知栏出现「存钱罐目标达成：通知验证罐」（channel `plugin_notifications`），`targetNotified` 成功回写为 true。
- 修复通知路由缺陷：设备同时安装 release 与 debug 宿主时，原实现按 `queryIntentContentProviders` 顺序选中 release 宿主并被能力校验拒绝；现改为发回实际调用插件的宿主包。

## 变更方式

评审通过后将状态改为「已接受」。口径、数据模型或事务契约若需调整，新增 ADR 替代本记录，并在索引中标注「被替代」；实现细节变化直接更新 Plan 0010，不重写本 ADR。
