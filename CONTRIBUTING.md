# 贡献指南

## 仓库拓扑

LifeHub 由多个同级、独立的 Git 仓库组成：

```text
lifehub/                    宿主、插件 SDK、构建与文档
lifehub-plugin-ledger/      记账插件
lifehub-plugin-memo/        任务清单插件
lifehub-plugin-travel/      旅迹插件
lifehub-plugin-lunasprout/  月芽插件
lifehub-plugin-index/       插件索引与签名
```

宿主把插件契约发布为 Maven 构件，插件仓库独立构建（ADR-0016）。修改 `plugin-api`/`plugin-runtime` 时必须提升 `lifehubSdkVersion` 并随宿主发版发布构件，之后各插件仓库升级自己的 `lifehubSdkVersion`。

## 分支与提交

- `main` 保持可构建、可测试；功能与修复使用短生命周期分支。
- 一个提交只做一件事；不要把无关重构、格式化与功能混在一起。
- Commit 信息统一使用以下格式：

```text
[type]: 内容
```

允许的 `type`：

| type | 用途 |
|---|---|
| `feat` | 新功能、新插件能力、新协议能力 |
| `fix` | 修复缺陷、兼容性问题 |
| `chore` | 依赖、构建脚本、索引扫描等杂项 |
| `docs` | 文档、README、注释 |
| `refactor` | 不改变行为的重构 |
| `test` | 测试与测试夹具 |
| `build` | Gradle、打包、签名配置 |
| `ci` | GitHub Actions、发布流水线 |
| `perf` | 性能优化 |
| `revert` | 回滚提交 |

示例：

```text
[feat]: 支持旅迹 APK 分片传输
[fix]: 修复卸载插件后首页残留占位
[docs]: 完善插件 API 文档
[chore]: 索引扫描加入旅迹仓库
```

不要使用 `update`、`修改`、`fix bug` 这类无信息量的标题。

## 提交前检查

宿主：

```powershell
.\gradlew.bat :app:testDebugUnitTest
.\gradlew.bat :app:lintDebug
.\gradlew.bat :dev-harness:validatePlugins
```

插件仓库（独立构建，以 ledger 为例）：

```powershell
cd ..\lifehub-plugin-ledger
.\gradlew.bat testDebugUnitTest
```

涉及插件协议、数据迁移、备份或市场安装的改动，需要在真机上验证对应路径，并在提交说明中写明验证结果。

## 文档同步

- 修改插件协议：同步 `docs/api.md`、`docs/apk-plugin-v1.md`、`docs/plugin-development.md`。
- 修改页面节点或限额：同步 `docs/plugin-schema-v1.md`。
- 修改备份格式：同步 `docs/backup-format.md`。
- 修改索引格式：同步 `docs/plugin-index-v1.md` 和索引仓库脚本。
- 修改插件功能/数据：同步该插件仓库的 README。
- 不要提交开发过程计划、临时设计稿或已完成的 plan 文档。

## 发布

- 宿主：推送 `v*` 标签，`release.yml` 构建签名 APK、把插件 SDK 构件发布到 GitHub Pages Maven 仓库（同版本禁止覆盖），并创建 GitHub Release（标题 `LifeHub <版本>`，上传 `app-release.apk`、`app-release.sha256`、`build-info.txt`）。
- 宿主补发：已推送的标签可在 Actions → Release → Run workflow 里填标签重新构建并补建 Release。
- 发布说明：放在 `docs/release-notes/<标签>.md`（标签里没有时工作流回退到默认分支的同名文件），都没有则按提交自动生成。
- 插件：在对应插件仓库推送 `v*` 标签，Release 工作流构建 APK、生成 `plugin-release.json`。
- 索引：`scan.yml` 扫描插件 Release 开 PR；合并后 `sign.yml` 在 `index-signing` 环境签名 `registry.json`。
- 签名私钥、口令、keystore 不得提交到仓库；只通过 GitHub Secrets 或本机 Gradle 属性注入。

## 安全与隐私

- 日志只记录事件名、插件 ID、错误码，不记录金额、任务内容、评论正文或备份口令。
- 新增能力必须在 manifest 中写明 `reason`，并提供用户拒绝授权的路径。
- 新增设备能力（摄像头/通知/日历）必须同步隐私说明与能力文案，并在用户拒绝系统权限时返回明确错误。
- 插件不得读取其他插件数据，不得绕过宿主存储与能力代理。
