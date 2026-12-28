# SatScope F-03 measurement protocol

Record each run as **synthetic replay**, **device preview** or **live SDR**. The first two are available in this build. Live SDR qualification remains open. Use one report per device and workload. Keep traces private because system traces can include unrelated process names.

## Build and run the device checks

Use a dedicated test device with no active recording. Installation and instrumentation can restart Horizon. The commands below assume one authorized ADB target and a POSIX shell at the repository root. Use JDK 17, Android SDK 36, NDK 27.2.12479018 and CMake 3.22.1. On Linux, install a C++20-capable g++ for the host JNI test.

~~~sh
set -e
adb devices -l
sh gradlew :satscope-core:test :app:assemblePrimaryDebug :app:assemblePrimaryDebugAndroidTest --no-daemon
adb install -r -t app/build/outputs/apk/primary/debug/app-primary-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/primary/debug/app-primary-debug-androidTest.apk
adb shell am instrument -w -e class horizon.observatory.satscope.SatScopeDeviceTest \
  horizon.observatory.v2.debug.test/androidx.test.runner.AndroidJUnitRunner
adb logcat -d -v threadtime -s SatScopeQA:I
~~~

Stop on a signing mismatch and use the matching debug key or another test device. Save the [instrumentation](https://developer.android.com/studio/test/command-line) summary and only the log lines from this run. Check for failures and skips explicitly.

- **Replay.** Each of three passes must verify 8 frames, 404,900 complex samples and 7 rate segments. The synthetic Auto ramp moves through L0 → L4 → L0 one level at a time. The fixture checks frame contents, carrier phase and sample time at span boundaries. The simulated policy clock advances independently of the 213 ms of IQ. Report pooled and per-rate p95 values in ns. They measure the decode call including JNI for full 4,096-sample blocks, excluding file reads and partial blocks.
- **Thermal read.** On API 29+ the test opens the source, reads once, checks available values and closes it. A pass does not establish that the device supplied every field or delivered a change callback. API 26–28 skip this test and support replay only.
- **Room.** The in-memory test inserts 515 entries, checks that 512 remain and reads the newest eight. Check persistent history separately by reopening the preview after an automatic transition.

## Device preview and trace

Open **Engine Control Center → Science Hub → SatScope** and leave Auto selected. Monitor for 15 minutes under repeatable ambient conditions and screen brightness. Keep the screen visible. The monitor pauses when the screen stops. It retains its level while the screen stays in composition. A new mode or recreated screen starts a new preview. It samples conditions about once per second and records automatic transitions. Achieved rate is absent because the profile is a recommendation. **Run replay** starts the separate fixed synthetic test regardless of preview mode.

On API 29+, [PowerManager](https://developer.android.com/reference/android/os/PowerManager) supplies thermal status. On API 30+ the preview requests a 10-second forecast every 10 seconds. A value of 1.0 corresponds to severe throttling. Record unavailable readings explicitly. Android thermal status and governor level are distinct.

Capture thermal and battery snapshots at the start and end. For a short [Perfetto](https://developer.android.com/tools/perfetto) trace, press **Run replay** while the trace command is running. Use a fresh run identifier each time.

~~~sh
run="satscope-$(date -u +%Y%m%dT%H%M%SZ)"
adb shell dumpsys thermalservice > "$run-thermal-start.txt"
adb shell dumpsys battery > "$run-battery-start.txt"
adb shell perfetto --time 20s --buffer 32mb --out "/data/misc/perfetto-traces/$run.perfetto-trace" sched/sched_switch gfx view
adb pull "/data/misc/perfetto-traces/$run.perfetto-trace" .
# At the end of the observation interval
adb shell dumpsys thermalservice > "$run-thermal-end.txt"
adb shell dumpsys battery > "$run-battery-end.txt"
~~~

Inspect main-thread stalls, worker scheduling and dropped trace events. This trace covers a short interval. Record any missing counters, command failures or truncated traces. Repeat without tracing to quantify overhead. USB charging confounds battery measurements. For battery runs use an unplugged phone and a connection that does not supply power.

## Live SDR gate for a future capture build

Use a known receive-only source with independent sample counters and reference frame sequences on both a mid-range phone and a flagship. Record at least 15 minutes per phone. Split metrics at applied rate changes and compare adjacent frame sequences across every transition. Count each loss once. Missing ground truth leaves the corresponding gate unverified.

| Measurement | Acceptance target |
|---|---|
| Lost samples / (received + lost samples) | < 0.1% over 15 minutes |
| Missing reference frames across transitions | 0, with transitions exercised |
| Native block p95 by rate and block size | < 25% of block period, calculated as samples per block / applied Hz |
| Maximum governor level, mid-range | L2 or lower over 15 minutes |
| Battery decrease, screen on and unplugged | ≤ 8 percentage points at minute 12 |

## Blank run report

Use “unavailable” or “not applicable” for missing values. Reserve zero for a measured zero.

| Field | Observation |
|---|---|
| Run ID, UTC interval, elapsed duration, workload | |
| Commit, APK SHA-256, build type, ABI, phone, SoC, API | |
| Ambient temperature, display brightness, power source, tracing | |
| Mode, source, transport, channel and reference evidence | |
| Device test results, skips, replay frames, samples, segments and p95 per run | |
| Android status and forecast range, peak governor level, transitions with times and reasons | |
| Requested, applied and achieved Hz per segment | |
| Received and lost samples, drop rate, missing frames per transition | |
| Block size, p95 per rate and fraction of block period | |
| Battery at start, minute 12 and end, percentage-point changes | |
| Trace and log paths, missing evidence, failures and verdict per gate | |
