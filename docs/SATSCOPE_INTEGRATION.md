# SatScope in Horizon

**2026-12-28 · Foundation and F-03 · offline verification**

Open **Engine Control Center → Science Hub → SatScope**. Choose a preview mode to see the recommended settings for this phone. Choose **Run replay** to verify a known synthetic signal. The preview and the replay operate independently. The application adds no transmitter, spacecraft commands, new permissions, automatic scheduling or external network dependency for SatScope.

The [product draft](SatScope_Master_Spec_v1.0.md) describes the longer-term proposal. Its performance estimates and market comparisons are unverified. The first audience is an analyst or educator working offline. The current build keeps Horizon's minimum API 26 for existing functions and replay. Thermal monitoring requires API 29. Existing GNSS and orbit acquisition, the evidence database and the application ID remain unchanged.

## Implementation map

| Files | Responsibility |
|---|---|
| `settings.gradle.kts`, `satscope-core/build.gradle.kts`, `app/build.gradle.kts`, `.github/workflows/ci.yml` | JVM core, Linux host JNI test, Android native build and CI toolchain |
| `satscope-core/src/main/kotlin/horizon/satscope/Governor.kt` | Five profiles, control-thread decisions and guarded channel width |
| `TimeBase.kt`, `SignalSource.kt` in the same directory | Capture-local monotonic clock and bounded file reads |
| `ContinuityReplay.kt`, `NativeReceiver.kt`, `app/src/main/cpp/{CMakeLists.txt,receiver.cpp}` | File fixture, direct buffers, phase-continuous reference receiver and frame checks |
| `app/src/main/kotlin/horizon/observatory/satscope/{AndroidThermalSource,GovernorMonitor,SatScopeScreen}.kt` | Lifecycle-bound device input, StateFlow and Compose controls |
| `SatScopeDatabase.kt`, `core/di/HorizonContainer.kt`, `app/schemas/horizon.observatory.satscope.SatScopeDatabase/1.json` | Lazy, separate Room store for the 512 most recent automatic preview transitions |
| `ui/{MainActivity,EngineControlCenterScreen,ScienceHubScreen,navigation/AppSectionRegistry}.kt` | New destination 21, parent navigation and discovery. Retired ID 19 stays reserved |
| `GovernorTest.kt`, `ReplayTest.kt`, `ScienceHubRoutePolicyTest.kt`, `SatScopeDeviceTest.kt` | Policy and timing, replay and failure cases, navigation and on-device checks |

## Decisions and limits

- A single immutable profile is published through a volatile reference. A consumer snapshots it at a block boundary. L1 keeps the original sample rate. When a lower rate would clip the guarded passband, the profile retains the lowest safe ladder rate. The offset plus half-width must be strictly inside Nyquist. The caller must budget for filter roll-off and Doppler.
- Automatic changes require 20 s minimum dwell, 3 s of pressure or 40 s of recovery. The control loop steps one level at a time. Observations separated by more than 5 s restart debounce. Headroom thresholds 0.55, 0.70 and 0.90 with 0.08 recovery margin are engineering choices. A sharp thermal emergency can outpace this ladder. Introduce a hardware stop policy before enabling live acquisition.
- Transport inputs use loss deltas, requested and achieved samples per second and native block p95. Old-rate metrics are ignored. Missing telemetry cannot prove recovery. The preview logs unknown achieved rates as SQL NULL. No live SDR adapter currently supplies these counters.
- Replay uses a temporary 1,619,600-byte signed complex int16 file with a separate in-memory rate plan. File size and block boundaries are checked. Truncation fails the stream. Each capture has one immutable UTC anchor. A discontinuity requires a new time base. Rates must divide 14,400,000 exactly. Per-sample tick counts are 6, 6, 8, 12 and 15 for L0 through L4. The table defaults to 1,024 segments.
- A single receiver uses two preallocated 16 KiB direct buffers for every profile. JNI uses direct addresses. The synchronous, known-clock BPSK fixture integrates at 12 kHz then slices at 1,200 bits/s. It checks every 32-bit test word, phase modulo one turn and sample time. The receiver has no carrier or symbol acquisition and no AX.25 decoder. The 260 s policy simulation drives a compressed 213.33 ms IQ fixture. No long pass is implied.
- Automatic changes are persisted in the app-private preview log. Replay uses a separate synthetic timeline and deletes its IQ file on normal or exceptional exit. Live capture, durable recordings, encrypted telemetry storage, a device-backed source, FFT/waterfall, actual frame pacing, ML and autonomous passes remain open. No allocation, energy or frame-rate target is certified by this test.

## Verification

Base `2d235e5`, implementation `0637f96`, Android hardening `852d586`, optimized receiver `789729c`. See the [measurement protocol](SATSCOPE_F03_MEASUREMENT.md) for reproduction and the live gate.

| Host check | Result |
|---|---|
| Linux, JDK 17, Gradle 8.11.1, Android SDK 36, NDK 27.2.12479018, CMake 3.22.1 | Primary debug app and Android test APKs assembled. Offline repeat passed |
| JVM | 770 app tests passed, three existing ignored SGP4 tests, 17 SatScope tests and 13 OrbitCore bridge tests passed. No failures. Propagation contract has no tests |
| OrbitCore | Six reference-suite tests passed, including 666 CelesTrak Java states across 31 satellites. No pass scheduling or Doppler claim follows |
| Native replay | Two runs verified 8 of 8 synthetic frames each, 404,900 samples, seven distinct rate segments and eight transitions per run. A separate phase-reset negative control detected inverted decisions |
| APK | Signature verified. 16 KiB ZIP alignment passed. All four SatScope ELF binaries have 0x4000 LOAD alignment. Runtime on a 16 KiB device remains open |

## Samsung SM-A075F device check · 2026-12-28

The Windows build used JDK 17, SDK 36, CMake 3.22.1 and the installed NDK selected with `-PsatscopeNdkVersion=30.0.16248370`. Both app and test APKs matched the existing debug signing certificate. ADB installed the update in place with no active recording service. The installed base APK SHA-256 matched the Windows output.

- App ID `horizon.observatory.v2.debug`, Android 17 / API 37, arm64-v8a, 4 KiB pages.
- SHA-256 `b84512340268458884dd0ff5088a1fb15a1e38eb32394b56dcb8298b3aa1abfa`.
- Instrumentation passed 3/3 tests in 5.014 s. Three replays each decoded 8 of 8 expected frames. The sensor read returned status 1, forecast 0.5667, battery 100% and charging. The isolated Room test retained the latest 512 of 515 entries.
- Manual UI verification on the same handset confirmed navigation to SatScope and a separate 8/8 replay. Auto recorded L0 → L1 on thermal status 1. Back returned to Science Hub and reopening SatScope showed the original log entry.
- Earlier build `852d586` pooled p95 values were 1,038,539 / 1,908,231 / 981,846 ns. The optimized build uses a recursive unit phasor, block normalization, a shorter processing path and native debug optimization at -O2. The comparison combines these changes. It cannot isolate any one change or control for device scheduling.

| Applied synthetic rate | Full blocks per replay | Run 1 p95 µs | Run 2 p95 µs | Run 3 p95 µs | 25% of block period µs |
|---|---:|---:|---:|---:|---:|
| 2,400,000 | 61 | 40.615 | 49.923 | 99.308 | 426.667 |
| 1,800,000 | 18 | 39.692 | 40.307 | 113.769 | 568.889 |
| 1,200,000 | 12 | 69.231 | 69.539 | 225.538 | 853.333 |
| 960,000 | 4 | 37.615 | 39.769 | 498.461 | 1,066.667 |
| Pooled | 95 | 42.154 | 49.923 | 225.538 | varies |

Timing brackets the synchronous decoder including JNI. It excludes file reads and partial blocks. The nearest-rank p95 for groups smaller than 20 is the maximum. All listed per-rate p95s were under the corresponding budget in these short runs. This fixture cannot establish live sample loss, sustained thermal performance or battery cost. The phone was charging and no live RF frontend was exercised.

## Engineering references

The Android [thermal guide](https://developer.android.com/games/optimize/adpf/thermal), [PowerManager reference](https://developer.android.com/reference/android/os/PowerManager), [BatteryManager reference](https://developer.android.com/reference/android/os/BatteryManager), [Room asynchronous queries](https://developer.android.com/training/data-storage/room/async-queries), [native page alignment](https://developer.android.com/guide/practices/page-sizes) and [Perfetto CLI](https://developer.android.com/tools/perfetto) informed the monitoring and verification procedures.

Literature searches covered [thermal measurements on commercial mobile platforms](https://consensus.app/papers/details/w:3b4a51d9-0c22-4fbc-ab39-c5c3dfe38b4d/), [interactive performance under throttling](https://scispace.com/papers/mitigating-interactive-performance-degradation-from-mobile-32mi2u2spd) and [phone shell temperature control](https://bibliotekanauki.pl/articles/64409683.pdf). These are background reading. No threshold or device result here is inferred from those papers.

The common clock and 4,096-sample block budgets were cross-checked offline during development. For example, 25% of 4,096 / 2,400,000 s is 426.67 µs. No external calculator or research service is part of the application.

## F-01 incremental checkpoint · fc72cb9

**Open linked inspector** starts an independent 30-minute synthetic pass. It generates 18,000 Hann-windowed FFT rows at 10 Hz from a 12 kHz complex signal. The read-only buffer uses 18,432,000 bytes. A tiled R8 texture array holds up to 30,000 rows. The simulated bus voltage and transmitter temperature have a ten-second data gap starting at 10:00. RF remains available during that interval. The event near 15:00 is scripted.

Both panes share a saved timeline. Drag or tap either pane to move the cursor, pinch to zoom, use two fingers to pan and double-tap to reset. Telemetry uses linear interpolation within continuous spans. The RF readout uses the nearest row and the strongest bin, which may change identity during a fade. CSV contains original in-view values from all channels with relative milliseconds. Missing telemetry rows are omitted. Bookmarks use the synthetic pass version and elapsed time as their Room key. Schema v2 adds this table through an automatic migration from v1.

This supersedes the earlier open item for offline waterfall display. Live input, sustained frame-rate and allocation profiling, and baseband snapshots remain open.

Validation at fc72cb9 included 22 core and 770 app JVM tests passing with three existing app skips. Samsung SM-A075F passed all four SatScope instrumentation tests, including the native spectrum, telemetry gap and bookmark insert, duplicate and delete checks. The installed Windows-built debug APK matched SHA-256 `c80858f6787e21cbfda4664942ce3ad4a7d6dc6aa05a8eeb5669d7006c1ad4a9`.

## Inspector export · 2f8e62a

Choose **Export → Save PNG** for a 1600 × 1000 image. The document picker preserves the selected interval, cursor and visible channels. A worker renders from the pass data with the GL palette and nearest FFT row. This avoids reading the display surface or capturing app controls. The temporary ARGB bitmap uses 6.4 MB and is recycled after encoding. **Save CSV** still includes all channels.

The updated debug APK installed on the SM-A075F and matched SHA-256 `7394fc8117b3172bf901d974873b2880c30a19d805be91afb27d2c1a78ddbcdd`.
All five SatScope instrumentation tests passed, including decoding the PNG and checking aligned cursor pixels and RF variation during the telemetry gap. Host tests passed 792 with three skips.

## Ten-second IQ replay · 0f3aa7e

**Save 10 s IQ** stores the synthetic baseband around the cursor. **Clips** opens or deletes a saved capture. **Full pass** returns to the original timeline at the current cursor. Deleting a clip leaves Room bookmarks intact. The original elapsed times, telemetry gaps and selected channels are preserved in replay and export.

Each clip contains 120,000 complex samples at 12 kHz in little-endian signed 16-bit I,Q order. The start rounds to the nearest 100 ms FFT boundary and clamps to the pass edges. The native generator anchors phase at each block and both paths use the same quantized samples. Replay reads the saved file through FileReplaySource and computes the 100 FFT rows from those bytes. The two telemetry channels are regenerated from the synthetic pass clock.

The app keeps up to 12 clips (5.76 MB total plus one 480 kB staging file) in noBackupFilesDir under the pass ID. Filenames encode cursor milliseconds and CRC32. Length and CRC checks reject damaged clips. A full store requires manual deletion. This path does not capture live SDR input.

Validation at 0f3aa7e passed 799 host tests with three existing skips and six SM-A075F instrumentation tests. The device reopened a saved clip, matched all 100 FFT rows byte for byte against the full pass, checked the telemetry gap, encoded a PNG and deleted the test file. Installed APK SHA-256 matched `683577fd88bc49f01568ca11f76e32dc38e5cd9747216b04ad2a3cbd22153319`.
