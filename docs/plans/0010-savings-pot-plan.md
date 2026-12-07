# Plan 0010：记账存钱罐与月度结转实施计划

- 状态：待评审
- 日期：2026-12-07
- 关联：ADR-0010《记账存钱罐与月度结转机制设计》
- 影响范围：`lifehub-plugin-ledger`（主要）、`plugin-api`（存储事务接口）、宿主备份链路与文档
- 目标版本：记账插件下一 minor 版本（当前 1.9.0）

## 1. 目标与非目标

### 目标

1. 为记账插件提供独立的「存钱罐」：目标金额、截止日期、月度计划、进度与流水。
2. 存入/取出是**内部资金划转**，不计入收入、支出、分类统计与趋势图。
3. 月度预算结余可以「结转下月」或「存入存钱罐」二选一，不能重复分配。
4. 月度结算幂等、可追溯；历史月份补记账不静默篡改已结算结果。
5. 备份、旧版本数据与旧宿主页面兼容。

### 非目标

- 不引入真实银行账户、期初余额与总资产对账（后续独立 ADR）。
- 不做多账本（`bookId`）隔离；本期保持单账本。
- 不做利息、投资收益、多币种。
- 不在本期做云同步或跨设备同步。

## 2. 对 ADR-0010 的修订要点（必须先落地）

### 2.1 结转口径改为「预算结余」

原草案使用 `income - expense`（现金结余）作为可存入金额，会与预算口径冲突。修订为：

```text
budgetSurplus(M) = budget(M) + carryIn(M) - expense(M)
```

- 只有 `budgetSurplus > 0` 才能「存入存钱罐」或「结转下月」。
- 现金净结余 `income - expense` 仅作为展示指标，不参与预算结转。
- 需要明确 `expense` 是否包含借贷记录（见第 10 节待确认项）。

### 2.2 `savings_months` 成为已关闭月份的事实来源

现有 `budgetCarryMinor` 是动态计算且只在「查看真实当前月」时生效，不能直接与新的月结记录共存。改造规则：

```text
budgetCarryMinor(anchor):
  close = savings_months[anchor - 1 month]
  if close exists:
    close.mode == "to_pot"  -> 0
    close.mode == "reset"   -> 0
    close.mode == "carry_next" -> close.amountMinor
  else:
    保持现有动态计算（兼容未结算的当前月）
```

- `savings_months` 记录结算时的预算、carry、收入、支出快照。
- 历史月份回看不触发结算，也不重新计算 carry。

### 2.3 原子写入需要存储事务

`PluginStorage` 当前没有事务 API，`spend_redeem` 与月结无法保证多记录原子性。修订方案：

- 在 `PluginStorage` 增加：

```kotlin
fun <T> transaction(block: () -> T): T
```

- 默认实现直接执行 `block`（保持兼容）。
- `LedgerApkStorage` 使用 SQLite 事务覆盖；宿主内置存储实现同样覆盖。
- 月结与 `spend_redeem` 必须在事务内完成多集合写入。
- 若不引入事务，则必须实现「先校验、写入、失败补偿」并在文档中声明 best-effort。

### 2.4 备份兼容与容量

- `LedgerApkStorage.DATA_SCHEMA_VERSION` 从 `1` 升到 `2`。
- `importSnapshot` 必须接受 `dataSchemaVersion in 1..2`；v1 备份将新集合视为空数组。
- 现有记账 provider 仍是协议 v1，`exportBackup` 单 Bundle 上限 512 KiB；存钱罐流水会使备份增长。
- 本期策略：
  - Round-up 按日/月聚合，不按每笔消费生成流水；
  - 转账流水保留必要字段，避免冗余；
  - 在备份超过 512 KiB 时返回明确错误；
  - 协议 v2 分片作为后续版本评估项。

## 3. 口径定义

```text
potBalance(p)   = sum(in) - sum(out)
totalSaved      = Σ potBalance(所有罐，包含归档罐)
netCashflow     = Σ income - Σ expense
availableBalance = netCashflow - totalSaved
```

- `availableBalance` 允许为负；存入超过可用余额时需要二次确认。
- 归档罐仍计入 `totalSaved` 与 `availableBalance`，只是不出现在默认列表。
- `progress = clamp(potBalance / targetMinor, 0, 1)`；`targetMinor` 为空时显示「自由罐」。
- `requiredPerMonth`：有目标与截止日期且未到期时，按剩余月份向上取整；截止日期已过则显示「已到期」，不再计算月计划。

## 4. 数据模型（修订版）

所有时间字段使用 `Long` 毫秒，与 `LedgerEntry`、`PluginRecord` 保持一致；不引入 `bookId`。

### 4.1 `savings_pots`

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
- 不再使用 `isBudgetCarryTarget`；默认接收罐由 `LedgerBudget.carryPotId` 指定。

### 4.2 `savings_transfers`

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

- `budget_close` 流水不可编辑/删除；删除需先反结算（本期不提供）。
- `spend_redeem` 必须关联真实 expense 的 `linkedEntryId`。
- 删除/修改关联 expense 时必须同步删除/调整 transfer，或禁止该操作。

### 4.3 `savings_months`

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

- `id` 直接使用 `YYYY-MM`；`month` 为被结算月份。
- `amountMinor` 为预算结余（`to_pot` 时为正数；`carry_next/reset` 记录实际值或 0）。
- 用于幂等与差额检测；不随补记账自动修改。

### 4.4 `LedgerBudget` 扩展

```text
carryDestination: "budget" | "pot"   // 默认 budget
carryPotId: String?                  // carryDestination == pot 时必填
```

保留现有 `carryMode`：`off / positive / both`，不新增并行开关。

## 5. 核心流程

### 5.1 月度结算（幂等）

触发条件：

- 页面 `anchor` 属于**真实当前月**；
- 上个月 `savings_months` 不存在；
- 上个月预算 > 0 或存在可展示的结余。

流程：

1. 计算 `budgetSurplus`。
2. 若 `budgetSurplus > 0`：展示一次性结算卡：
   - 结转到本月预算；
   - 存入存钱罐（选择罐）；
   - 清零不结转。
3. 若 `budgetSurplus <= 0`：
   - 不自动从存钱罐扣款；
   - 按 `carryMode` 决定「仅结余 / 双向 / 关闭」；
   - 写入 `savings_months`（`mode = carry_next` 或 `reset`）。
4. 写入必须与 transfer 在同一事务内完成。
5. 同一月份再次进入、刷新、重启不再弹出。

### 5.2 历史补记账差额

- 已关闭月份不修改 `savings_months` 和 `budget_close` transfer。
- 预算页展示非阻塞提示：

```text
上月补记账使预算结余变动 +¥200
[补存到存钱罐] [忽略]
```

- 补存生成一条新的 `budget_close` 调整流水，`occurredOn` 为当前月，备注记录被调整月份。

### 5.3 核销支出（`spend_redeem`）

1. 用户从存钱罐详情选择「使用存款」。
2. 校验金额 ≤ `potBalance`。
3. 事务内：
   - 写入 expense（计入预算与支出统计）；
   - 写入 `direction = out`、`source = spend_redeem`、`linkedEntryId = entry.id` 的 transfer。
4. 结果校验：

```text
netCashflow      -X
totalSaved       -X
availableBalance 不变
```

5. 重试幂等：请求携带 `requestId`，或校验 `linkedEntryId` 已存在则直接返回成功。
6. 删除/修改关联 expense 的规则必须与 transfer 联动。

## 6. 页面与兼容

新增页面：

- `savings`：存钱罐列表（metrics + cardList/progress）。
- `savings-detail`：详情、进度、转账历史（分页）、存入/取出/核销。
- `savings-edit`：新建/编辑/归档。

预算页：

- 增加「本月结余去向」入口与状态；
- `metrics` 不超过 5 个；
- 记录列表项展示「上月结余去向 / 本月计划存入 / 默认接收罐」。

兼容：

- v2 页面使用 `progress`、`cardList`、`loadMoreAction`（均为 schema v2 能力）。
- `pages/` 必须提供真实 v1 投影（metrics/text/recordList），不能只依赖 `x-v1` 运行时提示；`x-v1` 是生成器覆盖块。
- 旧宿主无法渲染存钱罐入口时隐藏入口，不影响原有记账功能。
- 双轨生成后执行 `python tools/generate_v1_pages.py --check`。

## 7. 分阶段实施

### 阶段 0：契约与底座设计

- [x] 修订 ADR-0010：预算结余口径、`savings_months` 事实来源、事务方案、备份迁移。
- [x] 确认 `expense` 是否包含借钱/还钱记录：**维持现状全量计入**。
- [x] 确认 `carryDestination` 与现有 `carryMode` 的组合规则：见 ADR 组合规则表。
- [x] 设计 `PluginStorage.transaction` 接口与各实现：默认 `block()`；宿主与记账 APK 覆盖 SQLite 事务。
- [x] 确认备份 512 KiB 策略与 Round-up 聚合粒度：**按日累计、月末汇总**；超限明确报错。

产出：[ADR-0010](../decisions/0010-savings-pot.md)（状态：已接受）。

**验收**：ADR 修订通过评审；接口签名与数据模型冻结。

### 阶段 1：存储、备份与迁移

- [x] `PluginStorage` 增加事务 API；`LedgerApkStorage` 覆盖实现。
- [x] `DATA_SCHEMA_VERSION = 2`；`importSnapshot` 接受 v1/v2 并迁移。
- [x] 备份导出包含 `savings_pots`、`savings_transfers`、`savings_months`。
- [x] v1 备份导入后新集合为空；v2 备份往返一致。
- [x] 备份超限返回明确错误。

补充：宿主 `PluginBackupManager` 对 APK 插件放宽旧版本备份校验，只拒绝未来版本；CI 增加 `:plugins:ledger-apk:testDebugUnitTest`。

**验收**：备份/恢复单测通过（`LedgerApkStorageTest` 6 项、`PluginBackupManagerTest` 11 项、插件 `LedgerPluginTest` 56 项）；真机 instrumentation 4 项通过（v1 导入、v2 往返、超 512 KiB 导出与 provider 错误）；旧数据无丢失。

### 阶段 2：手动存钱罐 MVP

- [x] `savings`、`savings-detail`、`savings-edit` 页面与动作。
- [x] 新建、编辑、归档、手动存入/取出、余额派生、进度、流水。
- [x] 可用余额/已存总额展示；存取不影响支出统计。
- [x] v1 页面投影与旧宿主隐藏入口。
- [x] 页面校验、限额、无障碍（使用宿主统一渲染器）。

**验收**：真机存取前后支出/分类/趋势不变；余额与流水一致。

### 阶段 3：月度结转闭环

- [x] `LedgerBudget` 增加 `carryDestination`、`carryPotId`。
- [x] 改造 `budgetCarryMinor` 读取 `savings_months`。
- [x] 月初一次性结算卡与幂等写入。
- [x] `to_pot` 后下月 carry 严格为 0。
- [x] 历史补记账差额提示与补存（单测覆盖）。
- [x] 超支保护、跨年、多罐选择（默认接收罐）。

**验收**：真机完成上月结余存入存钱罐；重复结算被拒绝；不自动扣罐。

### 阶段 4：核销与自动化

- [x] `spend_redeem` 事务、幂等、关联账单删除规则。
- [x] 固定日自动存入；余额不足跳过；工资到账自动转入（`source=auto`，按工资记录幂等）。
- [x] Round-up 按日累计、月末汇总（单测覆盖）。
- [x] 存钱罐小组件；目标达成页内徽标 + 宿主系统通知（已授权 `notification.send`，每个罐只通知一次）。

**验收**：真机完成“使用存款”记支出；自动化可关闭、来源可追溯、失败不产生脏数据。

## 8. 测试矩阵

### 单元测试

- [x] `budgetSurplus` 正/负/零；仅结余与双向。
- [x] `to_pot` 后 carry 为 0；重复结算不新增流水。
- [x] 补记账不修改历史快照；差额计算正确。
- [x] `spend_redeem` 的成功/失败/重试幂等。
- [x] 删除关联 expense 的联动规则（禁止直接删除/编辑）。
- [x] 归档罐计入 `totalSaved`。
- [x] `requiredPerMonth` 的除零与过期边界。
- [x] v1→v2 备份迁移。

### 集成/真机

- [x] 记账列表、预算页、存钱罐页、详情页完整走通（Samsung SM-X610）。
- [x] 旧宿主 1.2.4 加载 v1 页面并完成存取、核销、上月结余转入。
- [x] 月初跨年、时区边界：单测覆盖 2026-12 → 2027-01 月结，以及 UTC+14 时区下 2027-01-01 的自动存入日期。
- [x] 备份超过 512 KiB 的错误提示：真机 instrumentation 验证 provider 明确报错；宿主导出透传该错误文案。
- [x] 平板竖屏、字体缩放专项：SM-X610 竖屏 + `font_scale=1.3` 检查宿主首页、记账列表、月度预算、存钱罐、详情与新建表单，无溢出/截断。
- [x] 工资日自动转入：工资收入保存后同事务写入 `source=auto` 流水（单测）。
- [x] 目标达成系统通知：真机通知栏显示「存钱罐目标达成：通知验证罐」，`targetNotified` 回写为 true。

## 9. 风险与回滚

| 风险 | 影响 | 缓解 |
|---|---|---|
| 事务 API 跨仓库改动 | 中 | 接口默认实现 + 仅 LedgerApkStorage 覆盖；分阶段合入 |
| 现有 carry 改造回归 | 高 | 保留未结算月份的动态逻辑；新增已结算分支；单测覆盖 |
| 旧宿主页面不兼容 | 中 | 提供 v1 投影；隐藏入口；双轨生成校验 |
| 备份超 512 KiB | 中 | Round-up 聚合；明确错误；后续协议 v2 |
| 用户混淆预算结余与现金结余 | 高 | 预算页明确标注「预算结余」；现金结余单独展示 |
| 借贷记录口径不一致 | 中 | 阶段 0 明确；预算页展示说明 |

回滚策略：

- 版本回退时保留新集合，旧版本插件忽略未知集合。
- 月结与核销动作不自动重放；回退后以 `savings_months` 为准。
- 数据库结构不变，无需降级迁移。

## 10. 待确认问题

1. 预算支出是否包含借钱/还钱（借贷划转）？
2. 结转结余是否默认只取正数？双向模式是否仍保留？
3. 自动存入余额不足时：跳过、部分存入还是提示后手动？
4. Round-up 粒度：按笔、按日汇总还是按月汇总？
5. 是否允许 `availableBalance` 为负？允许时的提示文案与上限？
6. 归档罐是否计入已存总额（建议：计入）？
7. 是否需要「默认结转罐」只能有一个？切换时如何处理历史流水？
8. 是否近期需要多账本（决定是否保留 `bookId` 设计）？

## 11. 完成定义（DoD）

- [x] ADR-0010 修订并通过评审。
- [x] 数据模型、事务、备份迁移、页面兼容全部实现。
- [x] 单元测试、集成测试、真机验证全部通过。
- [x] v1/v2 页面生成校验通过；旧宿主可正常加载。
- [ ] 发布检查表记录版本、APK 哈希与验证结果。
