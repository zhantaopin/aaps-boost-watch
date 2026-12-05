# Boost V5 Auto-Config 自动配置参数说明

本文档说明 AndroidAPS 中 OpenAPS **Boost V5** 插件的自动配置（Auto-Config）功能：它在什么时机运行、用哪些历史数据、每个参数是如何推导出来的、依据是什么，以及有哪些安全约束。

源码位置：[BoostV5AutoConfig.kt](file:///workspace/plugins/aps/src/androidMain/kotlin/app/aaps/plugins/aps/openAPSBoostV5/BoostV5AutoConfig.kt)、[BoostV5AutoConfigApply.kt](file:///workspace/plugins/aps/src/androidMain/kotlin/app/aaps/plugins/aps/openAPSBoostV5/BoostV5AutoConfigApply.kt)、[TrancheThresholdDeriver.kt](file:///workspace/plugins/aps/src/androidMain/kotlin/app/aaps/plugins/aps/openAPSBoostV5/TrancheThresholdDeriver.kt)，数据采集在 [OpenAPSBoostV5Plugin.kt](file:///workspace/plugins/aps/src/androidMain/kotlin/app/aaps/plugins/aps/openAPSBoostV5/OpenAPSBoostV5Plugin.kt) 的 `gatherProfile`。

---

## 一、总览：Auto-Config 做什么

当用户首次切换到 Boost V5（V6）插件时，系统根据其**过去 V1 给药历史**推导出一组保守的 V5 初始旋钮，避免用户从群体默认值起步（V5 的剂量校准是与用户共同适应的启发式，安全的 onboarding 是"从 V1 停下的地方开始"）。之后**每 7 天**用更长的窗口做一次"再推导"（re-derivation），跟踪用户随时间的漂移，但**不覆盖**用户自己调过的值。

核心设计原则：

1. **保守**：从不自动把 Aggression 抬到中性（1.0）以上；安全旋钮（HypoCaution、上限）只用来约束，不会让给药更激进。
2. **沿用已验证的约束**：maxIOB / bolus 上限直接镜像用户现有的 AAPS 值。
3. **先建议后写入**：只写仍停留在出厂默认值的旋钮；用户已调过的永不覆盖。
4. **TBR 安全门**：会增加胰岛素的"抬高"操作，在用户近期偏低血糖暴露过多时只建议不写入。

---

## 二、运行时机与数据窗口

| 阶段 | 触发 | 回看窗口 | 说明 |
|---|---|---|---|
| Onboarding（首次推导） | 切换到 V5 后，只要存在未 resolve 的旋钮就每周期尝试 | **14 天**（`LOOKBACK_DAYS`） | 数据不足则本轮什么都不写，保留出厂默认，下个周期重试 |
| Re-derivation（周期再推导） | onboarding 全部完成后，距上次 ≥ **7 天**（`REDRIVE_INTERVAL_DAYS`） | **28 天**（`REDRIVE_LOOKBACK_DAYS`） | 跟踪驱动量的"变化"而非覆盖绝对值；保留用户偏移 |
| 通用设置收紧 | 每个 V6 周期运行 | 实时读当前值 | 只降不升（见第十节） |

**数据门槛**（[BoostV5AutoConfig.kt#L27-L29](file:///workspace/plugins/aps/src/androidMain/kotlin/app/aaps/plugins/aps/openAPSBoostV5/BoostV5AutoConfig.kt#L27-L29)）：不满以下任一条件时 `compute` 返回 null，不进行任何配置：

- `MIN_DAYS = 7`：有 TDD 数据的天数 ≥ 7
- `MIN_BG_READINGS = 1500`：CGM 读数 ≥ 1500（约 7 天 5 分钟 CGM 减去缺口）

---

## 三、输入数据（V1Profile）的来源

所有输入都在 `gatherProfile(now, lookbackDays)` 中采集（[OpenAPSBoostV5Plugin.kt#L696-L735](file:///workspace/plugins/aps/src/androidMain/kotlin/app/aaps/plugins/aps/openAPSBoostV5/OpenAPSBoostV5Plugin.kt#L696-L735)）：

| 字段 | 来源 | 说明 |
|---|---|---|
| `daysWithData` | `tddCalculator.calculate(lookbackDays)` 中 total>0 的天数 | 有有效每日总量的天数 |
| `bgReadingCount` | `persistenceLayer.getBgReadingsDataFromTimeToTime` 的条数 | 窗口内 CGM 读数总数 |
| `tddMedianU` | 每日 TDD 列表的 **p50（中位数）** | 用 `percentile(values, 50.0)` 线性插值 |
| `manualBolusesU` | boluses 中 `type == NORMAL && amount > 0` 的 amount 列表 | 餐时/手动大剂量 |
| `smbAmountsU` | boluses 中 `type == SMB && amount > 0` 的 amount 列表 | SMB 微剂量 |
| `tbrBelow70Pct` | `100 × count(value ∈ [1.0, 70.0)) / n` | BG<70 mg/dL 的时间百分比 |
| `timeBelow54Pct` | `100 × count(value ∈ [1.0, 54.0)) / n` | BG<54 mg/dL（严重低血糖）的时间百分比 |
| `meanGlucoseMgdl` | 窗口内 BG 的算术平均值 | （当前推导未直接使用） |
| `currentMaxIobU` | `constraintsChecker.getMaxIOBAllowed().value()` | 用户现有 AAPS 的 maxIOB |
| `currentMaxBolusU` | `constraintsChecker.getMaxBolusAllowed().value()` | 用户现有 AAPS 的最大 bolus |
| `tranche` | `gatherTrancheDerivation`：近 **45 天**确认 episode 的推导 | 见第九节；可能为 null |

> 注：onboarding 与 re-derivation 共用同一 `gatherProfile`，保证两者读取历史的方式一致，不会发散。

---

## 四、关键血糖切点（贯穿所有参数的依据）

这些阈值是推导的"共识依据"，在多个参数中复用（[BoostV5AutoConfig.kt#L31-L48](file:///workspace/plugins/aps/src/androidMain/kotlin/app/aaps/plugins/aps/openAPSBoostV5/BoostV5AutoConfig.kt#L31-L48)）：

| 常量 | 值 | 含义 |
|---|---|---|
| `TBR70_TARGET` | 4.0% | 国际共识 TBR<70 目标（驱动 HypoCaution） |
| `SEV54_TARGET` | 1.0% | 国际共识 <54 目标（驱动 HypoCaution） |
| `SEV54_HYPO_PRONE` | 1.5% | 易低血糖判定：<54 超过此值 |
| `TBR70_HYPO_PRONE` | 6.0% | 易低血糖判定：<70 超过此值 |
| `WELL_CONTROLLED_MAX_TBR70` | 1.5% | 控制极佳判定上界（<70 须低于此） |
| `WELL_CONTROLLED_MAX_SEV54` | 0.3% | 控制极佳判定上界（<54 须低于此） |

两个复合判定：

- **hypoProne（易低血糖）** = `timeBelow54Pct > 1.5 || tbrBelow70Pct > 6.0`
- **wellControlled（控制极佳）** = `tbrBelow70Pct < 1.5 && timeBelow54Pct < 0.3`

> 依据：WELL_CONTROLLED 的切点来自 7 用户迁移队列回测——这两个开关会主动加一点胰岛素，因此门槛比 `!hypoProne` 更严。

---

## 五、双值旋钮（9 个）的生成依据

以下 9 个 Double 旋钮由 `managedDoubleKeys` 统一管理（[BoostV5AutoConfigApply.kt#L147-L157](file:///workspace/plugins/aps/src/androidMain/kotlin/app/aaps/plugins/aps/openAPSBoostV5/BoostV5AutoConfigApply.kt#L147-L157)）。每个参数都给出：偏好键、出厂默认 / 取值范围、onboarding 推导公式、再推导方式、依据。

### 1. Aggression（攻击度）

- 键：`boost_v5_aggression`，出厂默认 **1.0**，偏好范围 0.7–1.6。
- **Onboarding 推导**（[BoostV5AutoConfig.kt#L163-L171](file:///workspace/plugins/aps/src/androidMain/kotlin/app/aaps/plugins/aps/openAPSBoostV5/BoostV5AutoConfig.kt#L163-L171)）：

  ```
  aggression = round2(
      when {
          hypoProne                  -> 0.85   // 易低血糖 → 温和
          tbrBelow70Pct > 4.0        -> 0.92   // 略超目标 → 略温和
          else                       -> 1.0    // 中性
      }
  )
  ```

- **依据**：V5 剂量校准需在有 shadow 数据（V1/V5 配对周期）后才能精确匹配，day-1 取保守起点，**刻意偏谨慎**；**绝不自动 > 1.0**（中性）。
- **再推导**：OFFSET 旋钮，`proposed = current + (derivedNow − baseline)`；需连续两次推导一致才写入（滞回，防抖动）；抬高受 `AGGRESSION_AUTO_CEILING = 1.0` 限制（[BoostV5AutoConfigApply.kt#L204](file:///workspace/plugins/aps/src/androidMain/kotlin/app/aaps/plugins/aps/openAPSBoostV5/BoostV5AutoConfigApply.kt#L204)）。

### 2. HypoCaution（低血糖谨慎系数）

- 键：`boost_v5_hypo_caution`，出厂默认 **1.0**，范围 1.0–2.0。
- **推导**（[BoostV5AutoConfig.kt#L156-L161](file:///workspace/plugins/aps/src/androidMain/kotlin/app/aaps/plugins/aps/openAPSBoostV5/BoostV5AutoConfig.kt#L156-L161)）：

  ```
  cautionRaw = 1.0
             + max(0, tbrBelow70Pct − 4.0) / 4.0     // TBR<70 每超目标 4% → +1.0
             + max(0, timeBelow54Pct − 1.0) * 0.5    // <54 每超目标 1% → +0.5
  hypoCaution = round1(cautionRaw.coerceIn(1.0, 2.0))
  ```

- **依据**：按低于共识目标（TBR<70 4%、<54 1%）的超额时间线性上调，约束给药；越接近 2.0 越保守。
- **再推导**：OFFSET 旋钮；**HypoCaution 下降 = 放松**，受 TBR 抬高守卫拦截（见第十一节）。

### 3. ConfirmedCapU（确认剂量上限）

- 键：`boost_v5_confirmed_cap_u`，出厂默认 **2.5**，偏好范围 0.0–7.5；Auto-Config 钳制到 **1.5–7.5**。
- **推导**（[BoostV5AutoConfig.kt#L173-L181](file:///workspace/plugins/aps/src/androidMain/kotlin/app/aaps/plugins/aps/openAPSBoostV5/BoostV5AutoConfig.kt#L173-L181)）：

  ```
  manualP90 = if (manualBolusesU.size >= 10) percentile(manualBolusesU, 90) else 0.0
  confirmedCapU = round2( max(manualP90, percentile(smbAmountsU, 95)).coerceIn(1.5, 7.5) )
  ```

- **依据**：覆盖用户**最大的典型单次剂量**（餐时大剂量 p90 或 SMB p95）。手动大剂量 p90 仅在样本 ≥ `MIN_MANUAL_BOLUS_SAMPLES = 10` 时参与——回测发现一个用户的 6.8U 上限仅建立在 4 个手动 bolus（其中一个 8U 离群值）上，n=4 的分位数是噪声（[BoostV5AutoConfig.kt#L80-L88](file:///workspace/plugins/aps/src/androidMain/kotlin/app/aaps/plugins/aps/openAPSBoostV5/BoostV5AutoConfig.kt#L80-L88)）。
- **再推导**：RATIO 旋钮，`proposed = current × (derivedNow / baseline)`；噪声死区 ±0.47；单步最大 ±25%（`REDRIVE_MAX_STEP_RATIO`）。

### 4. CommittedCapU（保持/承诺剂量上限）

- 键：`boost_v5_committed_cap_u`，出厂默认 **0.5**，偏好范围 0.0–2.5；Auto-Config 钳制到 **0.25–2.5**。
- **推导**（[BoostV5AutoConfig.kt#L183-L187](file:///workspace/plugins/aps/src/androidMain/kotlin/app/aaps/plugins/aps/openAPSBoostV5/BoostV5AutoConfig.kt#L183-L187)）：

  ```
  committedCapU = round2( max(percentile(smbAmountsU, 75), tddMedianU / 40.0).coerceIn(0.25, 2.5) )
  ```

- **依据**：常规每周期保持量 = `max(典型 SMB 大小 p75, TDD/40)`，后者作为下限保证不会过小。
- **再推导**：RATIO 旋钮；噪声死区 ±0.07；单步最大 ±25%。

### 5. CumulativeSmbCap60Min（60 分钟累计 SMB 上限）

- 键：`boost_cumulative_smb_cap_60min`，出厂默认 **10.0**，偏好范围 0.0–10.0；Auto-Config 钳制到 **1.0–10.0**。
- **推导**（[BoostV5AutoConfig.kt#L295-L296](file:///workspace/plugins/aps/src/androidMain/kotlin/app/aaps/plugins/aps/openAPSBoostV5/BoostV5AutoConfig.kt#L295-L296)）：

  ```
  cumulativeCap60Min = round1( (confirmedCap + 2 * committedCap).coerceIn(1.0, 10.0) )
  ```

- **关键**：在 apply 层由**最终生效的** per-shot 上限（用户保留值或推导值）重算，**不**直接取推导值（[BoostV5AutoConfigApply.kt#L877-L885](file:///workspace/plugins/aps/src/androidMain/kotlin/app/aaps/plugins/aps/openAPSBoostV5/BoostV5AutoConfigApply.kt#L877-L885)）。
- **依据**：约束**给药频率**——预算 = 每小时 1 次确认注射 + 2 次保持。回测发现旧公式 `max(5, confirmedCap)` 对大确认剂量用户塌缩为"确认 + ~0 次保持"，导致某用户 8 次预期抑制中有 6 次归因于此（[BoostV5AutoConfig.kt#L278-L296](file:///workspace/plugins/aps/src/androidMain/kotlin/app/aaps/plugins/aps/openAPSBoostV5/BoostV5AutoConfig.kt#L278-L296)）。
- **再推导**：COMPUTED 旋钮，每次从重算；抬高受守卫；用户改过（owned）则保留。

### 6. MaxIob（沿用现有约束）

- 键：`boost_max_iob`，出厂默认 **1.0**，范围 0.1–12.0。
- **推导**：`round1(currentMaxIobU.coerceIn(0.1, 12.0))`
- **依据**：直接**镜像**用户现有的 AAPS maxIOB（`constraintsChecker.getMaxIOBAllowed`），沿用已验证的约束。**不在** TBR 抬高守卫范围内——因为"抬高"只是匹配用户在别处已运行的上限。

### 7. Bolus（沿用现有约束）

- 键：`boost_bolus_cap`，出厂默认 **2.5**，范围 0.1–10.0。
- **推导**：`round1(currentMaxBolusU.coerceIn(0.1, 10.0))`
- **依据**：镜像用户现有最大 bolus。同上，不在抬高守卫范围内。

### 8. PrimerCapU（V1 加速引物剂量上限）

- 键：`boost_v5_primer_cap_u`，出厂默认 **0.0**（0 = 关闭），范围 0.0–2.5。
- **推导**（[BoostV5AutoConfig.kt#L228-L249](file:///workspace/plugins/aps/src/androidMain/kotlin/app/aaps/plugins/aps/openAPSBoostV5/BoostV5AutoConfig.kt#L228-L249)）：

  ```
  primerFrac = when {
      hypoProne      -> 0.375
      wellControlled -> 0.75
      else           -> 0.6
  }
  primerCapU = round2( (committedCapU * primerFrac).coerceIn(0.0, committedCapU) )
  ```

- **依据**：
  - 回收 V1 更早的加速响应；纯 fizzle-low +0.9% 无过量，因此对所有有数据的用户启用，但**尺寸**按控制水平缩放，易低血糖者更小。
  - 钳制改为**自缩放**：不超过一次 commit-shot（`committedCapU`）——引物是确认注射的"预付款"，不应超过它所预付的量。0.375/0.6/0.75 三个分数较旧值上调 1.5 倍，因为旧的加速度乘数已移除（旧峰值付在平坦曲线上），现在是仅在确认强度上升（delta≥8 触发、更高则满量）时才支付的真实上限，整体约减少 85% 引物胰岛素。
  - U200 用户已在自己单位内缩放（committedCapU 来自其自身 SMB 分布）。
- **Onboarding 不受 TBR 抬高守卫**（[BoostV5AutoConfigApply.kt#L137-L144](file:///workspace/plugins/aps/src/androidMain/kotlin/app/aaps/plugins/aps/openAPSBoostV5/BoostV5AutoConfigApply.kt#L137-L144)）：易低血糖用户仍须被配置一个非零引物，因为其推荐给药路径是可回撤 temp-basal（安全路径）。
- **再推导**：COMPUTED 旋钮；**存储值为 0（用户关闭引物）永不被覆盖**；已配置后再放大才受守卫。

### 9. TrancheThreshold（确认分段释放阈值）

- 键：`boost_v5_tranche_threshold`，出厂默认 **0.48**，范围 0.20–0.80，网格步长 0.05。
- **推导**：由 `TrancheThresholdDeriver` 从用户**自己的**确认 episode 推导（[TrancheThresholdDeriver.kt](file:///workspace/plugins/aps/src/androidMain/kotlin/app/aaps/plugins/aps/openAPSBoostV5/TrancheThresholdDeriver.kt)）：
  - 回看窗口 **45 天**（`LOOKBACK_DAYS`），独立于 V1Profile 的窗口。
  - Episode = 一个非 CONFIRMED 周期之后的**第一个** CONFIRMED 周期。
  - 特征在确认后 **10 分钟**读取（确认时 BG、当前 BG、上升量、最大上升量、末次变化）。
  - 结局 = 后续 **180 分钟**内相对确认 BG 的峰值：峰值 ≥75 mg/dL 标为 **LARGE**；<30 mg/dL 标为 **SMALL**；介于之间无标签。
  - 阈值 = 在网格 0.20–0.80（步 0.05）上使 **Youden's J** 最大的值：`J = (被扣留的小 episode 占比) − (被扣留的大 episode 占比)`，扣留规则为 `p ≤ threshold`；平手取**最低**网格值。
  - 最低证据要求：`MIN_LABELLED = 15` 个已标注 episode，且每类 `MIN_PER_CLASS = 5`。
- **依据**：2026-08-27 推导中各参与者最优阈值在 0.30–0.65、中位数 0.48，且**无法**从本人大波动占比预测（r = −0.32），故必须在每人 episode 上实测，不能用群体值。
- **写入规则**（[resolveTrancheThreshold](file:///workspace/plugins/aps/src/androidMain/kotlin/app/aaps/plugins/aps/openAPSBoostV5/BoostV5AutoConfigApply.kt#L250-L292)）：
  - 用户手设（偏离自动上次写入值）→ 保留；
  - 证据不足 → 不写，保持当前值；
  - 推导值 > 当前值（收紧，扣留更多）→ 无论 TBR 都写入；
  - 推导值 < 当前值（放松，释放更多）→ 当前 `TRANCHE_ALLOW_LOWERING = false`，**一律扣留不写**（因为分段开启后推导有向下偏置）；若未来开启，还需控制极佳 + ≥30 已标注 episode（`TRANCHE_MIN_LABELLED_TO_LOWER`）。

---

## 六、布尔开关（4 个）的生成依据

由 `managedBooleanKeys` 管理（[OpenAPSBoostV5Plugin.kt#L419-L424](file:///workspace/plugins/aps/src/androidMain/kotlin/app/aaps/plugins/aps/openAPSBoostV5/OpenAPSBoostV5Plugin.kt#L419-L424)）。onboarding 只写仍为出厂默认的开关；用户改过的保留。

| 开关 | 键 / 出厂默认 | 推导值 | 依据 | 再推导 |
|---|---|---|---|---|
| **FastCarbConfirm**（快碳确认） | `boost_v5_fast_carb_confirm` / **true** | `!hypoProne` | 默认识别快碳上升；仅当易低血糖（<54>1.5% 或 <70>6%）时关闭以示谨慎 | ✅ 每周（`redrivenSwitches`） |
| **AggressiveEarlyConfirm**（激进早确认） | `boost_v5_aggressive_early_confirm` / **false** | `wellControlled` | 会主动加胰岛素，故仅在控制极佳（<70<1.5% 且 <54<0.3%）时开启；用户仍可手动开 | ✅ 每周 |
| **VelocityBudgetActive**（速度预算下限） | `boost_v5_velocity_budget_active` / **false** | `wellControlled` | 同上，严格切点；**额外**有下游实时 14 天 TBR 失效关闭门（fail-closed） | ❌ 不每周重评，依赖其实时 TBR 门 |
| **PrimerTbrFallback**（引物给药路径） | `boost_v5_primer_tbr_fallback` / **false** | `!wellControlled` | true = 走可回撤 temp-basal（安全，可 unwind）；false = 走 bolus（仅控制极佳，因 bolus 本身 TBR 安全） | ✅ 每周（见下） |

**引物路径的再推导规则**（[resolvePrimerRoute](file:///workspace/plugins/aps/src/androidMain/kotlin/app/aaps/plugins/aps/openAPSBoostV5/BoostV5AutoConfigApply.kt#L327-L358)）：两个方向不对称（一个加胰岛素一个不加）：

- 当前在 bolus、本窗口不控制极佳 → **立即**切到 temp-basal（收紧）；
- 当前在 temp-basal、本窗口控制极佳 → 需**连续两个**窗口都控制极佳才切回 bolus；单个窗口仅 `AWAITING_CONFIRMATION`。
- 用户手设保留。用户强制 bolus 的覆盖开关 `ApsBoostV5PrimerBolusMode` 不受 auto-config 管理，在给药接缝处始终胜出。

**加胰岛素开关的通用再推导规则**（[resolveInsulinAddingSwitch](file:///workspace/plugins/aps/src/androidMain/kotlin/app/aaps/plugins/aps/openAPSBoostV5/BoostV5AutoConfigApply.kt#L396-L437)，用于 FastCarbConfirm / AggressiveEarlyConfirm）：

- 读数 < `MIN_BG_READINGS` → 不变，并中断连续窗口计数；
- 用户设过 → 保留；
- ON 但本窗口不允许 → 立即 OFF（收紧）；
- OFF 但本窗口允许 → 需**连续两个**窗口允许、且 TBR 抬高守卫未触发才 ON；否则 `AWAITING_CONFIRMATION`。

---

## 七、再推导（re-derivation）如何跟踪变化而不覆盖用户值

[BoostV5AutoConfigApply.kt#L464-L512](file:///workspace/plugins/aps/src/androidMain/kotlin/app/aaps/plugins/aps/openAPSBoostV5/BoostV5AutoConfigApply.kt#L464-L512) 的核心设计：跟踪每个旋钮**驱动量的移动**，把移动量应用到旋钮当前值，而非用新的绝对推导覆盖。

- **RATIO 旋钮**（confirmedCap、committedCap，U 量随剂量大小缩放）：`proposed = current × (derivedNow / baseline)`
- **OFFSET 旋钮**（aggression、hypoCaution，有界刻度按固定步长）：`proposed = current + (derivedNow − baseline)`
- **COMPUTED 旋钮**（cumulative60、primerCap）：不跟踪，每次从生效的 per-shot 上限重算；用户设过则保留（`computedKnobOwned`）。

关键不变量：`current / derived` 在一次再推导前后**不变**，因此用户自己加的偏移既不衰减也不复合——只跟踪驱动量本身的移动。所以无需"所有权"账本。

附加约束：

- **baseline 仅在写入时前进**，被死区或守卫抑制的移动会累积，不丢失；
- **单步上限 ±25%**（`REDRIVE_MAX_STEP_RATIO`），泵位点更换或疾病导致 TDD 跳变时不会一次性到位，余量在后续评估到达；
- **RATIO 旋钮噪声死区**：committedCap ±0.07、confirmedCap ±0.47（28 天窗口下的测量噪声半宽）；
- **OFFSET 旋钮用滞回**：新值须连续两次推导一致才写；
- **首次评估只记录 baseline 不写**（COMPUTED 旋钮除外，可在首次纠正漂移）。

---

## 八、"用户已调过"的判定

[BoostV5AutoConfigApply.kt#L174-L182](file:///workspace/plugins/aps/src/androidMain/kotlin/app/aaps/plugins/aps/openAPSBoostV5/BoostV5AutoConfigApply.kt#L174-L182)：

```
isUserTuned(key, storedValue) = storedValue != null
    && factoryDefaults(key).none { abs(storedValue − it) ≤ 1e-4 }
```

`factoryDefaults(key)` = 当前默认 + **历史所有出厂默认**（[historicalFactoryDefaults](file:///workspace/plugins/aps/src/androidMain/kotlin/app/aaps/plugins/aps/openAPSBoostV5/BoostV5AutoConfigApply.kt#L118-L122)）：

- `boost_v5_confirmed_cap_u`：1.0 → 2.5
- `boost_v5_committed_cap_u`：0.25 → 0.5
- `boost_cumulative_smb_cap_60min`：1.5 → 6.0 → 10.0

> 即：存储值若等于**任一时代**的出厂默认（容差 1e-4，因 Float 往返），视为"无人反对"，仍可被推导覆盖；只有偏离所有时代默认才算用户调过，永久保留。这修复了旧设计中"设置界面点过 OK 或导入了默认值就被误判为用户调过、永远跳过"的问题。

---

## 九、TBR 抬高守卫（防止给低血糖用户加胰岛素）

### 触发条件

[BoostV5AutoConfigApply.kt#L80-L103](file:///workspace/plugins/aps/src/androidMain/kotlin/app/aaps/plugins/aps/openAPSBoostV5/BoostV5AutoConfigApply.kt#L80-L103)：

```
raiseGuard = tbrBelow70Pct > 4.0   (TBR_RAISE_GUARD_PCT)
          || timeBelow54Pct ≥ 1.0  (TBR54_RAISE_GUARD_PCT)
```

即 14 天 TBR<70 超过共识目标 4%，**或** <54 达到/超过共识严重线 1%。

### 被拦截的操作（只建议不写入）

- 剂量上限（confirmedCap / committedCap / cumulative60）的**抬高**；
- primer 的**放大**（仅在已配置后；onboarding 首次配置不受限）；
- aggression 的**抬高**（且本身封顶 1.0）；
- hypoCaution 的**下降**（= 放松）。

### 不受限的操作（始终应用）

- 任何**收紧**：上限降低、hypoCaution 上升、FastCarbConfirm 关、cumulative 收紧；
- maxIOB / bolus 的任何变化（只是镜像用户现有约束）。

### 依据

7 用户迁移队列回测：对 TBR 偏高用户，上限抬高所增加的胰岛素，其在 <70 读数 3 小时内送达的占比高于基线给药——对 TBR 偏重的用户，抬高恰恰是错误的药。4.0% / 1.0% 是推导已使用的国际共识目标。

### onboarding vs re-derivation 的差异

- **Onboarding**：被守卫拦截的旋钮仍标记为 resolved（建议通过通知/日志展示），不再重试。
- **Re-derivation**：被守卫拦截的移动**不前进 baseline**，移动量累积，待守卫清除后到达。

---

## 十、顺带收紧的 AAPS 通用设置

`capSmbBasalMinutes`（[BoostV5AutoConfigApply.kt#L65-L78](file:///workspace/plugins/aps/src/androidMain/kotlin/app/aaps/plugins/aps/openAPSBoostV5/BoostV5AutoConfigApply.kt#L65-L78)）每个 V6 周期运行，**只降不升**：

| 枚举名 | 偏好键 | 出厂默认 | 偏好范围 | Auto-Config 上限 | 依据 |
|---|---|---|---|---|---|
| `ApsMaxMinutesOfBasalToLimitSmb` | `smbmaxminutes` | 30 | 15–120 | **15** 分钟 | 队列多数已运行此值；120 分钟 + 1.0 U/h 基础率时单个微剂量可达 2 U，需收紧 |
| `ApsUamMaxMinutesOfBasalToLimitSmb` | `uamsmbmaxminutes` | 30 | 15–120 | **20** 分钟 | 同上，UAM 路径 |

> 这是 auto-config 唯一会让某设置"不可达"的地方（V6 下高于上限的值无法维持），但因为只收紧，被接受。

---

## 十一、参数总表

| # | 参数（显示名） | 偏好键 | 出厂默认 | 偏好范围 | Auto-Config 写入范围 | 主要输入 | 加胰岛素？ | 受 TBR 守卫？ | 每周再推导？ |
|---|---|---|---|---|---|---|---|---|---|
| 1 | Aggression | `boost_v5_aggression` | 1.0 | 0.7–1.6 | 0.85 / 0.92 / 1.0（≤1.0） | TBR/严重低血糖 | 抬高是 | 是 | ✅ OFFSET |
| 2 | HypoCaution | `boost_v5_hypo_caution` | 1.0 | 1.0–2.0 | 1.0–2.0 | TBR/严重低血糖 | 下降是 | 下降是 | ✅ OFFSET |
| 3 | ConfirmedCapU | `boost_v5_confirmed_cap_u` | 2.5 | 0.0–7.5 | 1.5–7.5 | 手动 bolus p90、SMB p95 | 抬高是 | 是 | ✅ RATIO |
| 4 | CommittedCapU | `boost_v5_committed_cap_u` | 0.5 | 0.0–2.5 | 0.25–2.5 | SMB p75、TDD 中位数 | 抬高是 | 是 | ✅ RATIO |
| 5 | CumulativeSmbCap60Min | `boost_cumulative_smb_cap_60min` | 10.0 | 0.0–10.0 | 1.0–10.0 | 由 3、4 重算 | 抬高是 | 是 | ✅ COMPUTED |
| 6 | MaxIob | `boost_max_iob` | 1.0 | 0.1–12.0 | 0.1–12.0 | 现有 maxIOB | — | 否 | — |
| 7 | Bolus | `boost_bolus_cap` | 2.5 | 0.1–10.0 | 0.1–10.0 | 现有 max bolus | — | 否 | — |
| 8 | PrimerCapU | `boost_v5_primer_cap_u` | 0.0 | 0.0–2.5 | 0–committedCap | committedCap × 控制系数 | 是 | 仅放大时 | ✅ COMPUTED |
| 9 | TrancheThreshold | `boost_v5_tranche_threshold` | 0.48 | 0.20–0.80 | 0.20–0.80（网格 0.05） | 本人确认 episode | 降低是 | 降低是 | ✅（自身规则） |
| 10 | FastCarbConfirm | `boost_v5_fast_carb_confirm` | true | — | true / `!hypoProne` | hypoProne | ON 是 | ON 时 | ✅ |
| 11 | AggressiveEarlyConfirm | `boost_v5_aggressive_early_confirm` | false | — | `wellControlled` | wellControlled | ON 是 | ON 时 | ✅ |
| 12 | VelocityBudgetActive | `boost_v5_velocity_budget_active` | false | — | `wellControlled` | wellControlled + 实时门 | ON 是 | 下游实时门 | ❌ |
| 13 | PrimerTbrFallback | `boost_v5_primer_tbr_fallback` | false | — | `!wellControlled` | wellControlled | bolus 路径是 | 路径切换规则 | ✅ |
| 14 | MaxMinutesOfBasalToLimitSmb | `smbmaxminutes` | 30 | 15–120 | ≤15（只降） | 当前值 | 收紧 | 否 | 每周期 |
| 15 | UamMaxMinutesOfBasalToLimitSmb | `uamsmbmaxminutes` | 30 | 15–120 | ≤20（只降） | 当前值 | 收紧 | 否 | 每周期 |

---

## 十二、可观测性

每次运行的结果会被记录，便于现场诊断（[OpenAPSBoostV5Plugin.kt#L527-L530](file:///workspace/plugins/aps/src/androidMain/kotlin/app/aaps/plugins/aps/openAPSBoostV5/OpenAPSBoostV5Plugin.kt#L527-L530)）：

- **AAPS 日志**：每个旋钮的分类（applied / kept-user-tuned / suggested-not-applied / redriven / held 等）逐字记录，含理由；
- **用户通知**：仅在实际改动或有被扣留的建议时弹出横幅；
- **应用内滚动历史**；
- **面包屑**：`autocfg=`（onboarding）、`autordv=`（再推导）、`histsync=`（历史同步）会被 Boost 引擎每个周期回放到 reason 中，使 Nightscout 与 boost_decisions 始终携带当前状态。

每个旋钮的 `Outcome`（[BoostV5AutoConfigApply.kt#L185-L197](file:///workspace/plugins/aps/src/androidMain/kotlin/app/aaps/plugins/aps/openAPSBoostV5/BoostV5AutoConfigApply.kt#L185-L197)）包括：`APPLIED`、`KEPT_USER_TUNED`、`SUGGESTED_NOT_APPLIED_TBR`、`REDRIVEN`、`INSIDE_DEADBAND`、`AWAITING_CONFIRMATION`、`BASELINE_RECORDED`、`RETIRED_USER_EDITED`、`INSUFFICIENT_EVIDENCE`、`LOOSENING_HELD`、`AT_NEUTRAL_CEILING`。
