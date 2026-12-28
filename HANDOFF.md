# Stride — Feature & Implementation Handoff

This document describes all features implemented in **Stride** (`applicationId = "com.stride.monitor"`, rebuilt from Device Monitor V2), how each component works across the data, domain, service, and UI layers, and how to build, test, and extend the codebase.

---

## 1. Summary of Features

1. **Stride Visual Identity & Streamlined UI**
   - Minimal geometric 3-bar adaptive & Material You monochrome launcher icon (`ic_launcher_foreground.xml`, `ic_launcher_background.xml`, `ic_launcher_monochrome.xml`) plus matching notification (`ic_stat_monitor.xml`) and Quick Settings tile (`ic_tile_hud.xml`) icons.
   - Calm **Alabaster + Emerald** (Light) and **Obsidian + Mint** (Dark) Material 3 color palette (`Color.kt`) paired with tabular numerals (`tnum`) and subtle hairline card borders across **Live**, **History**, **Session Detail**, and **Settings**.
   - Streamlined **Live** dashboard: HUD, Lock, and Record controls are merged directly into the Live FPS Hero card above the fold, and Shizuku status is condensed into a compact status strip.
   - Independent `applicationId = "com.stride.monitor"` so Stride installs cleanly alongside legacy Device Monitor builds.
2. **1% Low FPS, Display Refresh Rate, Child `[BBQ]` Layer Support & Power Draw (W / mA)**
   - Per-second and session-wide **1% low FPS** computed from nanosecond frame deltas (both Shizuku `SurfaceFlinger --latency` and local `Choreographer` fallback).
   - `SurfaceFlinger --list` `parentId` tree traversal discovers reparented child `[BBQ]` / `SurfaceControl` video layers (such as TikTok's `TTPS-Player` layers) while excluding `ActivityRecord{`, `ImeContainer`, and system chrome.
   - Active display refresh rate (`Hz`) badge on the Live dashboard.
   - Instantaneous **battery power draw (W)** and **current (mA)** normalized across Android OEM current/voltage reporting conventions, plus session average/peak wattage and `%/hr` battery drain rate.
   - Frame time is intentionally omitted from UI displays per product preference (kept only as a nullable internal/CSV field for schema compatibility while keeping **1% Low FPS** prominent across Live, HUD, History, and Session Detail).
3. **Interactive Chart Scrubbing, Dual-Metric Overlay & CSV Export**
   - Tap-and-drag crosshair scrubbing on recorded session charts inspecting exact un-downsampled samples at any timestamp.
   - Dual-axis metric overlay (dashed secondary curve + color-matched right Y-axis) across **FPS**, **Power**, **Temp**, and **Battery**.
   - RFC-4180 **CSV Export** (`stride_<app>_<timestamp>.csv`) via Android Share Sheet (`FileProvider`) and Save-to-Device (`ActivityResultContracts.CreateDocument`).
4. **Quick Settings Tiles, Interactive & Lockable Floating HUD, Rich Notification Controls**
   - Two Quick Settings tiles (**Stride HUD** and **Record FPS**) synced live with service state.
   - Tap-to-expand HUD quick-control bar (**Record/Stop**, **Lock**, **Hide**) using GPU-only `fade + scale` transitions (single `WindowManager` layout pass), persisted `(x, y)` drag position, and touch-through lock mode (`FLAG_NOT_TOUCHABLE`).
   - Contextual persistent notification actions (**Record / Stop Rec**, **Lock / Unlock HUD** or **Show HUD**, **Stop**).
5. **Settings & Smart Automation**
   - Dedicated **Settings** navigation tab for App Theme (`System`/`Light`/`Dark`), Temperature Unit (`°C`/`°F`), Sampling Interval (`0.5s`/`1s`/`2s`), and live-previewed HUD styling (opacity, text size, power & app-name visibility).
   - **Smart Alerts** for battery thermal threshold and sustained FPS drops with hysteresis, debounce, 60-second notification cooldown, pulsing HUD border, Live dashboard banner, and system notifications.
   - **Auto-Record Automation** with a searchable installed-app picker (`ModalBottomSheet`) that automatically starts/stops recording (and optionally toggles the HUD) when selected apps enter or leave the foreground.

---

## 2. System Architecture & Data Flow

```mermaid
flowchart TD
    subgraph Sources["Data Sources"]
        SF["ShizukuSurfaceComposerDataSource\n(ISurfaceComposer / --latency / --timestats)"]
        CH["Choreographer FrameCallback\n(Local Fallback)"]
        BAT["AndroidBatteryDataSource\n(Level, Temp, Voltage, Current -> W/mA)"]
        APPS["AndroidInstalledAppsDataSource\n(Launcher Query via <queries>)"]
    end

    subgraph Service["MonitoringService (Foreground specialUse)"]
        LOOP["Adaptive Sampling Loop\n(0.5s / 1s / 2s)"]
        ALERT["TelemetryAlertEvaluator\n(Hysteresis + Debounce + Cooldown)"]
        AUTO["AutoRecordController\n(Enter Debounce + Exit Grace + Suppression)"]
        REC["IncrementalSessionRecorder\n(FIFO Batches + Crash Recovery)"]
        HUD["OverlayManager + OverlayHud\n(Tap/Drag Split + FLAG_NOT_TOUCHABLE)"]
        NOTIF["Monitoring & Alert Notifications\n+ TileService Sync"]
    end

    subgraph State["Repositories & Storage"]
        T_REPO["TelemetryRepository\n(liveTelemetry, controlState, activeAlert)"]
        S_REPO["SettingsRepository\n(SharedPreferences + StateFlow<UserSettings>)"]
        DB["AppDatabase (Room v4)\nrecording_sessions + telemetry_samples"]
    end

    subgraph UI["Jetpack Compose UI (Material 3)"]
        DASH["DashboardScreen\n(Hero FPS, 1% Low, Power, Battery, Temp, Alert Banner)"]
        HIST["HistoryScreen\n(Session Cards w/ 1% Low & Avg Power)"]
        DETAIL["SessionDetailScreen\n(Scrubbable Dual-Axis Chart + CSV Export)"]
        SET["SettingsScreen\n(Preferences, Live HUD Preview, App Picker)"]
        TILES["OverlayTileService & RecordingTileService"]
    end

    SF --> LOOP
    CH --> LOOP
    BAT --> LOOP
    S_REPO --> LOOP
    LOOP --> T_REPO
    LOOP --> ALERT
    LOOP --> AUTO
    LOOP --> REC
    ALERT --> T_REPO
    ALERT --> NOTIF
    AUTO --> REC
    AUTO --> HUD
    REC --> DB
    T_REPO --> HUD
    S_REPO --> HUD
    T_REPO --> DASH
    S_REPO --> DASH
    DB --> HIST
    DB --> DETAIL
    S_REPO --> DETAIL
    S_REPO --> SET
    APPS --> SET
    NOTIF --> TILES
    TILES --> Service
```

---

## 3. Feature-by-Feature Implementation Details

### 3.1 1% Low FPS, Refresh Rate & Power Draw

- **Per-Second 1% Low FPS**:
  - **File**: `app/src/main/java/com/example/devicemonitorv2/data/source/SurfaceFlingerParser.kt`
  - `computeLatencyFps()` collects consecutive nanosecond presentation deltas (`presentTimestampsNs[i] - presentTimestampsNs[i-1]`, bridging across polls when `previousState.wasActive` and delta `<= 1s`) and passes them to `computeFrameTimingMetrics(frameDeltasNs, reportedFps)`.
  - `computeFrameTimingMetrics()` filters valid active deltas (`0.5ms..1000ms`), sorts descending, averages the slowest `ceil(n * 0.01)` frames (at least 1 frame), converts to `1000 / worstAvgMs`, and caps at `reportedFps`.
  - When Shizuku is unavailable, `MonitoringService.kt` collects `Choreographer.FrameCallback.doFrame(frameTimeNanos)` deltas into a bounded buffer (`MAX_BUFFERED_FRAME_DELTAS = 512`) and evaluates them with the exact same `SurfaceFlingerParser.computeFrameTimingMetrics()` helper.
- **Session-Wide 1% Low Aggregation**:
  - **File**: `app/src/main/java/com/example/devicemonitorv2/data/local/SessionEntities.kt`
  - `computeSessionOnePercentLowFps()` combines sustained per-second FPS dips (lowest 1% of active `fps > 0` seconds) with intra-second frame-level 1% lows (`minOf(p1PerSecondFps, avgFrameLevelLow)`), capped at `avgFps`. This accurately captures both periodic micro-stutters and multi-second dips without storing raw per-frame timestamps in SQLite.
- **Display Refresh Rate (`Hz`)**:
  - Extracted from `SurfaceFlinger --latency` (`1e9 / refreshPeriodNs`) or `--timestats` (`displayRefreshRate`), falling back to `DisplayManager.getDisplay(DEFAULT_DISPLAY).refreshRate` in `MonitoringService.kt`.
- **Battery Power Draw Normalization**:
  - **File**: `app/src/main/java/com/example/devicemonitorv2/data/source/BatteryDataSource.kt`
  - `AndroidBatteryDataSource.computePowerReading(rawCurrent, rawVoltage, isCharging)`:
    - Normalizes voltage (converts `> 100,000` µV values to mV; accepts `1,000..25,000 mV` to support single-cell and dual-cell batteries).
    - Uses `abs(rawCurrent)` to stay invariant to OEM sign inversions (`+` vs `-` discharging conventions), pairing magnitude with `isCharging`.
    - Handles legacy HALs that report milliamperes instead of microamperes while discharging (`!isCharging && abs in 1..9_999` → multiply by 1,000), while preserving true low-mA trickle readings during charging.
    - Rejects `Int.MIN_VALUE`, zero current while discharging, and implausible wattage (`> 200 W`).

### 3.2 Room Database v3 → v4 Migration

- **Files**:
  - `app/src/main/java/com/example/devicemonitorv2/data/local/AppDatabase.kt`
  - `app/src/main/java/com/example/devicemonitorv2/data/local/SessionEntities.kt`
  - `app/schemas/com.example.devicemonitorv2.data.local.AppDatabase/4.json`
- **Migration (`MIGRATION_3_4`)**: Adds nullable columns with zero data loss for existing v2/v3 rows:
  - `recording_sessions`: `onePercentLowFps INTEGER`, `avgFrameTimeMs REAL`, `avgPowerWatts REAL`, `peakPowerWatts REAL`
  - `telemetry_samples`: `frameTimeMs REAL`, `onePercentLowFps INTEGER`, `powerWatts REAL`
- All Room temperatures remain stored in canonical Celsius (`°C`); display conversion to Fahrenheit (`°F`) happens at presentation time so toggling units updates every historical session immediately.

### 3.3 Interactive Chart Scrubbing, Dual-Metric Overlay & CSV Export

- **Chart Component**:
  - **File**: `app/src/main/java/com/example/devicemonitorv2/ui/components/TelemetryChart.kt`
  - **Draw-Phase Scrubbing**: Chart line/fill `Path`s and `Brush`es are cached inside `Modifier.drawWithCache`. The crosshair vertical line and interpolated dots are drawn in a chained `Modifier.drawBehind` reading `latestSelectedFraction`, so dragging across the chart updates at full display refresh rate with zero `Path` rebuilds.
  - **Scroll-Friendly Gestures**: Separate `detectTapGestures` and `detectHorizontalDragGestures` pointer inputs allow horizontal scrubbing and point tapping without hijacking vertical `LazyColumn` scrolling.
  - **Dual-Metric Overlay**: Optional secondary series (`secondaryValues`, `secondaryMinY/MaxY`, `secondaryLineColor`, `secondaryYAxisValueFormatter`) renders as a dashed curve with an independent color-tinted right Y-axis.
- **Session Detail & Sample Lookup**:
  - **Files**: `SessionDetailUiState.kt`, `SessionDetailViewModel.kt`, `SessionDetailScreen.kt`
  - `SessionDetailViewModel.findSampleAtFraction()` binary-searches the chronological raw `samples` list by timestamp so the `ScrubInspectorBanner` always displays exact un-downsampled values (elapsed time, wall clock, foreground app, FPS, 1% low, power, temp, battery).
  - Supports **FPS**, **Power**, **Temp**, and **Battery** primary tabs plus any second series as an overlay; reacts live to `TemperatureUnit` changes.
- **CSV Export**:
  - **Files**: `app/src/main/java/com/example/devicemonitorv2/domain/export/SessionCsvExporter.kt`, `app/src/main/res/xml/file_paths.xml`, `SessionDetailScreen.kt`
  - Generates RFC-4180 CSV (`timestamp_iso,elapsed_seconds,fps,one_percent_low_fps,frame_time_ms,battery_percent,battery_temp_c,power_watts,foreground_app`) with proper quoting/escaping and sanitized filenames (`stride_<app>_<yyyyMMdd_HHmmss>.csv`).
  - TopAppBar export menu offers **Share CSV** (writes to `cacheDir/exports/` on `Dispatchers.IO` and shares via `FileProvider` `content://` URI) and **Save CSV to device** (scoped-storage `ActivityResultContracts.CreateDocument("text/csv")`).

### 3.4 Quick Settings Tiles, Interactive & Lockable HUD & Notification Controls

- **Quick Settings Tiles**:
  - **Files**: `app/src/main/java/com/example/devicemonitorv2/service/tile/OverlayTileService.kt`, `RecordingTileService.kt`
  - Declared as `ACTIVE_TILE = true` in `AndroidManifest.xml` with custom vector icons (`ic_tile_hud.xml`, `ic_tile_record.xml`).
  - `MonitoringService.requestTileUpdates()` calls `TileService.requestListeningState()` on every overlay, lock, or recording state transition.
  - Launching `MonitoringService` from a tile sets `promoteForeground = true` (`EXTRA_PROMOTED_FOREGROUND`), prompting immediate `startForeground(..., FOREGROUND_SERVICE_TYPE_SPECIAL_USE)` promotion in `onStartCommand` to satisfy Android 14+ foreground service timing rules. If overlay permission is missing, `OverlayTileService` opens `Settings.ACTION_MANAGE_OVERLAY_PERMISSION` using `PendingIntent` on API 34+ (`startActivityAndCollapse`).
- **Interactive, Lockable & Smooth HUD**:
  - **Files**: `app/src/main/java/com/example/devicemonitorv2/service/overlay/OverlayManager.kt`, `OverlayHud.kt`
  - **Tap vs Drag Split**: `DragInterceptFrameLayout` wraps the `ComposeView` and intercepts touches only once pointer travel exceeds `ViewConfiguration.scaledTouchSlop`, forwarding short taps cleanly to Compose buttons while dragging smoothly via raw screen coordinates (`rawX`/`rawY`).
  - **Persisted Position & Conditional Clamp**: Final `(x, y)` coordinates are saved in `SharedPreferences("device_monitor_overlay")` on drag release and restored clamped on `show()`. An `OnLayoutChangeListener` clamps on expand only when bounds actually exceed the screen edge.
  - **GPU-Only Expand/Collapse Animation**: Replaced per-frame `expandVertically()`/`shrinkVertically()` (which forced `WindowManager` `WRAP_CONTENT` surface reallocations every frame) with GPU-only `fadeIn + scaleIn` (`150ms`, `FastOutSlowInEasing`, top-anchored) and `fadeOut + scaleOut` (`110ms`), plus pre-resolved `ImageVector` references so the first tap never stalls.
  - **Touch-Through Lock Mode**: `OverlayManager.setLocked(true)` collapses the menu, dims the pill to `0.78f` alpha with a lock icon, and adds `WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE` so all touches pass straight through to underlying games/apps. Unlockable from the foreground notification or Dashboard.
- **Rich Foreground Notification**:
  - Displays contextual actions: **Record / Stop Rec**, **Lock HUD / Unlock HUD** (or **Show HUD** when overlay permission is granted), and **Stop** (stops overlay, recording, and disarms auto-record).

### 3.5 Settings & Smart Automation

- **Preferences Storage**:
  - **Files**: `domain/model/UserSettings.kt`, `data/repository/SettingsRepository.kt` (`SharedPrefsSettingsRepository`)
  - Synchronously loads initial `UserSettings` on creation (eliminating startup Light/Dark theme flash), clamps all numeric fields via `sanitize()`, and emits updates through `StateFlow<UserSettings>`.
  - `MainActivity.kt` observes `themeMode` and `temperatureUnit`, updating `DeviceMonitorTheme` and edge-to-edge `SystemBarStyle` contrast immediately when changed.
- **Smart Alerts (`TelemetryAlertEvaluator`)**:
  - **File**: `app/src/main/java/com/example/devicemonitorv2/service/TelemetryAlertEvaluator.kt`
  - **Thermal Warning**: Triggers at `>= thermalAlertThresholdCelsius` (default `42°C`), holds active until `<= threshold - 1.0°C` (hysteresis).
  - **FPS Drop Warning**: Triggers after `3` consecutive active (`fps > 0`) samples below `fpsDropThreshold` (ignoring idle `0 FPS` screens); clears after `2` consecutive samples `>= threshold + 3`.
  - **Presentation**: Surfaces via `TelemetryRepository.activeAlert` → pulsing HUD border + warning icon, top Dashboard alert banner, and an optional notification on channel `device_monitor_alerts` (`ALERT_NOTIFICATION_ID = 2002`) rate-limited to once per `60s` cooldown.
- **Auto-Record Automation (`AutoRecordController`)**:
  - **Files**: `app/src/main/java/com/example/devicemonitorv2/service/AutoRecordController.kt`, `data/source/InstalledAppsDataSource.kt`
  - **Installed App Discovery**: Uses `<queries>` (`ACTION_MAIN` + `CATEGORY_LAUNCHER`) in `AndroidManifest.xml` to enumerate all launchable user apps without requiring `QUERY_ALL_PACKAGES`.
  - **State Machine**:
    - Entry debounce (`2` consecutive ticks) prevents false starts from brief app-switcher previews.
    - Exit grace period (`3` consecutive outside ticks) ignores transient notification shade pull-downs or system dialogs.
    - Manual-override suppression prevents an auto-started recording that the user manually stopped from restarting until they exit and re-launch the app.
    - Never stops a manually initiated recording.
  - **Background Watch Lifecycle**: When `settings.isAutoRecordArmed` (`autoRecordEnabled && autoRecordPackages.isNotEmpty()`), `MonitoringService.isIdle()` returns `false` and maintains a low-priority foreground notification (`"Auto-record armed for N apps"`) so foreground transitions continue to be detected while backgrounded.
- **Settings UI**:
  - **Files**: `ui/settings/SettingsUiState.kt`, `SettingsViewModel.kt`, `SettingsScreen.kt`, `ui/navigation/DeviceMonitorApp.kt`
  - Added **Settings** as the 3rd bottom navigation destination (`Live`, `History`, `Settings`) with grouped Material 3 cards, a live `OverlayHud` preview card, threshold sliders, a Shizuku readiness callout, and a searchable `ModalBottomSheet` app picker.

---

## 4. Manifest Changes Summary

File: `app/src/main/AndroidManifest.xml`
- Added `<queries>` block for `ACTION_MAIN` / `CATEGORY_LAUNCHER` (launchable app picker on Android 11+).
- Registered `OverlayTileService` and `RecordingTileService` (`BIND_QUICK_SETTINGS_TILE`, `ACTIVE_TILE = true`).
- Registered `androidx.core.content.FileProvider` (`${applicationId}.fileprovider`, `@xml/file_paths`) for CSV sharing.

---

## 5. Build, Testing & Verification Guide

### Gradle Commands

```bash
# Run all JVM unit tests
./gradlew :app:testDebugUnitTest

# Assemble debug APK
./gradlew :app:assembleDebug

# Run Room migration & persistence instrumentation tests on a connected physical device
./gradlew :app:connectedDebugAndroidTest

# Verify R8 minification & Lint Vital on release build
./gradlew :app:assembleRelease
```

### Automated Test Coverage

| Test Suite | Location | Scope |
| --- | --- | --- |
| `TelemetryMetricsAndExportTest` | `app/src/test/.../TelemetryMetricsAndExportTest.kt` | 1% low FPS math, power normalization (OEM sign/mA/µV/trickle), session aggregation, scrub lookup & interpolation, RFC-4180 CSV export, `°C`/`°F` series conversion, overlay lock state |
| `SettingsAndAutomationTest` | `app/src/test/.../SettingsAndAutomationTest.kt` | Thermal hysteresis & cooldown, FPS drop debounce & idle-zero ignore, auto-record entry debounce / exit grace / manual-stop suppression, settings sanitization |
| `SessionDatabaseMigrationAndPersistenceTest` | `app/src/androidTest/.../SessionDatabaseMigrationAndPersistenceTest.kt` | Room `MIGRATION_2_3` → `MIGRATION_3_4` legacy preservation, v4 new column round-trip persistence, incremental draft recovery |
| Existing suites | `SurfaceFlingerParserTest`, `IncrementalSessionRecorderTest`, `SessionAndViewModelTest`, `TelemetryChartDownsamplingTest`, `SerializedSamplingTest` | Parser tiers, crash-safe recorder, downsampling, concurrency |

### Manual Device QA Checklist

1. **Dashboard**: Verify FPS sparkline, `Hz` badge, **1% Low**, **Power (W/mA)**, **Battery**, and **Temperature** tiles update live; verify switching `°C ↔ °F` and `Light ↔ Dark` updates Dashboard, History, Session Detail, and HUD immediately.
2. **HUD**: Activate HUD → drag across screen → hide & reopen to confirm saved position → tap pill to verify smooth fade+scale menu expand/collapse → toggle **Record** and **Lock** (confirm touches pass through when locked, then unlock via notification or Dashboard).
3. **Quick Settings**: Add **Stride HUD** and **Record FPS** tiles from the Quick Settings editor; toggle both while another app is open.
4. **Session Analytics & CSV**: Open a recorded session → scrub across the chart with tap and horizontal drag → enable an **Overlay** metric (e.g. FPS + Temp) → test both **Share CSV** and **Save CSV to device**.
5. **Smart Alerts & Auto-Record**: Lower thermal threshold temporarily in Settings to verify HUD pulsing border + Dashboard alert banner + notification; select a game in **Auto-Record** (with Shizuku active), launch it, confirm recording & HUD auto-start, exit to home, and confirm session auto-saves.

---

## 6. Known Constraints & Potential Next Steps

- **Shizuku Dependency for Cross-App Features**: System-wide FPS, foreground package detection, and **Auto-Record Automation** require Shizuku to be running and authorized. Without Shizuku, the app gracefully falls back to local `Choreographer` FPS + 1% low monitoring.
- **OEM Battery Current Quirks**: Some devices update `BATTERY_PROPERTY_CURRENT_NOW` at hardware-averaged intervals (1–5s) or report `0` when unsupported; `BatteryDataSource` cleanly degrades power to `--` rather than displaying invalid values.
- **Potential Future Extensions**:
  - Side-by-side **A/B Session Comparison** in History.
  - **Thermal Throttling Status** (`PowerManager.currentThermalStatus` / `getThermalHeadroom()`) and per-cluster **CPU frequency** telemetry.
  - **Session Renaming, Tags & App Filtering** in History.
