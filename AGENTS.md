# AGENTS.md — LifeHub 宿主

本文件约束 AI 助手在本仓库的工作方式。开始前先读 `CLAUDE.md`、`README.md`、`docs/plugin-development.md`、`docs/api.md`。

## 工作原则

1. **最小改动**：只改与任务直接相关的文件；不顺手重构、不引入未要求的抽象。
2. **不跨仓库混提交**：宿主、ledger、memo、travel、lunasprout、playfun、pomodoro、mindtrace、index 各自独立目录/仓库，分别提交。
3. **不提交生成物与密钥**：`build/`、`.gradle/`、`local.properties`、`*.jks`、`*.keystore`、签名口令一律不入库。
4. **协议改动必须同步文档**：`plugin-api`、页面 schema、APK 协议、备份格式、索引格式变更时，更新 `docs/` 对应文档和插件 README。
5. **数据优先安全**：任何迁移/备份改动都必须保证失败可回滚、旧库保留、不写入空快照。

## 修改流程

1. **定位**：用 `CLAUDE.md` 的关键文件表 + `rg` 找到入口；先读现有实现与测试。
2. **判断影响面**：是否涉及 `plugin-api`、宿主分发器、APK provider、市场安装、备份、迁移。
3. **实现**：保持 Kotlin 风格与中文注释；新增逻辑先写/改测试。
4. **验证**：
   - `.\gradlew.bat :app:testDebugUnitTest`
   - `.\gradlew.bat :dev-harness:validatePlugins`（宿主内置示例；插件包自检在各插件仓库的测试内）
   - 涉及 UI/协议/迁移/市场时，安装 debug 包到真机并抓 `LifeHub` 日志。
5. **文档**：更新 `README.md`、`docs/api.md`、`docs/apk-plugin-v1.md` 或对应 ADR。
6. **提交**：`[type]: 内容`，一个提交一件事。

## 必须验证的场景

| 改动 | 验证 |
|---|---|
| `PluginApkProtocol` / 分片 | 单测 + 旅迹全国地图 data 分片日志 + 导出 PNG |
| 宿主设备服务（摄像头/通知/日历） | `HostApiProvider` 能力校验、非法调用方拒绝 + 真机通知/日历/拍摄回调 |
| APK 发现/分发 | 安装/卸载插件，首页入口、action/data 正常 |
| 插件迁移 | 旧库迁移日志、数据条数、卸载重装 |
| 市场安装 | 索引条目、SHA-256、签名、`PackageInstaller` 流程 |
| 备份 | 导出/导入、旧备份桥接、失败回滚 |
| 页面 schema / 原生渲染 | 插件仓库自检测试（`PluginContractAuditor` / `dev-harness`）+ `PluginPageJvmTestHarness` 多视口暗/浅色截图与无障碍审计 |
| `webStage` 沉浸页与游戏 | `tools/webstage-dev/audit.mjs`（三端巡检）+ `art-audit.mjs`（反 AI 味与对比度审计）+ 玩法/AI 难度基准测试（`balance-audit.mjs` 等） |
| 后台环境音 / 专注守护 / 悬浮窗 | 能力状态检查、退出/停用自动释放、真机后台保活与权限回退验证 |

## 禁止事项

- 不要在宿主重新内置业务插件（记账/任务清单/旅迹/月芽/玩趣/番茄钟）。
- 视觉规范以工作区根目录 `../design.md` 为准（遵循高对比度、物理材质与反 AI 味原则）；不要在宿主仓库恢复已删除的历史过程文档（`plan.md`、`plugin-market-plan.md` 等）。
- 不要让 `plugin-api` 依赖 Android API；Android 相关代码放 `plugin-runtime` 或插件 APK 模块。
- 不要绕过能力代理直接读写插件数据。
- 不要在日志中输出金额、任务内容、评论正文、备份口令。
- 不要用 `git push --force` 覆盖 main；不要绕过分支保护。

## 提交格式

```text
[feat]: 支持旅迹 APK 分片传输
[fix]: 修复卸载插件后首页残留占位
[docs]: 完善插件 API 文档
[chore]: 索引扫描加入旅迹仓库
[test]: 增加分片校验测试
```

不要使用 `update`、`修改`、`fix bug` 这类标题。

## 何时询问用户

- 需要改变插件协议版本或数据 schema。
- 需要删除/迁移用户数据。
- 需要在“保留历史入口”和“卸载后彻底消失”之间取舍。
- 需要引入新依赖、第三方 SDK、网络能力或新增 Android 权限/设备能力。
- 发布 tag、改 GitHub Secrets、合并索引 PR 等外部操作。

## 相关文件

- `CLAUDE.md`：项目速览与关键文件
- `CONTRIBUTING.md`：提交规范与发布
- `docs/api.md`：插件 API
- `docs/apk-plugin-v1.md`：APK 协议 v2
- `docs/plugin-development.md`：插件开发
- `docs/decisions/`：ADR
