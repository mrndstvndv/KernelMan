# Plan: Touch Boost Control, CPU Scaling Telemetry & Battery Health Insights

## 1. Goals

Build the next cohesive upgrade to KernelMan on top of the Battery Monitor (`274d898`):

1. **Live Touch Boost (`powerhint.json`) Control — No Module, Zero Reboot:** Let users inspect and tame overly aggressive ROM `INTERACTION` touch-boost CPU floors (e.g. LineageOS `libperfmgr` pinning LITTLE/BIG/PRIME to `1.84 / 1.29 / 1.65 GHz` + `walt/sched_boost = 1` on every touch) directly inside KernelMan, save it per CPU Profile, and persist on boot—with instant Stock rollback and graceful hiding on unsupported devices.
2. **CPU Frequency Residency & Scaling Telemetry in Battery Monitor:** Capture per-cluster `time_in_state` deltas, checkpoint `scaling_min_freq` / `scaling_max_freq` / `governor`, `msm_performance/cpu_min_freq`, display brightness, and refresh rate—so AI agents and users can diagnose CPU boost/scaling waste directly from one Battery export without manual `adb` probing.
3. **Battery Health Prediction & Multi-Cycle Insights:** Derive fuel-gauge + coulomb-counter measured capacity, honest time-to-80% health projections, wear-stress breakdown (heat vs charge habit / Bypass), multi-cycle averages/trends, KernelMan CPU profile comparisons, and repeat offenders from the SQLite cycle history—presented minimally in M3 Expressive UI and included in JSON/Markdown agent exports.

---

## 2. Empirical Poco F6 Verification (Completed)

Verified live on Poco F6 (`peridot`, Android 16 / SDK 36, **SELinux Enforcing**):
- Stock file: `/vendor/etc/powerhint.json` (`u:object_r:vendor_configs_file:s0`).
- Service: `vendor.power-hal-aidl` (`android.hardware.power-service.lineage-libperfmgr`, context `u:r:hal_power_default:s0`).
- Staging a patched copy at `/dev/.kernelman_powerhint.json` with `chmod 0644` and `chcon u:object_r:vendor_configs_file:s0`, running `mount --bind /dev/.kernelman_powerhint.json /vendor/etc/powerhint.json` (in global mount namespace via `RootShell`'s `Shell.FLAG_MOUNT_MASTER`), and running `stop vendor.power-hal-aidl && start vendor.power-hal-aidl` reloads `libperfmgr` cleanly in <1s with **zero SELinux denials on `powerhint.json`**.
- `umount /vendor/etc/powerhint.json` + `stop/start vendor.power-hal-aidl` cleanly restores stock with zero reboot.

---

## 3. Pillar 1 — Live Touch Boost (`powerhint.json`) Control

### 3.1 New package `com.example.kernelman.powerhint`

| File | Responsibility |
|---|---|
| `TouchBoostModels.kt` | `TouchBoostPreset` (`STOCK`, `BALANCED`, `LIGHT`, `OFF`, `CUSTOM`), `TouchBoostConfig` (`@Serializable`, `preset`, `clusterMinFreqKhz: Map<String, Long>` [0 = off/no floor], `schedBoostEnabled: Boolean`), `TouchBoostSupportState` (`Supported(stockSummary, activeConfig, isOverridden)` \| `Unsupported(reason)`), `ParsedPowerHintInfo` (detected nodes, stock `INTERACTION` floors per policy, stock `sched_boost`). |
| `TouchBoostPatcher.kt` | Pure-Kotlin JSON parser & patcher using `kotlinx.serialization.json`. **Crucial `libperfmgr` rule:** every `Value` referenced by an `Actions` entry MUST exist in the referenced `Nodes` entry's `Values` array! When patching `INTERACTION` actions: (1) find the `cpu_min_freq` node (`Path` ending in `msm_performance/parameters/cpu_min_freq`), (2) optionally find the `sched_boost` node (`Path` ending in `walt/sched_boost`), (3) optionally find DDR min freq node (`bwmon-ddr/min_freq` — zeroed only on `OFF` if `"0"` is valid), (4) compute the formatted `cpu_min_freq` string (`"0:1113600 1:1113600 2:1113600 3:940800 ... 7:0"`) mapped from `CpuPolicy.relatedCpus` / policy clusters, (5) append any new value string to the node's `Values` array if not already present, (6) update ONLY `PowerHint == "INTERACTION"` action entries—never alter `LAUNCH`, `CAMERA_LAUNCH`, or any other hint! Also computes device-aware preset values snapped to each cluster's actual `availableFreqsKhz` (`BALANCED`: LITTLE nearest ≤ 1,150 MHz, BIG nearest ≤ 960 MHz, PRIME `0`, `schedBoost = false`; `LIGHT`: LITTLE nearest ≤ 905 MHz, BIG `0`, PRIME `0`, `schedBoost = false`; `OFF`: all `0`, `schedBoost = false`). |
| `TouchBoostApi.kt` | Root operations via `RootShell`: `inspect(cpuPolicies)` (checks `/vendor/etc/powerhint.json` + `vendor.power-hal-aidl` + whether currently bind-mounted + parses stock & active `INTERACTION` floors), `apply(config, cpuPolicies)`, and `restoreStock()`. **Safety invariants:** (a) cache original stock JSON to `/dev/.kernelman_powerhint_stock.json` ONLY when `/vendor/etc/powerhint.json` is NOT bind-mounted (if already mounted and cache missing, briefly unmount, copy stock, proceed); (b) never stack nested bind mounts (`umount /vendor/etc/powerhint.json 2>/dev/null || true` before `mount --bind`); (c) validate patched JSON parses cleanly before writing; (d) write via safe staging file `/dev/.kernelman_powerhint.json`, `chmod 0644`, `chcon u:object_r:vendor_configs_file:s0`, `mount --bind`, `stop vendor.power-hal-aidl && start vendor.power-hal-aidl`; (e) verify `init.svc.vendor.power-hal-aidl == running` within ~1.5s, and auto-rollback (`umount` + restart) if PowerHAL fails to come up! |

### 3.2 Integration with Profiles, Boot & UI

- **`CpuProfileModels.kt`:** Add optional `val touchBoost: TouchBoostConfig? = null` to `CpuProfile` and `KernelProfileSnapshot` (default `null` keeps all existing DataStore profiles 100% backwards-compatible).
- **`KernelProfileApplier.kt`:** If `profile.touchBoost != null`, apply it via `TouchBoostApi` (`STOCK` -> `restoreStock()`, otherwise `apply(...)`) when supported; if device does not support `powerhint.json`, log a warning and continue applying CPU/GPU policies cleanly.
- **`ApplyBootProfileWorker.kt`:** Automatically applies profile's `touchBoost` on boot via `KernelProfileApplier` with zero extra boot plumbing.
- **`CpuViewModel.kt` & `CpuScreen.kt`:**
  - Load `TouchBoostSupportState` alongside CPU/GPU policies.
  - Add a clean M3 Expressive **`TouchBoostCard`** in `CpuScreen` (below GPU cards, rendered only when supported):
    - Header: **Touch Boost** + `StatusPill` (`Stock` / `Balanced` / `Light` / `Off` / `Custom`) + subtle 1-line explanation of what the ROM's stock `INTERACTION` hint pins (e.g. *"Stock pins LITTLE 1.84 GHz · BIG 1.29 GHz · Prime 1.65 GHz on every touch"*).
    - Preset selector chips/segmented buttons: `Stock` · `Balanced` · `Light` · `Off` · `Custom`.
    - Smooth `AnimatedVisibility` showing per-cluster floor dropdowns (`Off` or any frequency from that cluster's `availableFreqsKhz`) + `WALT sched_boost on touch` switch when `Custom` is selected (or read-only preview of floors for presets).
    - Quick **Apply Touch Boost** / **Restore Stock** action (or saved directly with the profile, consistent with how CPU/GPU drafts work in `CpuScreen`!).
- **`ProfilesListScreen.kt` / `ProfileComponents.kt`:** Show a compact Touch Boost summary chip/line on saved profile cards when `profile.touchBoost != null`.

---

## 4. Pillar 2 — CPU Scaling, Frequency Residency & Display Telemetry

### 4.1 Non-Destructive SQLite Schema Migration (`v1 -> v2`)
**CRITICAL:** Preserve ALL existing recorded battery history in `kernelman_battery.db`! Bump `DB_VERSION = 2` and run `ALTER TABLE` statements in `onUpgrade(db, oldVersion, newVersion)`:
- On `cycles`: add `cpu_freq_residency_json TEXT` (per-cluster `time_in_state` residency summary for the cycle).
- On `telemetry_samples`: add:
  - `screen_brightness INTEGER` (0–255 / system setting when screen on)
  - `refresh_rate_hz REAL` (active display refresh rate from `DisplayManager` / `Display.mode.refreshRate` — zero root cost!)
  - `cpu_min_freqs_json TEXT` (`Map<String, Long>` policyName → `scaling_min_freq` kHz)
  - `cpu_max_freqs_json TEXT` (`Map<String, Long>` policyName → `scaling_max_freq` kHz)
  - `powerhal_min_boost TEXT` (compact raw `/sys/kernel/msm_performance/parameters/cpu_min_freq` or summary when non-zero)

### 4.2 Fast & Deep Collection Additions (`BatteryTelemetryApi.kt` & `BatteryStatsParser.kt`)
- **Fast tier (every checkpoint):**
  - Append 1 tiny loop to `fastCommand` reading `scaling_min_freq` and `scaling_max_freq` for `policy*` (and `/sys/kernel/msm_performance/parameters/cpu_min_freq` if readable).
  - Read screen brightness from Android `Settings.System.SCREEN_BRIGHTNESS` (only when screen on, zero root cost) and active refresh rate from `DisplayManager.getDisplay(Display.DEFAULT_DISPLAY)?.refreshRate` (zero root cost).
- **Deep tier (baseline & periodic deep checkpoints):**
  - Append `for p in /sys/devices/system/cpu/cpufreq/policy*; do ... cat $p/stats/time_in_state ...` into the existing batched deep shell call (`TIS|<policy>|<freq_khz>|<ticks>`).
  - Parse into `StatsSnapshot.cpuTimeInState: Map<String, Map<Long, Long>>` (`policyName -> (freqKhz -> ms)` where `ticks * 10L = ms`).
  - Diff and accumulate cleanly inside `BatteryStatsParser.delta` / `plus` / `StatsAnchor` across reboots and resets (exact same pattern as `wakeupSources`).
  - Persist per-cycle rolled-up `List<ClusterFreqResidency>` on `cycles.cpu_freq_residency_json` containing per cluster: `policyName`, `totalMs`, `topFrequencies` (top 5 freq + % share), `highBandPct` (% of time in top 25% of observed frequencies), `avgFreqMhz`, and `minPinnedPct` (% of screen-on checkpoints where `scaling_min_freq` was ≥ 2× the lowest observed frequency).

### 4.3 New Anomaly Rule (`BatteryAnomalyDetector.kt`)
- Add `AnomalyRule.BOOST_FLOOR_PINNED`:
  - Fires when a cycle has ≥ 4 screen-on unplugged checkpoints AND at least one CPU cluster had `scaling_min_freq` pinned well above its idle floor (e.g. `minFreqKhz >= maxOf(1_000_000L, hwMinKhz * 2)`) on ≥ 40% of screen-on checkpoints (or `powerhal_min_boost` active with elevated floors on ≥ 40% of screen-on checkpoints).
  - Severity: `WATCH` (40–65%) / `WARNING` (≥ 65% or paired with warm battery ≥ 37°C).
  - Plain-English summary: *"Touch boost kept your processor speed floor high on most of this cycle, adding extra heat and drain."*
  - Action hint: *"Open a profile in KernelMan and try Balanced Touch Boost to lower the touch floor."*
  - Raw evidence: per-cluster pinned %, observed min floors, high-band residency %, and active `powerhal_min_boost` sample.

---

## 5. Pillar 3 — Battery Health Prediction & Multi-Cycle Insights

### 5.1 Pure-Kotlin Analytics Engine (`BatteryInsightsCalculator.kt`)

Computes `BatteryInsights` cleanly from `cycles`, `plugSessions`, and `anomalies`:

1. **`BatteryHealthSummary`:**
   - **Fuel-gauge reported health:** latest `chargeFullUah / 1000` (`reportedFullMah`), `chargeFullDesignUah / 1000` (`designMah`), `reportedHealthPct`, `hardwareCycleCount`.
   - **Cycle-measured capacity (`measuredFullMah`, `measuredHealthPct`, `measurementCount`):**
     - Collect valid discharge estimates: cycles with `startPct - endPct >= 25` (or `dischargePctTotal >= 25` without top-ups) and `startChargeUah > endChargeUah > 0` → `(startChargeUah - endChargeUah) / ((startPct - endPct) / 100.0) / 1000.0`.
     - Collect valid charge estimates: non-bypass `PlugSession` rows with `deltaPct >= 20` and `endChargeUah > startChargeUah > 0` → `(endChargeUah - startChargeUah) / (deltaPct / 100.0) / 1000.0`.
     - Filter obvious outliers (`50%..115%` of `designMah`), then compute the **median** (robust against single noisy readings!).
   - **Health Prediction (`HealthProjection`, targeting 80% health threshold):**
     - Uses best available health (`reportedHealthPct ?: measuredHealthPct`).
     - **Lifetime wear rate** (when `hardwareCycleCount >= 20` and `healthPct < 99.5`): `wearPctPer100Cycles = (100.0 - healthPct) / (hardwareCycleCount / 100.0)` → `remainingCyclesTo80 = ((healthPct - 80.0) / wearPctPer100Cycles * 100.0).coerceAtLeast(0.0)`.
     - **Observed longitudinal slope** (when ≥ 10 cycles spanning ≥ 14 days have `chargeFullUah` or measured estimates): simple linear regression of `healthPct` vs `days` (if slope is negative and plausible `0.1%..30%/year`, prefer it and tag confidence = `MEASURED_TREND`).
     - **Daily cycle pace** (when recorded cycles span ≥ 24h): `equivalentFullCyclesPerDay = sum(dischargePctTotal / 100.0) / spanDays` → converts `remainingCyclesTo80` into `estimatedMonthsTo80`!
     - Confidence tier: `LIFETIME_BASELINE` (cycles only, < 24h history), `EARLY_ESTIMATE` (1–6 days observed), `OBSERVED_PACE` (≥ 7 days observed), `MEASURED_TREND` (≥ 14 days & ≥ 10 cycles with regression).
   - **Wear-Stress / Battery Care (`BatteryCareSummary`):**
     - Avg warm time per cycle (`≥ 38°C`, `≥ 42°C`), avg peak charging temp, avg peak charge `%`, total Bypass hours recorded.
     - Plain-English verdict highlighting what is helping (e.g. 80% charge limit / Bypass) vs the main aging factor (e.g. heat ≥ 38°C or hot charging).
2. **`CycleTrends`:**
   - Averages across recent cycles (up to last 7 cycles vs earlier cycles when ≥ 4 cycles exist): avg on-battery duration, avg screen-on time, avg active `%/hr`, avg standby `%/hr` (only from cycles with `screenOffMs >= 15m`!), avg deep sleep %, avg battery °C.
3. **`List<ProfileComparisonRow>`:**
   - Grouped by `activeProfileName`: cycle count, avg active `%/hr`, avg standby `%/hr`, avg battery °C, avg CPU °C, avg throttle count per cycle.
4. **`List<RepeatOffender>`:**
   - Apps/processes flagged in `≥ 2` distinct cycles (name, package/process, cycle count, most frequent rule).

### 5.2 Minimal M3 Expressive UI (`BatteryInsightsSheet` & compact entry card)
- On **`BatteryScreen.kt`**, keep the main layout ultra-clean:
  - Add a compact, glanceable **`BatteryHealthStripCard`** (single 2-line `KernelCard` below the 2×2 metric grid or above Plug-ins, showing e.g. `Battery health · 88%` + `~550 cycles to 80%` or `View health & trends →`).
  - Tapping opens **`BatteryInsightsSheet`** (`ModalBottomSheet`) containing:
    1. **Battery Health & Projection** (reported mAh & %, cycle-measured mAh when available, hardware cycles, remaining cycles + calendar estimate to 80% with honest confidence pill)
    2. **Battery Care** (plain-English wear-stress summary: heat above 38°C, charging peak temp, charge limit / Bypass credit)
    3. **Cycle Averages & Trends** (when ≥ 2 cycles)
    4. **CPU Profile Comparison** (when ≥ 2 profiles recorded, or compact active-profile summary)
    5. **Repeat Offenders** (hidden when empty)
    6. **CPU Frequency Residency (Current/Selected Cycle)** — clean compact per-cluster bar/summary showing top frequencies & high-band % so power users can see Touch Boost's effect right inside the app!

### 5.3 Agent Export Enrichment (`BatteryReportExporter.kt`)
- Bump `schemaVersion = 2` (additive fields, existing keys preserved).
- Add to `BatteryExportBundle`:
  - `healthSummary: BatteryHealthSummary?`
  - `cycleTrends: CycleTrends?`
  - `profileComparisons: List<ProfileComparisonRow>`
  - `repeatOffenders: List<RepeatOffender>`
  - Per-cycle `cpuFreqResidency: List<ClusterFreqResidency>` on `CycleExport`
  - Per-sample `screenBrightness`, `refreshRateHz`, `cpuMinFreqsKhz`, `cpuMaxFreqsKhz`, `powerHalMinBoost` on `TelemetrySample`
- Add compact sections to the **Markdown AI Brief**:
  - **Health & Projection** (fuel-gauge + cycle-measured mAh, wear rate, cycles/months to 80%, care summary)
  - **CPU Scaling & Residency** (per-cluster `time_in_state` high-band % + top freqs + min-freq pinning % + brightness/refresh summary per cycle)
  - **Profile Comparison** (when ≥ 2 profiles exist in scope)

---

## 6. Verification & Test Plan

1. **New & updated JVM unit tests:**
   - `TouchBoostPatcherTest`: verifies `powerhint.json` parsing & patching (real Poco F6 `powerhint.json` snippet fixture!), verifies `Values` array insertion, verifies `LAUNCH`/`CAMERA_LAUNCH` are untouched, verifies preset snapping to cluster `availableFreqsKhz`, verifies `OFF` & `CUSTOM` modes.
   - `BatteryInsightsCalculatorTest`: verifies fuel-gauge + cycle-measured capacity median (with outlier filtering), lifetime & observed-pace time-to-80% prediction, longitudinal regression slope, wear-stress verdict, low-sample standby exclusion in averages, profile comparison grouping, and repeat offenders.
   - `BatteryTelemetryParseTest` & `BatteryStatsParserTest`: verifies `TIS|` (`time_in_state`) parsing, `scaling_min_freq`/`scaling_max_freq`/`powerhal_min_boost` parsing, and `cpuTimeInState` delta/accumulation across reboots.
   - `BatteryAnomalyDetectorTest`: verifies `BOOST_FLOOR_PINNED` rule (fires on Poco F6-style pinned min floors, silent when idle floors stay low).
   - `BatteryReportExporterTest`: verifies `schemaVersion = 2` JSON round-trip, new Markdown sections (`## Health & projection`, `## CPU scaling`), and table column consistency.
2. **Database migration test / check:** Verify `onUpgrade(1 -> 2)` adds columns without touching existing rows.
3. **Build & test command:**
   `./gradlew :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease` — must pass with zero warnings and zero failures.
