# 计划：将 Boost V2 首页完整移植到 iOS 客户端

## Context（背景）

用户反馈 iOS 客户端"没有首页 Boost 按钮以及功能"。经排查，原因有三：

1. **抽屉入口被平台判断隐藏**：`MainViewModel.showBoostOverview` 直接返回 `config.platform == AppPlatform.Android`（[MainViewModel.kt:707](file:///workspace/ui/src/commonMain/kotlin/app/aaps/ui/compose/main/MainViewModel.kt#L707)），iOS 上抽屉里不显示 Boost 入口。
2. **Boost V2 页面代码在 androidMain**：全部 Boost 概览 UI（11 个文件 + 3 个测试）位于 [ui/src/androidMain/.../boost/](file:///workspace/ui/src/androidMain/kotlin/app/aaps/ui/compose/overview/boost/)，而 iOS target 只编译 commonMain + iosMain（[ui/build.gradle.kts:26-29](file:///workspace/ui/build.gradle.kts#L26-L29)）。
3. **iOS 未注册路由**：iOS 的 [AapsAppHost.kt:414](file:///workspace/ios/shell/src/iosMain/kotlin/app/aaps/ios/shell/ui/AapsAppHost.kt#L414) 只调了 `appNavGraph(...)`，没有像 Android（[ComposeMainActivity.kt:667-695](file:///workspace/app/src/main/kotlin/app/aaps/ComposeMainActivity.kt#L667-L695)）那样注册 `AppRoute.BoostV2Overview` 的 composable。

用户已确认：**完整移植 Boost 页面**；iOS 是 AAPSClient 从机，Boost 引擎不在 iOS 运行，页面操作按钮走远程指令路径发给 master（与 iOS 现有治疗/场景面板一致）。

**可行性依据**：`BoostOverviewHost` 所需的 6 个 ViewModel（Main/Treatment/LoopAction/Scenes/Manage/Graph）全部在 commonMain，且 iOS 的 overview 回调已在用它们；`IosAppGraph` 已暴露 `overviewDataCache`（[IosAppGraph.kt:166](file:///workspace/ios/shell/src/iosMain/kotlin/app/aaps/ios/shell/di/IosAppGraph.kt#L166)）；`BoostV2ViewModel` 的依赖全是 common 接口，且已处理 AAPSCLIENT 场景（储备量读 NS 数据）。仓库已有成文的迁移规程：`.claude/agents/ui-to-common.md`（机械修复表与验收门禁以此为准）。

## 实施步骤

### 第 1 步：boost 文件从 androidMain 移入 commonMain（同包路径）

目标位置：`ui/src/commonMain/kotlin/app/aaps/ui/compose/overview/boost/`，测试移入 `androidHostTest` 同路径。逐文件处理：

| 文件 | 处理 |
|---|---|
| BoostUiState / BoostStatus / BoostV2Colors / BoostPanelTabs / BoostOverviewHost | 原样移动（已核实无 JVM/Android API） |
| BoostChartContent | 3 处 `System.currentTimeMillis()`（L440、L802、L897）→ `Clock.System.now().toEpochMilliseconds()` |
| BoostOverviewDataProvider | `System.currentTimeMillis()`（L53）→ 注入的 `dateUtil.now()`；`@Volatile` → `kotlin.concurrent.Volatile` |
| BoostV2ViewModel | 删 `java.util.Locale`；18 处 `String.format` 改用已注入的 `decimalFormatter`（见第 2 步） |
| BoostV2Screen | L512 → `LocalDecimalFormatter.current.to2Decimal(b.factor)` |
| BoostDetailDialogs | L131 → 同上 |
| BgBobbleCompose | 重写 L79-95 的 `nativeCanvas + android.graphics.Paint` 文字绘制（见第 3 步） |

其余 API（ModalNavigationDrawer、ModalBottomSheet、rememberSaveable、Vico `CartesianChartHost`、`:core:graph` 的 `Square`）均已被 commonMain 的 OverviewScreen/GraphsSection 使用，iOS 可用。`internal fun trendToAngles` 被 Android 桌面小组件引用——commonMain 的 internal 对 androidMain 仍可见，无需改动。

### 第 2 步：String.format 替换

复用 `DecimalFormatter` 接口（[DecimalFormatter.kt](file:///workspace/core/interfaces/src/commonMain/kotlin/app/aaps/core/interfaces/utils/DecimalFormatter.kt)，已有 `to0Decimal/to1Decimal/to2Decimal`，iOS 端 `IosAppGraph.decimalFormatter` 已绑定）。映射：`"%.0f"`→`to0Decimal`、`"%.1f"`→`to1Decimal`、`"%.2f"`→`to2Decimal`；带后缀的拼接即可（如 `to1Decimal(v)+"u"`）。

### 第 3 步：BgBobbleCompose 文字绘制重写

仅 L79-95 是 Android 代码，保留 Canvas 与无障碍语义，改为 Compose Multiplatform 文字绘制：

- Canvas 前加 `val textMeasurer = rememberTextMeasurer()`（commonMain 先例：[DateTimeSection.kt:65](file:///workspace/core/ui/src/commonMain/kotlin/app/aaps/core/ui/compose/DateTimeSection.kt#L65)）
- DrawScope 内用 `drawText(textMeasurer, bgText, topLeft=…, style=TextStyle(color=zoneColor, fontSize=…, fontWeight=Bold, textDecoration=删除线))` 绘制 BG 值与单位标签；基线偏移用实测 `size.height` 替代 `paint.textSize * 0.15f`
- 若当前 CMP 版本不支持 `DrawScope.drawText`，回退方案：`Box { Canvas(...); Text(...) }` 叠加（视觉等价）
- 删除 `android.graphics.Paint`、`nativeCanvas`、`toArgb` 导入

### 第 4 步：放开平台开关

1. [MainViewModel.kt:707](file:///workspace/ui/src/commonMain/kotlin/app/aaps/ui/compose/main/MainViewModel.kt#L707) `showBoostOverview`：`config.platform == AppPlatform.Android` → `config.platform != AppPlatform.Desktop`（桌面端未注册 Boost 路由，必须保持 false；不能简单改为 `!= Android`）
2. [BooleanKey.kt:64-72](file:///workspace/core/keys/src/commonMain/kotlin/app/aaps/core/keys/BooleanKey.kt#L64-L72)：`OverviewUseBoostOverviewV2`、`OverviewShowBoostPanelTabs` 的 `platforms = AppPlatform.ANDROID_ONLY` → `AppPlatform.ALL`，让 iOS 用户可见可切换（"启动时打开 Boost 概览"默认 true）
3. 如 `PreferencePlatformRulesTest` 断言受影响，同步更新

### 第 5 步：iOS 侧接线

1. [IosAppGraph.kt](file:///workspace/ios/shell/src/iosMain/kotlin/app/aaps/ios/shell/di/IosAppGraph.kt)：L164 附近加 `val boostV2ViewModelFactory: BoostV2ViewModel.Factory`（其余依赖均已绑定）
2. [AapsAppHost.kt](file:///workspace/ios/shell/src/iosMain/kotlin/app/aaps/ios/shell/ui/AapsAppHost.kt)：
   - 仿 L369 的 `graphs` 创建 VM：`viewModel(factory = viewModelFactory { initializer { graph.boostV2ViewModelFactory.create(graph.overviewDataCache) } })`
   - `NavHost`（L414）内 `appNavGraph(...)` 之后追加 `composable(AppRoute.BoostV2Overview.route) { BoostOverviewHost(...) }`，参数对照 [ComposeMainActivity.kt:676-694](file:///workspace/app/src/main/kotlin/app/aaps/ComposeMainActivity.kt#L676-L694)：`panelPlugins = boostPanelPlugins(graph.activePlugin.getPluginsList())`、`notificationManager`、`pumpCommunicationStatus`、`onActionsError = { c, t -> graph.uiInteraction.runAlarm(c, t, AlarmSound.BOLUS_ERROR) }`（与 iOS OverviewScreen 现有错误路径一致）、`onBoostDetails` 走 `NavigationRequest.Plugin`、`onNotificationActionClick` 走 navigator
   - 启动自动打开：照搬 [ComposeMainActivity.kt:383-389](file:///workspace/app/src/main/kotlin/app/aaps/ComposeMainActivity.kt#L383-L389)（`rememberSaveable` 标记 + `LaunchedEffect`，按 `OverviewUseBoostOverviewV2` 判断）；首次运行向导的 backflow 收集器可不移植（iOS 已有自己的向导时序）
   - **`returnToBoostAfterMainSheet` 必须移植**（非可省）：iOS 上 MAINTENANCE/ABOUT 经 `ElementNavigator` 落到 mainViewModel 的 sheet 状态，而这些 sheet 只在 OverviewScreen 里渲染，Boost 页不含它们。照搬 [ComposeMainActivity.kt:426-434](file:///workspace/app/src/main/kotlin/app/aaps/ComposeMainActivity.kt#L426-L434) 与 L668-675 的包装逻辑，监听 `mainViewModel.uiState`
   - `autoShowNotificationSheet = false`（与 iOS 现状一致）

## 验证

1. `:ui:compileKotlinIosSimulatorArm64` —— commonMain 移动后 iOS target 可编译
2. `:ui:testAndroidHostTest` —— 测试通过且数量不减少（BoostPanelPluginsTest、BoostOverviewDataProviderTest、BoostV2PaletteTest 随迁）
3. `:app:assembleFullDebug` —— Android 无回归
4. `:ios:shell:compileKotlinIosSimulatorArm64` 与 `linkDebugFrameworkIosSimulatorArm64` —— iOS shell 与 Swift 侧框架可构建
5. 字符串渲染检查：UI 中出现 `boost_v2_*` 原始 key 即表示资源注册损坏（ui-to-common 门禁 5）

## 风险

- **CMP 版本 `DrawScope.drawText` 可用性**：有 Box+Text 叠加回退方案
- **Vico 图表**：已是 multiplatform artifact（3.3.1，`:core:graph` api 依赖），iOS 可用；从机端心率/步数流为空时活动子图自动隐藏（设计如此）
- **偏好开关行为变化**：两个 key 从 ANDROID_ONLY 改 ALL，iOS 设置页新增两行——预期内
- **桌面端**：移动后的代码在 jvmMain 编译但未使用，与其他 commonMain 屏幕一致，可接受
