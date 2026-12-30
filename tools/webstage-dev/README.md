# LifeHub 六层本地提效、玩法与美术验证开发工作流

把“改代码 → 发现 Bug（含契约、布局、交互、关卡/玩法设计、美术资源与反 AI 味品质）”的周期从 3~5 分钟压缩到 **3~15 秒**，无需频繁打 APK。

---

## 第 1 层：无头契约 & 宿主同源限额体检（`plugin-testing`）

无需打包、无需 UI，直接在插件的 JVM 单元测试中调用 `PluginContractAuditor.audit(...)`：

```kotlin
val report = PluginContractAuditor.audit(
    assetsRoot = File("src/main/assets/plugins/com.lifehub.plugin.demo"),
    dataHandlers = plugin.dataHandlers(),
    actionIds = plugin.actionIds(),
)
report.assertPassed()
// 可选：导出真实数据源 JSON 快照，直接喂给第 2 层本地预览器与自动巡检器
report.exportFixtures(File("build/webstage-fixtures"))
```

自动检查：
- `manifest.json` 与全部 `pages/*.json` 格式与 schema v2 校验；
- 所有声明的 `entryAsset` / `backgroundAsset` / `artAsset` / `coverAsset` / `paperAsset` 文件存在性；
- 页面引用的 `sourceId` 与 `actionId` 绑定完整性；
- 试跑每个数据源并用宿主同源 `PluginDataValidator` 拦截 `fieldValues > 500`、`webPayload > 256KB`、`segments > 8` 等硬性运行期限额。

---

## 第 2 层：WebStage 电脑端本地模拟器 + 无头多视口自动巡检

零外部 npm 依赖（仅需 Node.js 22+ 与本机 Chrome/Edge）。

### 2.1 电脑浏览器交互预览（带热刷新 + 手机/平板三视口切换 + DevBar）
```powershell
node tools/webstage-dev/server.mjs `
  --assets "e:\项目资料\__name__\lifehub-plugin-playfun\src\main\assets\plugins\com.lifehub.plugin.playfun" `
  --fixtures "e:\项目资料\__name__\lifehub-plugin-playfun\build\webstage-fixtures" `
  --port 18421
```
浏览器打开 `http://127.0.0.1:18421/_dev/index.html`。

### 2.2 无头三端分辨率自动巡检（手机竖屏 / 平板竖屏 / 平板横屏）
```powershell
node tools/webstage-dev/audit.mjs `
  --assets "e:\项目资料\__name__\lifehub-plugin-playfun\src\main\assets\plugins\com.lifehub.plugin.playfun" `
  --out "build/webstage-audit"
```
自动检测 JS 异常、`console.error`、404 资源、白屏、横向溢出、正圆图标压扁、按钮文字裁切/重叠、Canvas 越界，并输出 `audit-report.md`、`audit-report.json` 与三端高清 PNG 截图。支持 `--only "xiangqi,gomoku"` 精准单测。

---

## 第 3 层：原生 Compose 插件页 JVM 行为测试 & 像素截图

在 `app/src/test/java/com/lifehub/app/render/` 中复用 `PluginPageJvmTestHarness`：
- 直接在电脑 JVM（Robolectric `GraphicsMode.NATIVE`）渲染任意 `PluginPageDocument` + `PluginDataResult`；
- 支持自动点选按钮、填表单校验、展开 `⋮` 三点菜单验证交互；
- 自动导出高清 PNG 截图至 `app/build/reports/compose-previews/`，无需真机/模拟器即可看图审对齐。

```powershell
.\gradlew.bat :app:testDebugUnitTest --tests "com.lifehub.app.render.PluginPageJvmPreviewAndBehaviorTest"
```

---

## 第 4 层：真机 Debug 版 WebStage 秒级热重载

最后终验阶段改 HTML/CSS/JS 不需要重打 APK，Ctrl+S 后 1 秒刷新真机（仅 `BuildConfig.DEBUG` 生效，严格限定 `127.0.0.1` 回环隧道，退出自动恢复离线沙箱）：

```powershell
.\tools\webstage-dev\dev-device.ps1 `
  -Assets "e:\项目资料\__name__\lifehub-plugin-playfun\src\main\assets\plugins\com.lifehub.plugin.playfun" `
  -PluginId "com.lifehub.plugin.playfun"
```

---

## 第 5 层：玩法与关卡合理性自动试玩验证（Gameplay Verification）

前 4 层保证“契约合规、界面美观、交互不崩”，第 5 层专门在 JVM 单元测试中无头试玩验证**关卡可解性、机制必要性、规则不变量与平衡性**（参考 `lifehub-plugin-playfun` 落地范例）：

1. **解谜/关卡类 — 状态空间求解器 + 机制消融测试（`CoopLabyrinthLevelSolverTest`）**
   - 直接解析前端真实关卡资产（单一事实来源），BFS 穷举验证 100% 数学可解；
   - 自动对每关核心机制做消融（禁推箱、禁填桥、锁机关门），只要禁掉后仍能通关就拦截为“逃课漏洞 / 摆设机关”；
   - 校验双人跨角色协作事件与前后关步数梯度曲线。
2. **策略/桌游类 — 无头 AI 自博弈蒙特卡洛仿真（`BoardGamesSelfPlayTest`）**
   - 批量运行 `Random vs AI`、`Bot vs Bot` 与 `LAN_2P` 双机同步仿真；
   - 自动检测终局可达性（零死循环、零隐性死局）、规则不变量（连通性/非负资源/防信息泄露）与 AI 策略强度。
3. **推理/剧本类 — 双盲信息流图与证物覆盖审计（`RedactedDeductionAuditTest`）**
   - 校验双盲角色线索分配均衡、跨视角矛盾占比（强制沟通）、专属视觉证物 100% 覆盖与端到端 LAN 结案可达 S+。

---

## 第 6 层：美术资源与视觉品质审计（`art-audit.mjs` + 多模态审美盲评）

对照项目根目录 `design.md` 的视觉原则，分“客观像素自动体检（100 分制）+ 视觉总监 5 维盲评”两段运行：

```powershell
node tools/webstage-dev/art-audit.mjs `
  --assets "e:\项目资料\__name__\lifehub-plugin-playfun\src\main\assets\plugins\com.lifehub.plugin.playfun" `
  --only "cooplabyrinth" `
  --out "build/art-audit"
```

自动量化检测 5 大维度：
1. **可读性与实拍像素对比度（25 分）**：在真实截图像素上采样文字周边背景，计算 WCAG 2.1 对比度；
2. **去模板化 / 反“AI 味”（25 分）**：扫描毛玻璃滥用、霓虹光晕、装饰性彩色 Emoji 堆砌与暗底细彩边通用卡片；
3. **几何秩序与同心圆角（20 分）**：校验嵌套容器同心圆角、主舞台内边距对称度与溢屏；
4. **材质真实感与画面层次（15 分）**：结合外部贴图数与主舞台像素平涂率 / 微纹理熵识别“简笔画原型感”；
5. **资产渲染健康度（15 分）**：检测假透明白底、抠图白晕、孤立死资产、低清拉伸与 404 断图，并自动生成透明棋盘格底的 `asset-contact-sheet.png`。
