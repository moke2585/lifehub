# ADR-0016：插件 SDK 独立发布与构建解耦

- 状态：已接受
- 日期：2026-12-11
- 责任人：项目维护者

## 背景

宿主与插件曾通过 `settings.gradle.kts` 的 `projectDir` 共用一次 Gradle 构建：插件借宿主源码树编译，宿主发版时全量校验同级插件。该模型下新增插件的边际成本是 O(N) 处清单修改（宿主 `<queries>`、宿主 settings、各插件发布工作流、索引脚本等），月芽接入时三类清单遗漏（宿主 queries、registry 缺条目、ledger/travel 工作流未检出月芽）证实了该风险；宿主发版还依赖插件 main 分支这一移动目标，同标签重建不可复现。

## 结论

1. **SDK 构件化**：宿主将 `plugin-api`、`plugin-runtime`、`plugin-testing`、`dev-harness` 以 maven-publish 发布，坐标 `com.lifehub:<module>:<lifehubSdkVersion>`，版本跟随宿主版本（单一来源 `gradle.properties`）。发布渠道为 GitHub Pages Maven 仓库（`https://moke2585.github.io/lifehub/maven`），消费端免认证；CI 对同版本重复发布做幂等保护（禁止覆盖）。
2. **插件仓库独立构建**：各插件仓库拥有自己的 `settings.gradle.kts`、Gradle wrapper、最小版本目录与 `gradle.properties`（`lifehubSdkVersion` + `lifehubSdkRepoUrl`），通过 Maven 构件依赖 SDK；apk 模块沿用 `:plugins:<name>-apk` 路径名，保持产物文件名（`<name>-apk-release.apk`）与任务名稳定。根项目即共享库模块，需以 `apply false` 声明 `android.application` 供子模块匹配插件请求。
3. **宿主构建与发布解耦**：宿主 `settings.gradle.kts` 不再引入插件目录；宿主 release/CI 不检出插件仓库；`:dev-harness:validatePlugins` 只校验宿主内置示例插件包（`app/src/main/assets/plugins` 与 `samples`）。
4. **校验职责下沉**：各插件仓库以 `dev-harness` 构件编写包自检测试（manifest + 页面 schema + v1/v2 双轨语义一致性），纳入 `testDebugUnitTest`；宿主侧根任务 `verifyPluginModuleBoundaries` 移除——独立构建下插件类路径只含 SDK 构件，引用宿主内部类会直接编译失败。
5. **协议与运行时不变**：`pluginSdkVersion`、`minHostVersion`、APK 协议、备份格式、registry 结构均不受影响。

## 后果

- 修改 `plugin-api` / `plugin-runtime` 后必须随宿主发版发布新 SDK 版本，插件仓库再升级 `lifehubSdkVersion`；开发期可用宿主 `publishToMavenLocal` + 插件侧 `mavenLocal()` 快速联调。
- 插件仓库需自行维护 `local.properties`（`sdk.dir`）与 Gradle wrapper；本机中文路径的环境变量约定不变。
- 各插件仓库持有最小版本目录，AGP/Kotlin 等版本需与宿主 TOML 同步；发布 version catalog 可进一步消除该同步成本，暂缓。
- `tools/generate_v1_pages.py` 仍留在宿主供开发期生成 `pages/`；CI 不再执行生成器 `--check`，双轨一致性由插件自检测试语义级保证（`PluginPageContract` 相等性）。
- 第三方插件天然不进入宿主构建树，其质量门禁由索引签名工作流承担（已下载 APK 验 SHA-256/证书，可扩展 schema 校验）。

## 变更方式

SDK 构件清单、发布渠道或版本策略变更需新增 ADR；升级发布渠道（如 Maven Central）只需修改宿主发布配置与各插件仓库的 `lifehubSdkRepoUrl`。
