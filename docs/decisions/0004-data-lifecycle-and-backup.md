# ADR-0004：数据隔离、卸载语义与备份保护

- 状态：已接受
- 日期：2026-11-11
- 责任人：项目维护者
- 补录：2026-12-11 按已实现行为重建；原文件遗失，编号不变，内容与当前实现一致。

## 结论

1. 插件数据完全私有：每个插件独立 SQLite 数据库文件，按 `pluginId` 隔离，任何插件不得跨插件读写数据。
2. 卸载即清除：卸载插件删除其全部本地数据，宿主不留占位入口、不留"墓碑"数据；备份是卸载后恢复数据的唯一途径。
3. 备份必须加密且可校验完整性：AES-256-GCM + PBKDF2 口令派生，格式演进冻结 v1 读取路径。

## 数据隔离

- 插件自有数据库，宿主不直接读写插件业务数据；宿主侧对插件数据的所有访问必须经数据授权（`PluginDataDispatcher`）与限额校验。
- 限额（防资源滥用，超出即拒绝并返回结构化错误）：

| 项 | 上限 |
|---|---|
| 单记录 | 64 KiB |
| 单集合记录数 | 5000 条 |
| 分页 | 固定上限，不可由插件放大 |

- `plugin-api` 的 `PluginStorage` 为纯 JVM 接口（不依赖 Android），Android 侧实现位于 `plugin-runtime` 与宿主。

## 卸载语义

- 卸载 APK 插件时删除其数据库与文件；宿主不保留首页入口或占位（`ApkPluginPackageSource.placeholders()` 为空）。
- 卸载后重新安装不自动恢复数据；旧内置库迁移（记账、旅迹）按 APK `firstInstallTime` 幂等重放，迁移失败保留旧库、不写空快照。
- 插件被禁用/隔离时数据保留；只有卸载触发清除。

## 备份保护

- 加密：AES-256-GCM；口令不落盘，密钥经 PBKDF2-HMAC-SHA256（600000 次迭代、随机盐）派生；GCM tag 校验完整性，口令错误与档案损坏统一提示，不区分细节。
- 限额：单备份文件 512 KiB，超限明确报错，不静默截断。
- 格式：v1 冻结为只读兼容；后续格式升级必须保留 v1 读取路径。
- 导入：事务内执行，失败回滚数据与版本号；不写入空快照。内置插件要求备份版本严格匹配，APK 插件允许旧版本、拒绝未来版本。
- 插件数据通过 `exportBackup` / `importBackup` 以 `PluginDataSnapshot` 交换，由宿主 `PluginBackupManager` 聚合与桥接。

## 与实现的对应

| 决策 | 实现位置 |
|---|---|
| 隔离与限额 | `app/.../data/SqlitePluginStorage.kt`、`plugin-api/.../PluginStorage.kt` |
| 卸载无占位 | `app/.../plugin/apk/ApkPluginPackageSource.kt` |
| 备份加密与校验 | `app/.../backup/BackupCrypto.kt` |
| 备份聚合与旧备份桥接 | `app/.../backup/PluginBackupManager.kt` |
| 插件侧快照导入导出 | 各插件 `apk/.../*ApkStorage.kt` |

## 变更方式

加密参数、限额、卸载语义或备份格式的修改必须新增 ADR，并附迁移与回滚测试记录；备份格式演进必须保留 v1 读取路径。
