# iOS 客户端录入碳水后 COB 显示"无可用" — 排查结论与修复计划

## 问题

iOS 客户端（AAPSClient，KMP 移植版）录入碳水后：NS 显示碳水 ✓、客户端"治疗"页显示碳水 ✓，但主页 **COB 徽章**一直显示"无可用"。用户已确认：主页血糖曲线正常、配置文件名正常显示、现象持续存在。

## 排查结论

"无可用" = 字符串 `value_unavailable_short`（[core/ui/src/androidMain/res/values-zh-rCN/strings.xml:85](file:///workspace/core/ui/src/androidMain/res/values-zh-rCN/strings.xml#L85)）。共通 UI 代码中与碳水相关的唯一使用点是主页 COB 徽章：[ChipsViewModel.kt:73-91](file:///workspace/ui/src/commonMain/kotlin/app/aaps/ui/compose/overview/chips/ChipsViewModel.kt#L73-L91)。

因果链（全部已核实）：

1. COB 徽章显示"无可用" ⇔ `getCobInfo().displayCob == null`（[CobInfoDisplay.kt:25](file:///workspace/core/ui/src/commonMain/kotlin/app/aaps/core/ui/extensions/CobInfoDisplay.kt#L25)）。
2. `displayCob` 只有当 `ads.getLastAutosensData()` 返回非 null 时才有值（[IobCobCalculatorPlugin.kt:390-410](file:///workspace/plugins/main/src/commonMain/kotlin/app/aaps/plugins/main/iob/iobCobCalculator/IobCobCalculatorPlugin.kt#L390-L410)）。
3. `getLastAutosensData` 返回 null ⇔ `autosensDataTable` 为空或最新条目超过 **11 分钟**（[AutosensDataStoreObject.kt:238-262](file:///workspace/plugins/main/src/commonMain/kotlin/app/aaps/plugins/main/iob/iobCobCalculator/data/AutosensDataStoreObject.kt#L238-L262)，`MAX_AUTOSENS_AGE_MS` L54）。
4. 该表唯一的写入方是工作流 Phase 4（`runIobCobOref1`/`runIobCobOref` → 末尾 `publishAds`，[PrepareGraphDataRunner.kt:286+/729-738](file:///workspace/workflow/src/commonMain/kotlin/app/aaps/workflow/PrepareGraphDataRunner.kt#L286)）。Phase 1-3（BG 加载/曲线）正常（用户能看到血糖曲线 ⇒ 工作流在跑），**失败的正是 IOB/COB 这一段**：每次运行要么中止、要么抛异常、要么结果被丢弃（publish 时被 superseded）。
5. 碳水录入→DB→NS 上传→治疗页显示的链路独立于 Phase 4，全部正常 —— 与用户观察完全吻合。
6. 每次运行抛异常会被 [HistoryChangeScheduler.kt:120-131](file:///workspace/plugins/main/src/commonMain/kotlin/app/aaps/plugins/main/iob/iobCobCalculator/HistoryChangeScheduler.kt#L120-L131) 捕获并丢弃全部缓存数据（"newHistoryData failed, dropping all cached data"），表永远为空 → COB 永远"无可用"，与"持续如此"吻合。

### 已确认的两个真实缺陷（与该症状类别直接相关）

**缺陷 1：iOS 启动从不发送 `EventAppInitialized`。**
全仓库唯一发送点是 Android 的 [MainApp.kt:595](file:///workspace/app/src/main/kotlin/app/aaps/MainApp.kt#L595)。它触发 `MAIN_CALCULATION` 的首次完整计算（`bgDataReload=true`）。iOS 的 [IosAppStartup.kt](file:///workspace/ios/shell/src/iosMain/kotlin/app/aaps/ios/shell/IosAppStartup.kt) 只调用 `registry.initializeConfig()` 并**故意不等待**返回的启动 Job；变更通知流是 `replay=0` 的 SharedFlow（[AppRepository.kt:108-123](file:///workspace/database/impl/src/commonMain/kotlin/app/aaps/database/AppRepository.kt#L108-L123)），插件收集器订阅之前发生的一切 DB 变化（首批 BG 同步、profile 同步）全部丢失，只能指望下一次 5 分钟后的 BG 补偿。任何收集器订阅/异常问题都会让表保持为空。

**缺陷 2：`ProfileSealed` 在无 APS 时抛 "APS not defined" 而不是回退。**
[ProfileSealed.kt:332-348](file:///workspace/core/objects/src/commonMain/kotlin/app/aaps/core/objects/profile/ProfileSealed.kt#L332-L348) 的 `getIc()/getIc(timestamp)/getIsfMgdl(caller)` 用 `aps?.xxx() ?: error("APS not defined")`。`activeAPS` 本就是可空的客户端兼容设计（[PluginStore.kt:254-255](file:///workspace/implementation/src/commonMain/kotlin/app/aaps/implementation/plugin/PluginStore.kt#L254-L255)），COB 计算循环里只要窗口内有碳水就会调用 `profile.getIc(...)`（[PrepareGraphDataRunner.kt:409/420](file:///workspace/workflow/src/commonMain/kotlin/app/aaps/workflow/PrepareGraphDataRunner.kt#L409)）→ 一旦在 APS 未选举完成（启动早期竞态）或选举异常时命中，整个 Phase 4 每次都崩 → 表永远为空。else 分支里正确回退（profile 块值）代码就在眼前，`aps == null` 理应走它（动态 IC/ISF 本来就依赖 APS）。iOS 客户端的 BolusWizard 等同样踩这颗雷。
（已核实 iOS 稳态下默认 APS = Boost V5 stub，[OpenAPSBoostV5PluginStub.kt](file:///workspace/plugins/aps/src/iosMain/kotlin/app/aaps/plugins/aps/openAPSBoostV5/OpenAPSBoostV5PluginStub.kt)，其 `supportsDynamicIc()` 默认 false，不会抛 —— 所以缺陷 2 是竞态/异常态下的地雷，缺陷 1 是启动链路缺口。）

## 修复实施

### 修复 1：iOS 启动补发 `EventAppInitialized`
- 文件：[ios/shell/src/iosMain/kotlin/app/aaps/ios/shell/IosAppStartup.kt](file:///workspace/ios/shell/src/iosMain/kotlin/app/aaps/ios/shell/IosAppStartup.kt) 及其装配点 [IosAppGraph.kt](file:///workspace/ios/shell/src/iosMain/kotlin/app/aaps/ios/shell/di/IosAppGraph.kt)。
- 做法：给 `IosAppStartup` 注入 `RxBus`（与一个调度用的 `CoroutineScope`）。`run()` 里 `registry.initializeConfig()` 返回 `List<Job>` 后，`scope.launch { jobs.forEach { it.join() }; rxBus.send(EventAppInitialized()) }` —— 在后台 join，不阻塞主线程；保证收集器已订阅、APS 已选举、NSClient 已启动后再触发首次完整计算。与 Android MainApp 等价。
- 同步更新 ios/shell 的 iosTest 中 `IosAppStartup` 相关测试（断言事件在 join 完成后发送）。

### 修复 2：`ProfileSealed` 无 APS 时回退 profile 值
- 文件：[core/objects/src/commonMain/kotlin/app/aaps/core/objects/profile/ProfileSealed.kt](file:///workspace/core/objects/src/commonMain/kotlin/app/aaps/core/objects/profile/ProfileSealed.kt#L332-L348)。
- 做法：三个方法把 `aps?.x() ?: error(...)` 改为"aps 为 null ⇒ 视为不支持动态 IC/ISF"，走现有 else 回退分支（icBlocks / profile ISF）。`aps != null` 时行为完全不变。局部 `val aps = this.aps` 以便智能转换后调用 `aps.getIc(...)` 等。
- 测试：[core/objects/src/androidHostTest/.../ProfileSealedTest.kt](file:///workspace/core/objects/src/androidHostTest/kotlin/app/aaps/core/objects/profile/ProfileSealedTest.kt) 增加用例：`EPS(value, activePlugin = null)` 调 `getIc()/getIc(ts)/getIsfMgdl()` 返回 profile 值而非抛异常。

## 验证

1. 本机（Linux）JVM 测试：`./gradlew :core:objects:jvmTest :plugins:main:jvmTest :workflow:jvmTest --no-daemon`（重定向到日志文件后 grep `BUILD`）。
2. iOS 测试需 Mac：`./gradlew iosSimulatorArm64Test --no-daemon`（CI `.github/workflows/ios-ci.yml` 也会覆盖）。
3. 真机/模拟器手工验收（需用户或 Mac 环境）：
   - 客户端连 NS（有 BG、有配置文件）→ 录入碳水 → COB 徽章应在约 1 分钟内（5s 防抖+计算）显示克数；
   - 诊断兜底：Console.app/Xcode 过滤 `AUTOSENS` 日志，若仍"无可用"，按日志分支定位 ——
     `Aborting calculation thread (No profile)` → EPS 问题；`(No bucketed data available)` → BG 加载问题；
     `newHistoryData failed, dropping all cached data`（带堆栈）→ Phase 4 异常，按堆栈修；
     `Skipping ads publish (superseded)` → 工作流 generation 竞态；`AUTOSENSDATA null: data is old` → 11 分钟新鲜度（BG 停更）。
