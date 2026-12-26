# Plan: Persistent Battery Cycle, Power Drain & Thermal Monitor

## 1. Goal & Product Philosophy

Add a persistent, ultra-low-overhead monitoring service and M3 Expressive **Battery** tab to KernelMan that:

1. **Tracks how long charge cycles last** with full awareness of KernelMan's **Charge Limit** and **Bypass Charging** modes, while keeping **every raw plug-in / charge / bypass session** intact and visible.
2. **Correlates power drain with Battery + CPU heat and thermal throttling** by reusing KernelMan's existing `ThermalClassifier` sensor intelligence.
3. **Flags misbehaving apps and native/kernel processes** in calm, plain English that a non-technical person can understand at a glance—backed by deep technical evidence one tap away.
4. **Retains all historical data indefinitely by default** in local SQLite (WAL mode, zero auto-pruning by default).
5. **Exports clean, versioned, agent-ready diagnostics** (Markdown AI Brief, structured JSON bundle, raw SQLite DB, and zero-touch ADB/root CLI export) selectable by cycle(s) or day range.

---

## 2. Locked Product Decisions

| Decision | Choice |
|---|---|
| **Navigation** | Dedicated 4th top-level **Battery** tab in `FloatingNavBar` (`Home · Battery · Monitor · Bypass`) with live indicator dot when `BatteryMonitorService` is running. |
| **Cycle boundaries** | **Logical discharge cycles** split only after a **meaningful charge** (default: gained `≥ 15%` OR reached `≥ 80%` / active charge limit). Brief top-ups and Bypass Charging sessions stay annotated inside the active cycle without resetting it, **and every raw plug/unplug session is stored and exposed** in both UI and exports. |
| **Notifications** | **Quiet by default**: low-priority ongoing foreground notification with calm glanceable stats + tap-to-open Battery tab + Stop action. High-severity anomaly/overheat alerts are **opt-in** (default off) with cooldowns. |
| **Storage & Retention** | Local **SQLite (`SQLiteOpenHelper`, WAL mode)** — no KSP/Room Gradle plugin overhead. **Keep all data indefinitely by default** (no auto-pruning by default). Optional manual storage stats, retention override, and raw `.db` export. |
| **Thermal telemetry** | Track **Battery °C**, **CPU °C (peak & avg)**, **Board/Skin °C**, and **active thermal throttling** alongside every power checkpoint and cycle rollup. |
| **Agent extraction** | Scoped export (**Current cycle**, **Selected cycle(s)**, **Last N cycles**, **Last N days**, **Custom range**, **All data**) in **Copy AI Brief (Markdown)**, **Share/Save JSON (`schemaVersion: 1`)**, **Share/Save Raw `.db`**, plus **ADB/root CLI broadcast trigger**. |

---

## 3. Architecture & File Map

### 3.1 New `battery` package (`app/src/main/java/com/example/kernelman/battery/`)

| File | Responsibility |
|---|---|
| `BatteryModels.kt` | Core domain models (`BatteryCycle`, `PlugSession`, `TelemetrySample`, `AppPowerUsage`, `KernelWakelockDelta`, `HeatSpike`, `BatteryAnomaly`, `MonitorPreferences`, `ExportScope`, `BatteryExportBundle` with `schemaVersion = 1`). |
| `BatteryMonitorPreferences.kt` | Preferences DataStore (`battery_monitor_prefs`): `monitoringEnabled` (default `false` until user enables), `startOnBoot` (default `true` when monitoring enabled), `alertsEnabled` (default `false`), `meaningfulChargeDeltaPct` (default `15`), `retentionDays` (default `0` = keep forever). |
| `BatteryTelemetryApi.kt` | Batched root shell reader using `RootShell`: resolves & caches CPU/skin/battery thermal zone paths once via `ThermalClassifier`, reads sysfs battery + thermal + cooling devices + bypass FCC/USB state, `/proc/[pid]/stat` top CPU processes, `/sys/class/wakeup/*` wakeup sources, and `dumpsys batterystats --checkin`. Includes graceful non-root fallback using Android `BatteryManager` + `SystemClock`. |
| `BatteryStatsParser.kt` | Pure-Kotlin parser for `dumpsys batterystats --checkin` + delta calculator between baseline and current snapshots. Extracts per-UID estimated mAh, foreground/background CPU ms, partial wakelocks (with tag names & durations), alarm wakeups, job/sync time, mobile/Wi-Fi bytes, kernel wakelocks (`kwl`), and wakeup reasons (`wr`). Safely handles Android counter resets and reboots without negative deltas. |
| `BatteryCycleEngine.kt` | Pure-Kotlin state machine managing logical cycles, raw plug sessions (`CHARGE` / `BYPASS` / `TOP_UP`), Bypass Charging detection (`usbOnline == true && fccUa <= 500_000L`), screen-on/screen-off/deep-sleep/awake accounting (`elapsedRealtime` vs `uptimeMillis`), drain rates (`%/hr`, avg `mW`/`W`, remaining time estimate), thermal rollups (`avg`/`peak` battery & CPU °C, warm duration `≥ 38°C` & `≥ 42°C`, throttling count), and `HeatSpike` detection. |
| `BatteryAnomalyDetector.kt` | Pure-Kotlin deterministic rule engine emitting `BatteryAnomaly` items (`WATCH`, `WARNING`, `HIGH`) with plain-English headline, human explanation, actionable hint, and structured raw evidence map. |
| `BatteryDatabase.kt` | `SQLiteOpenHelper` (`kernelman_battery.db`, WAL mode, foreign keys, indexes). Full CRUD, cycle/date-range queries, DB size & row-count stats, manual clear/prune helpers, and WAL-checkpointed copy for raw `.db` export. |
| `BatteryMonitorService.kt` | Persistent `specialUse` foreground service (matching `ThermalOverlayService` pattern). Event-driven broadcast receivers (`ACTION_BATTERY_CHANGED`, `ACTION_POWER_CONNECTED`, `ACTION_POWER_DISCONNECTED`, `ACTION_SCREEN_ON`, `ACTION_SCREEN_OFF`, `ACTION_SHUTDOWN`) + low-overhead checkpointing (zero wakelocks, never wakes device from Doze). Exposes `isRunning: StateFlow<Boolean>` and `liveSummary: StateFlow<...>`. Posts low-priority ongoing notification + opt-in alert channel with per-rule cooldown. |
| `BatteryReportExporter.kt` | Builds canonical JSON (`schemaVersion = 1`) and token-efficient Markdown AI Brief for any `ExportScope`, writes export files to `cacheDir/battery_exports/` (shared via `FileProvider`), copies raw `.db`, and writes deterministic files for CLI/ADB pulls. |
| `BatteryExportReceiver.kt` | Non-exported `BroadcastReceiver` handling `com.example.kernelman.battery.ACTION_EXPORT_REPORT` (invokable via `su -c am broadcast`). Generates a fresh snapshot + export file and logs the output path so local coding/diagnostic agents can pull fresh telemetry in one `adb` command. |

### 3.2 UI & Navigation files (`app/src/main/java/com/example/kernelman/ui/`)

| File | Changes |
|---|---|
| `NavigationKeys.kt` | Add `@Serializable data object Battery : NavKey`. |
| `Navigation.kt` | Add `TopLevelTab.BATTERY` keep-alive slot, Activity-scoped `BatteryViewModel`, pass `batteryActiveDot = isBatteryMonitorRunning` to `FloatingNavDock`, map `Battery` in `toTopLevelTab()`. |
| `component/FloatingNavBar.kt` | Add `BATTERY("Battery", KernelIcons.BatteryFilled, KernelIcons.BatteryOutlined)` between `HOME` and `MONITOR`. Widen dock bounds to `widthIn(min = 276.dp, max = 336.dp)` with compact horizontal padding so 4 tabs + animated Home FAB fit cleanly on 360dp+ viewports. |
| `component/KernelIcons.kt` | Add crisp 24dp vector icons (`BatteryFilled`, `BatteryOutlined`, `Export`, `Copy`, `Share`, `Moon`, `Plug`, `Thermometer`, `Warning`, `Database`, `Tune`). |
| `screen/BatteryScreen.kt` | Main M3 Expressive Battery screen + bottom sheets (App/Process Inspector, Thermal Breakdown, Export for AI Agent, Monitor Settings & Storage). |
| `screen/BatteryViewModel.kt` | Loads cycles/samples/anomalies/plug sessions from `BatteryDatabase`, observes `BatteryMonitorService` live state + `BatteryMonitorPreferences`, resolves app labels & icons via `PackageManager` (cached), triggers manual refresh & exports. |
| `component/BatteryComponents.kt` | Reusable visual components: Hero Cycle Card + interactive Canvas timeline (`Battery` \| `Heat` modes with scrub tooltip), 2×2 Metric Grid, Needs Attention alert rows, Top Power Consumers list (`Apps` \| `System & Processes`), expandable Raw Plug-ins & Charges list, Cycle History chip strip. |
| `MainActivity.kt` | Extend `resolveTileDestination` / intent routing to support `EXTRA_DESTINATION = "battery"` when tapping `BatteryMonitorService`'s notification. |
| `boot/BootCompletedReceiver.kt` | Auto-start `BatteryMonitorService` after `BOOT_COMPLETED` when `monitoringEnabled && startOnBoot` (using `ContextCompat.startForegroundService`, consistent with Android 12+ `BOOT_COMPLETED` FGS exemptions for `specialUse` or WorkManager fallback with error logging). |
| `AndroidManifest.xml` & `res/xml/file_paths.xml` | Register `BatteryMonitorService` (`foregroundServiceType="specialUse"`), `BatteryExportReceiver` (`exported="false"`), and `androidx.core.content.FileProvider` (`${applicationId}.fileprovider`) for safe sharing of JSON/Markdown/`.db` files. |

---

## 4. Event-Driven Collection & Low-Overhead Strategy

To ensure the service uses negligible battery:

1. **Zero periodic wake locks / zero `AlarmManager` wakeups:**
   - Never acquire a `WakeLock` to wake a sleeping device.
   - `ACTION_BATTERY_CHANGED`, `ACTION_POWER_CONNECTED/DISCONNECTED`, and `ACTION_SCREEN_ON/OFF` are delivered passively by Android while the system is already awake.
2. **When a checkpoint runs:**
   - **Immediate transitions:** Plug-in, Unplug, Bypass state change, Screen-Off, Screen-On (after screen was off ≥ 2 min), `ACTION_SHUTDOWN`, and `BOOT_COMPLETED`.
   - **While discharging & awake:** Every **2% battery drop** OR **≥ 15 minutes** since the previous sample (whichever comes first, checked passively inside `ACTION_BATTERY_CHANGED`).
   - **While charging / bypass:** Every **5% battery change** OR **≥ 10 minutes** (captures charge curve and charging heat without spam).
   - **On-demand:** When the user opens/refreshes the Battery tab or triggers an export.
3. **Two-tier root sampling cost control:**
   - **Fast tier (every checkpoint, ~5–15ms):** Single batched `RootShell` command reading cached sysfs paths (battery capacity/charge_counter/voltage/current/temp/fcc/usb_online/real_type + cached CPU/skin thermal zones + cooling devices throttling count + top foreground package via `dumpsys activity` or `/proc` only if screen on).
   - **Deep tier (cycle start/end, screen-on after ≥ 10 min standby, every ≥ 5% drop, heat spike detected, or on-demand UI/export):** Runs `dumpsys batterystats --checkin` + lightweight `/proc/[pid]/stat` top-CPU process snapshot + `/sys/class/wakeup/*` snapshot, computes deltas against the cycle's baseline anchor, updates `app_usage_snapshots` & `kernel_wakelocks`, and runs `BatteryAnomalyDetector`.
4. **Reboot & counter-reset continuity:**
   - Each cycle stores cumulative rolled-up counters (`accumulated_*`) plus the current baseline anchor (`anchor_elapsed_ms`, `anchor_uptime_ms`, `anchor_batterystats_json`).
   - If a reboot or Android `batterystats` auto-reset is detected (monotonic counter drops below anchor), the engine folds the last known delta into cumulative totals and re-anchors cleanly—no lost progress, no negative numbers.
5. **Active KernelMan profile tagging:**
   - Reads `CpuProfileRepository(context).state.first()` at cycle start (and updates if profile changes) so every cycle knows which CPU/GPU profile was active (`active_profile_id`, `active_profile_name`).

---

## 5. Logical Cycles & Raw Plug Sessions

### Meaningful-charge cycle rule
- When **unplugged** with no active cycle → create an `ACTIVE` cycle (`start_pct`, `start_charge_uah`, timestamp, baseline snapshot).
- When **plugged in**:
  - Always open a new row in `plug_sessions` recording exact `started_at_ms`, `start_pct`, `charger_type` (`real_type` / `BatteryManager.EXTRA_PLUGGED`), and track `peak_watts`, `avg_watts`, `peak_battery_temp_c`, `peak_cpu_temp_c`.
  - Detect **Bypass Charging**: if `usb_online == 1 && fcc_ua <= 500_000L` (same heuristic as `ThermalOverlayService`), mark the plug session `kind = BYPASS` (or split if user toggles bypass mid-charge). Time spent in Bypass is tracked in `cycle.bypass_ms` and excluded from discharge drain-rate math.
- When **unplugged again**:
  - Close the `plug_sessions` row (`ended_at_ms`, `end_pct`, `delta_pct`).
  - Determine if this was a **meaningful charge**:
    - `kind != BYPASS` AND (`delta_pct >= meaningfulChargeDeltaPct` [default 15%] OR `end_pct >= 80` OR `end_pct >= activeChargeLimitPct`).
  - If **meaningful**: mark `plug_sessions.ended_cycle = 1`, finalize the previous cycle (`status = COMPLETED`, `ended_at_ms = plugSession.startedAtMs`), and start a brand-new `ACTIVE` cycle from the unplug timestamp.
  - If **brief top-up or Bypass**: mark `plug_sessions.kind = TOP_UP` (or `BYPASS`), `ended_cycle = 0`, increment `cycle.top_up_count`, and continue the existing active cycle (subtracting gained % / charging time cleanly when computing discharge drain rates so top-ups don't distort `%/hr`).

---

## 6. SQLite Schema (`kernelman_battery.db`, WAL Mode)

Retention default: **`retentionDays = 0` (keep all records forever)**. No background auto-pruning unless the user explicitly chooses a retention window in Monitor Settings.

1. **`cycles`**
   - `id INTEGER PRIMARY KEY AUTOINCREMENT`
   - `started_at_ms INTEGER NOT NULL`, `ended_at_ms INTEGER`, `status TEXT NOT NULL` (`ACTIVE` | `COMPLETED`)
   - `start_pct INTEGER`, `end_pct INTEGER`, `start_charge_uah INTEGER`, `end_charge_uah INTEGER`
   - `charge_full_uah INTEGER`, `charge_full_design_uah INTEGER`, `hardware_cycle_count INTEGER`
   - `active_profile_id TEXT`, `active_profile_name TEXT`
   - `screen_on_ms INTEGER`, `screen_off_ms INTEGER`, `deep_sleep_ms INTEGER`, `awake_screen_off_ms INTEGER`
   - `bypass_ms INTEGER`, `charging_ms INTEGER`, `top_up_count INTEGER`
   - `discharge_pct_total REAL`, `screen_on_drop_pct REAL`, `screen_off_drop_pct REAL`
   - `avg_active_mw REAL`, `avg_standby_mw REAL`
   - `battery_temp_avg_c REAL`, `battery_temp_peak_c REAL`, `cpu_temp_avg_c REAL`, `cpu_temp_peak_c REAL`, `skin_temp_peak_c REAL`
   - `battery_warm_38_ms INTEGER`, `battery_warm_42_ms INTEGER`, `throttle_event_count INTEGER`
   - `baseline_stats_json TEXT`, `accumulated_stats_json TEXT`, `latest_stats_json TEXT`
   - Index: `idx_cycles_started_at(started_at_ms DESC)`

2. **`plug_sessions`** (every raw plug/unplug/charge/bypass event)
   - `id INTEGER PRIMARY KEY AUTOINCREMENT`
   - `cycle_id INTEGER REFERENCES cycles(id) ON DELETE CASCADE`
   - `started_at_ms INTEGER NOT NULL`, `ended_at_ms INTEGER`
   - `kind TEXT NOT NULL` (`CHARGE` | `BYPASS` | `TOP_UP`)
   - `ended_cycle INTEGER NOT NULL DEFAULT 0`
   - `start_pct INTEGER`, `end_pct INTEGER`, `delta_pct INTEGER`
   - `start_charge_uah INTEGER`, `end_charge_uah INTEGER`
   - `charger_type TEXT`
   - `avg_watts REAL`, `peak_watts REAL`
   - `avg_battery_temp_c REAL`, `peak_battery_temp_c REAL`, `peak_cpu_temp_c REAL`
   - Index: `idx_plug_sessions_cycle(cycle_id, started_at_ms)` & `idx_plug_sessions_started(started_at_ms DESC)`

3. **`telemetry_samples`** (time-series points for charts & agent analysis)
   - `id INTEGER PRIMARY KEY AUTOINCREMENT`
   - `cycle_id INTEGER REFERENCES cycles(id) ON DELETE CASCADE`
   - `ts_ms INTEGER NOT NULL`, `trigger TEXT NOT NULL`
   - `capacity_pct INTEGER`, `charge_uah INTEGER`, `voltage_mv INTEGER`, `current_ma INTEGER`, `power_mw INTEGER`
   - `battery_temp_c REAL`, `cpu_temp_c REAL`, `cpu_temp_avg_c REAL`, `skin_temp_c REAL`
   - `is_throttling INTEGER NOT NULL DEFAULT 0`
   - `screen_on INTEGER NOT NULL`, `usb_online INTEGER NOT NULL`, `is_charging INTEGER NOT NULL`, `is_bypass INTEGER NOT NULL`
   - `elapsed_realtime_ms INTEGER`, `uptime_ms INTEGER`
   - `foreground_package TEXT`, `top_processes_json TEXT`
   - Index: `idx_samples_cycle_ts(cycle_id, ts_ms)` & `idx_samples_ts(ts_ms)`

4. **`app_usage_snapshots`** (latest computed delta per UID/process for each cycle)
   - `id INTEGER PRIMARY KEY AUTOINCREMENT`
   - `cycle_id INTEGER NOT NULL REFERENCES cycles(id) ON DELETE CASCADE`
   - `uid INTEGER NOT NULL`, `package_name TEXT`, `process_name TEXT`, `display_label TEXT`, `is_system INTEGER NOT NULL`
   - `estimated_mah REAL`, `drain_share_pct REAL`
   - `fg_cpu_ms INTEGER`, `bg_cpu_ms INTEGER`, `wakelock_ms INTEGER`, `top_wakelocks_json TEXT`
   - `alarm_wakeups INTEGER`, `job_ms INTEGER`, `mobile_bytes INTEGER`, `wifi_bytes INTEGER`
   - `fg_time_ms INTEGER`, `bg_time_ms INTEGER`, `proc_cpu_ticks INTEGER`
   - `peak_battery_temp_c REAL`, `peak_cpu_temp_c REAL`
   - Unique index: `idx_app_usage_cycle_uid(cycle_id, uid, process_name)`

5. **`kernel_wakelocks`** (per-cycle kernel wakelocks, wakeup reasons, wakeup sources)
   - `id INTEGER PRIMARY KEY AUTOINCREMENT`
   - `cycle_id INTEGER NOT NULL REFERENCES cycles(id) ON DELETE CASCADE`
   - `kind TEXT NOT NULL` (`KWL` | `WAKEUP_REASON` | `WAKEUP_SOURCE`)
   - `name TEXT NOT NULL`, `duration_ms INTEGER NOT NULL`, `count INTEGER NOT NULL`
   - Index: `idx_kwl_cycle(cycle_id, duration_ms DESC)`

6. **`heat_spikes`** (correlated thermal spike windows)
   - `id INTEGER PRIMARY KEY AUTOINCREMENT`
   - `cycle_id INTEGER NOT NULL REFERENCES cycles(id) ON DELETE CASCADE`
   - `started_at_ms INTEGER NOT NULL`, `ended_at_ms INTEGER`
   - `peak_battery_temp_c REAL`, `peak_cpu_temp_c REAL`
   - `screen_on INTEGER NOT NULL`, `is_charging INTEGER NOT NULL`, `is_bypass INTEGER NOT NULL`, `throttling INTEGER NOT NULL`
   - `foreground_package TEXT`, `top_processes_json TEXT`
   - Index: `idx_heat_spikes_cycle(cycle_id, started_at_ms)`

7. **`anomalies`** (plain-English flags + raw evidence)
   - `id INTEGER PRIMARY KEY AUTOINCREMENT`
   - `cycle_id INTEGER NOT NULL REFERENCES cycles(id) ON DELETE CASCADE`
   - `detected_at_ms INTEGER NOT NULL`, `rule_id TEXT NOT NULL`, `severity TEXT NOT NULL` (`WATCH` | `WARNING` | `HIGH`)
   - `uid INTEGER`, `package_name TEXT`, `process_name TEXT`, `display_name TEXT`
   - `title TEXT NOT NULL`, `plain_summary TEXT NOT NULL`, `action_hint TEXT NOT NULL`, `evidence_json TEXT NOT NULL`
   - Index: `idx_anomalies_cycle(cycle_id, severity)`

---

## 7. Misbehaving App, Process & Thermal Flagging Rules

Each rule emits a calm, human-friendly summary plus raw JSON evidence:

| Rule ID | Condition (Evaluated on Cycle Data) | Severity | Plain-English Example |
|---|---|---|---|
| `BG_DRAIN` | App/UID background mAh ≥ 8% of cycle drain (or bg CPU ≥ 4 min/hr of standby) | `WARNING` / `HIGH` (≥15%) | *"Instagram used 14% of your battery in the background"* |
| `SLEEP_BLOCKER` | Partial or kernel wakelock ≥ 5 min/hr of screen-off time (≥ 15 min total), OR Deep Sleep < 70% during ≥ 1h standby | `WARNING` / `HIGH` (<50% deep sleep) | *"Google Play Services kept your phone awake for 42m with the screen off"* |
| `WAKEUP_STORM` | Alarm/job wakeups ≥ 20/hr while screen off (min 30 wakeups) | `WATCH` / `WARNING` (≥50/hr) | *"App X woke your phone 84 times while idle"* |
| `POCKET_HEAT` | Unplugged & screen-off heat spike: Battery ≥ 38°C or CPU ≥ 55°C | `WARNING` / `HIGH` (Bat ≥ 41°C) | *"Phone got warm (39.8°C) while idle — `media.extractor` kept CPU busy"* |
| `HOT_CHARGING` | Charging session battery peak ≥ 42°C (≥ 44°C = `HIGH`) | `WARNING` / `HIGH` | *"Charging ran hot — battery peaked at 43.2°C"* |
| `SUSTAINED_HEAT_THROTTLE` | Active use battery ≥ 42°C or CPU ≥ 75°C with thermal throttling ≥ 3 checkpoints | `WATCH` / `WARNING` | *"CPU ran hot (78°C) and throttled during Genshin Impact"* |
| `RUNAWAY_DRAIN_SPIKE` | Screen-off drain ≥ 3.5%/hr over ≥ 30 min, or sudden process CPU spike | `WARNING` / `HIGH` (≥6%/hr) | *"Standby drain jumped to 4.8%/hr — check top background processes"* |
| `BG_NETWORK_CHATTER` | Heavy screen-off mobile/Wi-Fi transfer (≥ 100 MB bg) paired with active radio | `WATCH` | *"App Y used 165 MB in the background"* |

---

## 8. Minimal, Glanceable M3 Expressive UI Specification

Grounded in KernelMan's existing M3 Expressive system ([DesignPrimitives.kt](file:///Volumes/realme/Dev/KernelMan/app/src/main/java/com/example/kernelman/ui/component/DesignPrimitives.kt), [Theme.kt](file:///Volumes/realme/Dev/KernelMan/app/src/main/java/com/example/kernelman/ui/theme/Theme.kt), [Type.kt](file:///Volumes/realme/Dev/KernelMan/app/src/main/java/com/example/kernelman/ui/theme/Type.kt)):

- **From M3:** Container roles (`surfaceContainerLow` for cards, `surfaceContainerHigh` for inner tiles/pills, `onSurface` / `onSurfaceVariant` for text), `CornerLargeIncreased` (`20dp`) for cards, optical nested roundness (`12dp` inner tiles inside `20dp` card with `8dp` padding delta, `24dp` hero card), `displaySmall` (`36sp` / `44sp`, Medium) + `tabular()` for hero duration, emphasized `labelMedium` (`12sp`, Bold) for selected tabs/pills, expressive springs (`damping = 0.8, stiffness = 380` spatial; `damping = 1.0, stiffness = 1600` effects).
- **Design decisions (not in M3):** 2-mode hero timeline toggle (`Battery` | `Heat`), 2×2 metric strip, hidden-when-empty Needs Attention card, dual `Apps` | `System & Processes` segmented switch, expandable raw Plug-ins drawer.

### Screen Layout (Top to Bottom)

1. **Top App Bar (`TopAppBar`, pinned):**
   - Title: **Battery**
   - Trailing actions:
     - **Export for AI** tonal icon button (opens Export Bottom Sheet)
     - **Settings / Monitor Controls** icon button (service toggle, start on boot, quiet/opt-in alerts, OEM battery-restriction shortcut, DB size + manual retention/clear)
2. **Monitoring Off / Setup Banner (only shown if service isn't running yet):**
   - Clean, inviting `KernelCard` with 1-tap **Start Battery Monitor** primary button + one-line explanation (*"Runs quietly in the background to track charge cycles, battery & CPU heat, and spot draining apps."*).
3. **Cycle Selector Strip (horizontal scrollable pills):**
   - `Current` · `Yesterday · 19h 40m` · `Dec 24 · 22h 15m` · … (shows active profile badge if set).
4. **Hero Card (`24dp` corner radius — the screen's single hero moment):**
   - Top row:
     - Left: Huge tabular duration (`14h 20m` on battery) + subtle subtitle (`80% → 24% · ~5h 10m left`, or `Completed · 80% → 18%`, plus active CPU profile tag if present).
     - Right: Calm semantic `StatusPill`:
       - Green (`StatusGreenContainer*`): **Running smoothly**
       - Amber (`StatusAmberContainer*`): **2 need attention**
       - Error (`errorContainer`): **Heavy drain**
   - **Interactive Minimal Canvas Chart** (`168dp` height) with subtle `Battery` | `Heat` pill switch in the top-right corner:
     - **`Battery` mode:** Smooth % curve (`primary`), subtle shaded vertical bands for Screen-On vs Standby, soft green tint for Charging/Bypass top-up windows, subtle warm amber highlight along segments where battery ≥ 38°C or CPU ≥ 70°C, and small plug-in marker dots.
     - **`Heat` mode:** Clean dual-line curve — **Battery °C** (solid warm/teal line) + **CPU °C** (lighter dashed/translucent secondary line), subtle horizontal threshold hairline at 40°C battery, and throttling tick marks.
     - **Touch scrub:** Dragging across the chart shows a clean floating pill with exact timestamp, `%`, `W`, `Battery °C`, `CPU °C`, and foreground app at that moment.
5. **2×2 Minimal Metric Grid (`12dp` inner tiles):**
   - **Screen On:** `4h 12m` · `8.4%/hr`
   - **Standby:** `10h 08m` · `0.9%/hr`
   - **Deep Sleep:** `89%` · *"Rested"* (or *"Restless"* in amber if <70%)
   - **Heat:** `31.4°C` avg · *"Cool"* (or `41.2°C peak` amber pill; tapping opens **Thermal Breakdown Bottom Sheet** with Battery avg/peak, CPU avg/peak, Skin peak, time spent ≥38°C / ≥42°C, throttling count, and any recorded Heat Spikes).
6. **Needs Attention Card (omitted completely when 0 anomalies):**
   - Clean rows: App icon (or system gear/chip icon) + app/process name + plain-English one-liner + severity pill.
   - Tapping opens the **App / Process Inspector Bottom Sheet**:
     - Plain-English verdict & *"What you can do"* tip
     - Quick action button: **Open App Info** (`ACTION_APPLICATION_DETAILS_SETTINGS` for user apps so they can restrict background or force stop)
     - Expandable **Technical Details** section (UID, package/process, estimated mAh, fg/bg CPU time, top partial wakelocks with durations, alarm wakeups, peak temp while active, raw evidence values).
7. **Top Power Consumers Card:**
   - Header with clean segmented toggle: **Apps** | **System & Processes** (defaults to `Apps` so normal users see familiar icons & names; 1 tap exposes `system_server`, `kworker`, kernel wakelocks, native daemons).
   - Minimal ranked list: App icon + name + sleek proportional horizontal pill bar (`primary` / `amber` if flagged) + `% share` + subtle `mAh · active / bg` subtitle. Tapping any row opens the same Inspector Bottom Sheet.
8. **Raw Plug-ins & Charges Card (collapsed summary row by default, expandable with expressive spring):**
   - Summary line: e.g. *"2 plug-ins this cycle · 1 top-up (+9%) · 1 bypass (45m)"* (or *"Last charge: 18% → 80% in 38m · peak 38.4°C"*).
   - Expanding reveals the **raw plug session list** with exact plug/unplug times, kind pill (`Charge` / `Top-up` / `Bypass`), `start% → end%`, charger type, avg/peak Watts, and peak Battery & CPU °C.

---

## 9. Agent-Ready Data Extraction

### 9.1 In-App Export Bottom Sheet
1. **Scope Picker:**
   - `Current cycle`
   - `Selected cycle` (if viewing a past cycle)
   - `Last 3 cycles` / `Last 7 cycles` / `Last 30 cycles`
   - `Last 24 hours` / `Last 7 days` / `Last 30 days`
   - `All recorded data`
2. **Actions:**
   - **Copy AI Brief (Markdown):** Copies a concise, token-optimized diagnostic report directly to clipboard (header with device/kernel/battery health/active profile, cycle comparison table, anomalies with evidence, thermal summary + heat spikes, top apps/processes/wakelocks, raw plug sessions).
   - **Share / Save Full JSON (`battery-report-YYYYMMDD-HHMM.json`):** Versioned (`schemaVersion: 1`) complete structured payload via Android Share Sheet (`FileProvider`) containing:
     - `schemaVersion`, `exportedAtMs`, `exportScope`
     - `device`: model, manufacturer, Android SDK/release, kernel version, battery design/full capacity mAh, active KernelMan profile
     - `cycles[]`: full rollups (duration, SOT, screen-off, deep sleep, drain rates, thermal avgs/peaks/warm durations, throttling count)
     - `plugSessions[]`: every raw plug/charge/bypass event in scope (exact timestamps, % delta, charger type, W, peak temps, `endedCycle`)
     - `timelineSamples[]`: all recorded samples in scope (`tsMs`, `trigger`, `pct`, `mV`, `mA`, `mW`, `batteryTempC`, `cpuTempC`, `skinTempC`, `throttling`, `screenOn`, `usbOnline`, `charging`, `bypass`, `fgPackage`, `topProcesses`)
     - `appUsage[]` & `kernelWakelocks[]` per cycle
     - `heatSpikes[]` & `anomalies[]` with full raw evidence
   - **Share / Save Raw SQLite DB (`kernelman_battery_YYYYMMDD-HHMM.db`):** Safely WAL-checkpoints and exports a copy of the full database for Python/SQL/agent offline analysis.

### 9.2 Zero-Touch ADB / Local Agent Extraction
Non-exported `BatteryExportReceiver` (`com.example.kernelman.battery.ACTION_EXPORT_REPORT`):
```bash
# Example local agent pull:
adb shell su -c "am broadcast -a com.example.kernelman.battery.ACTION_EXPORT_REPORT \
  -n com.example.kernelman/.battery.BatteryExportReceiver \
  --es scope last_7_days --es format json \
  --es out_path /sdcard/Download/kernelman-battery-report.json"
adb pull /sdcard/Download/kernelman-battery-report.json .
```
Supports `--es scope` (`current`, `last_3_cycles`, `last_7_cycles`, `last_1_days`, `last_7_days`, `last_30_days`, `all`), `--es format` (`json`, `markdown`), and optional `--es out_path` (defaults to app external files dir `/sdcard/Android/data/com.example.kernelman/files/exports/latest.<ext>`).

---

## 10. Notifications & OEM Reliability

- **Ongoing service channel (`battery_monitor_ongoing`, `IMPORTANCE_LOW`, no sound/badge):**
  - Calm live text: e.g. `14h 20m · 80% → 42% · 0.9%/hr standby · 31°C` (or `Charging · 68% · +18.2W · 36.4°C`, or `Bypass · 80% · 33.1°C`).
  - Tap opens `MainActivity` directly onto the **Battery** tab.
  - Action button: `Stop`.
- **Opt-in alert channel (`battery_monitor_alerts`, `IMPORTANCE_DEFAULT`, disabled by default):**
  - Fires only when `alertsEnabled == true` and a `HIGH`-severity anomaly is detected (e.g., pocket heat ≥ 41°C, hot charging ≥ 44°C, runaway standby drain ≥ 6%/hr), with a 60-minute per-rule cooldown.
- **Battery Optimization Exemption Helper (in Monitor Settings sheet):**
  - Checks `PowerManager.isIgnoringBatteryOptimizations(packageName)` and offers a 1-tap button to open `ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS` so HyperOS/MIUI/OEM killers don't terminate the persistent service.

---

## 11. Verification & Test Plan

1. **Pure JVM unit tests** (`app/src/test/java/com/example/kernelman/battery/`):
   - `BatteryStatsParserTest`: parses realistic `dumpsys batterystats --checkin` outputs (UID power, CPU fg/bg, partial wakelocks, wakeups, kernel wakelocks, wakeup reasons) and verifies clean delta math including counter reset / reboot clamping.
   - `BatteryCycleEngineTest`: verifies meaningful charge split (≥ 15% gain or ≥ 80% / charge limit), brief top-ups staying in cycle with raw `PlugSession` preserved, Bypass Charging exclusion from discharge drain rates, screen-on / screen-off / deep-sleep math, thermal rollups, and `HeatSpike` detection.
   - `BatteryAnomalyDetectorTest`: verifies each flagging rule (`BG_DRAIN`, `SLEEP_BLOCKER`, `WAKEUP_STORM`, `POCKET_HEAT`, `HOT_CHARGING`, `SUSTAINED_HEAT_THROTTLE`, `RUNAWAY_DRAIN_SPIKE`, `BG_NETWORK_CHATTER`), plain-English output, and zero false positives on healthy cycles.
   - `BatteryReportExporterTest`: verifies JSON (`schemaVersion = 1`) serialization round-trip, Markdown brief formatting, and cycle/day scope filtering.
   - `BatteryTelemetryParseTest`: verifies sysfs + thermal + `/proc/[pid]/stat` + wakeup source parsing.
2. **Build & Test checks:**
   - `./gradlew :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease` must all succeed cleanly with zero warnings/errors.
