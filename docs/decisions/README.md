# 决策记录（ADR）

本目录落实早期计划（已移除）中 P0 的决策要求。规则如下：

- 一个决策一个文件，编号不复用；已接受的决策不直接改写，变更需新增 ADR 并在索引中标注“被替代”。
- 每条记录包含状态、日期、责任人、结论、理由、后果与变更方式。
- 责任人当前为项目维护者，团队组建后更新为具体姓名；涉及商店提审的合规结论必须由发行负责人复核后签字。

| 编号 | 决策 | 状态 | 日期 |
|---|---|---|---|
| [ADR-0001](0001-plugin-form.md) | 首版插件形态：APK 内置声明式插件包 + 第一方 Kotlin action | 已接受（被 ADR-0006 部分替代） | 2026-11-11 |
| [ADR-0002](0002-distribution-and-compliance.md) | 首发渠道与商店合规边界 | 已接受（被 ADR-0007 部分替代；待发行负责人复核） | 2026-11-11 |
| [ADR-0003](0003-platform-baseline.md) | 平台与依赖版本基线 | 已接受 | 2026-11-11 |
| [ADR-0004](0004-data-lifecycle-and-backup.md) | 数据隔离、卸载语义与备份保护 | 已接受 | 2026-11-11 |
| [ADR-0005](0005-signing-upgrade-and-failure.md) | 插件签名、升级与故障处理 | 已接受 | 2026-11-11 |
| [ADR-0006](0006-external-plugin-packaging.md) | 外部插件包与安装形态：ZIP + APK 双轨 | 已接受 | 2026-11-23 |
| [ADR-0007](0007-third-party-distribution.md) | 第三方插件分发与合规边界 | 已接受（待发行负责人复核） | 2026-11-23 |
| [ADR-0008](0008-market-index-signing.md) | 插件索引审核与签名 | 已接受 | 2026-11-24 |
| [ADR-0009](0009-plugin-static-discovery.md) | 插件静态发现与懒加载 Provider | 提议（待真机验证） | 2026-12-06 |

首版范围冻结见 [scope-freeze.md](scope-freeze.md)。
