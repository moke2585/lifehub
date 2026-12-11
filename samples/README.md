# 插件示例

- `com.lifehub.plugin.template`：最小声明式插件模板，适合从零创建页面。
- `com.lifehub.plugin.hello`：最小动态数据与 action 示例（内置于 `app/src/main/assets/plugins/`）。
- 业务插件（记账、任务清单、旅迹、月芽）由同级独立仓库以 headless APK 分发，见各插件仓库 README。

校验全部内置插件与示例：

```powershell
.\gradlew.bat :dev-harness:validatePlugins
```
