# Stride

**Stride** is a minimal, native Android app for real-time frame-rate cadence monitoring, 1% low FPS analysis, battery power & thermal telemetry, background session recording, and a floating HUD overlay.

Built with modern Android architecture guidelines (**Guide to App Architecture**): **Jetpack Compose**, **Material 3**, **Navigation Compose**, **Unidirectional Data Flow (UDF)**, **Manual DI (`AppContainer`)**, **Normalized Room Database**, **Foreground Service (`specialUse`)**, and **Shizuku API**.

---

## Key Features

- **Streamlined Live Dashboard**: Hero FPS card with a live sparkline chart, display refresh rate (`Hz`) badge, foreground app indicator, and integrated **Show/Hide HUD**, **Lock**, and **Record/Stop** controls above the fold—paired with **Signed Net Power (`+` Gain / `-` Loss in W & mA with OEM polarity & unit calibration)**, **Battery**, **Temperature (`°C` / `°F`)**, live alert banners, Shizuku status strip, and RAM/storage meters.
- **Multi-Tier FPS & 1% Low Collection**:
  - **Shizuku (`SurfaceComposerDataSource`)**: Connects directly to Android's `ISurfaceComposer` ("SurfaceFlinger") and `IWindowManager` ("window") binders via `ShizukuBinderWrapper` with a 4-tier strategy:
    1. Direct `ISurfaceComposer` page-flip counter (`transact(1013)`) when permitted.
    2. Direct Binder `DUMP_TRANSACTION` nanosecond presentation timestamps (`SurfaceFlinger --list` + `--latency <layer>` and `window displays`), including `parentId` tree traversal to discover reparented child `[BBQ]` / `SurfaceControl` video layers (e.g., TikTok's `TTPS-Player` layers) while excluding IME and system chrome.
    3. Direct Binder `DUMP_TRANSACTION` on `SurfaceFlinger --timestats` when no focused buffer layer is available.
    4. Batched `Shizuku.newProcess` shell fallback (`dumpsys window displays` + `dumpsys SurfaceFlinger --timestats`) with concurrent stdout/stderr draining.
  - **Choreographer Fallback**: Accurately measures local frame rate and 1% low FPS using monotonic frame timestamps when Shizuku is inactive.
- **Interactive, Customizable & Lockable Floating HUD**: Compact Obsidian & Emerald Compose pill rendered over other apps via `WindowManager` with persisted drag position, system-bar/cutout-aware bounds across portrait & landscape, customizable opacity/size/fields, alert pulse border, and a detached GPU-animated tap-to-expand controls popup (**Record/Stop**, **Pin/Unpin**, **Lock (touch-through)**, and **Hide**).
- **Target App Lock (Floating Window & Notification Shade Immunity)**: Lock monitoring and recording onto a single app from the floating HUD (**Pin**) or Live tab (**Target App Lock**), querying only that app's `SurfaceFlinger` layers so floating windows and notification shade checks never hijack FPS readings—displaying and recording off-screen gaps separately as **`In background`** (`0 FPS`).
- **Quick Settings Tiles & Rich Notification Controls**: Dedicated **Stride HUD** and **Record FPS** Quick Settings tiles (`TileService`), plus contextual notification actions (**Record/Stop**, **Lock/Unlock HUD**, **Show HUD**, **Stop**).
- **Settings & Smart Alerts**: Dedicated **Settings** tab for theme (`System`/`Light`/`Dark`), temperature unit (`°C`/`°F`), sampling interval (`0.5s`/`1s`/`2s`), History items per page (`5`/`10`/`20`/`50`), HUD customization with live preview, and configurable **Thermal & FPS-Drop Alerts**.
- **Crash-Resilient Session Recording, Paginated History, Interactive Analytics & CSV Export**: Incrementally persists telemetry sample batches into a normalized Room database (`recording_sessions` + `telemetry_samples` v5 with composite `(sessionId, timestampMillis)` index, cascade delete, schema export, and startup recovery for unfinished drafts). Includes **History** app filtering (with real launcher icons), sorting (**Newest / Oldest / Longest / Lowest FPS**), and numbered pagination, plus **Session Detail** touch-and-drag **chart scrubbing**, **dual-metric chart overlays** (FPS, signed Power, Temperature, Battery), **Foreground Apps** chart highlighting/isolation (`Highlight` & `Only app`), and **CSV Share / Save** (`stride_*.csv`).

---

## Architecture

Application ID: `com.stride.monitor` (installs cleanly alongside legacy Device Monitor builds).

```
com.stride.monitor/
├── StrideApplication.kt                 # Application entry point owning AppContainer
├── MainActivity.kt                      # Edge-to-edge Activity hosting NavHost, lifecycle hooks & permissions
├── di/
│   └── AppContainer.kt                  # Application-scoped Dependency Injection container
├── domain/
│   ├── export/
│   │   └── SessionCsvExporter.kt        # RFC-4180 CSV exporter (stride_*.csv) & filename generator
│   └── model/
│       ├── DeviceInfo.kt                # Hardware specs & RAM/storage models
│       ├── TelemetrySnapshot.kt         # Live telemetry, frame timing, power, alerts, Shizuku & control states
│       ├── UserSettings.kt              # Theme, units, sampling interval, HUD style & alert rules
│       └── RecordingSession.kt          # Session summary, samples & timestamp-based app usage breakdown
├── data/
│   ├── local/
│   │   ├── AppDatabase.kt               # Room database (v5, MIGRATION_2_3..4_5, exported schemas)
│   │   ├── SessionDao.kt                # Transactional DAO for drafts, batches, recovery & sessions
│   │   └── SessionEntities.kt           # Normalized Room entities + domain mappers & 1% low/power aggregation
│   ├── source/
│   │   ├── BatteryDataSource.kt         # Battery level, temp, voltage & normalized power (W/mA) reader
│   │   ├── DeviceInfoDataSource.kt      # Hardware, StatFs & ActivityManager reader
│   │   ├── InstalledAppsDataSource.kt   # Launchable app discovery for Target App Lock picker
│   │   ├── ShizukuDataSource.kt         # Shizuku lifecycle, permissions & cancellable command runner
│   │   ├── ProcessStreams.kt            # Concurrent stdout/stderr pipe drainer with abort-on-cancel
│   │   ├── SerializedWorkRunner.kt      # Non-overlapping lock & deferred reset for blocking IPC work
│   │   ├── SurfaceComposerDataSource.kt # 4-tier ISurfaceComposer / Binder / shell FPS & timing sampler
│   │   └── SurfaceFlingerParser.kt      # Focused window, --list node tree, --latency (1% low) & --timestats parser
│   └── repository/
│       ├── TelemetryRepository.kt       # Reactive StateFlows for live metrics, alerts & controls (incl. HUD lock)
│       ├── SettingsRepository.kt        # SharedPreferences-backed StateFlow<UserSettings>
│       └── SessionRepository.kt         # Room-backed session persistence, recovery & aggregation
├── service/
│   ├── MonitoringService.kt             # Foreground Service (specialUse), notification actions & tile sync
│   ├── IncrementalSessionRecorder.kt    # FIFO-serialized incremental batch flusher & crash recovery
│   ├── TelemetryAlertEvaluator.kt       # Thermal & FPS-drop hysteresis/debounce/cooldown evaluator
│   ├── overlay/
│   │   ├── OverlayManager.kt            # WindowManager host with saved position, tap/drag split & touch-through lock
│   │   ├── OverlayHud.kt                # Minimal Stride floating HUD with tap-to-expand quick controls
│   │   └── OverlayLifecycleOwner.kt     # Custom Lifecycle/SavedState/ViewModelStore owner
│   └── tile/
│       ├── OverlayTileService.kt        # Quick Settings tile toggling the Stride HUD overlay
│       └── RecordingTileService.kt      # Quick Settings tile toggling telemetry session recording
└── ui/
    ├── navigation/StrideApp.kt          # Navigation Compose graph (Live / History / Settings) & Material 3 Scaffold
    ├── dashboard/                       # Streamlined Live dashboard (Hero FPS + integrated controls)
    ├── history/                         # HistoryScreen, HistoryViewModel, HistoryUiState
    ├── detail/                          # SessionDetailScreen (scrubbing, dual overlay, CSV export) & ViewModel
    ├── settings/                        # SettingsScreen (preferences, live HUD preview, alerts) & ViewModel
    ├── components/                      # Scrubbable dual-axis TelemetryLineChart, AppBadge & formatters
    └── theme/                           # Stride Alabaster/Emerald & Obsidian/Mint color schemes & typography
```

---

## Building & Testing

```bash
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleRelease
```
