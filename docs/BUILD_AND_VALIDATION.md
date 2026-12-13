# Build and validation guide

This document records reproducible commands and the limits of the available evidence. Run commands from the repository root.

## 1. Environment

- JDK 17.
- Android SDK platform/build tools 36.
- Gradle Wrapper checked into the repository.
- Current Android configuration: minSdk 26, targetSdk 36, compileSdk 36.
- Kotlin/JVM target 17.
- ESP32 firmware: Arduino CLI with Espressif ESP32 core installed; tested FQBN `esp32:esp32:esp32`.

Dependency resolution may require network access. The current wrapper uses Gradle 8.11.1; the Kotlin Gradle plugin warns that a later Kotlin release will require at least Gradle 8.14.4.

## 2. Android unit tests

Windows PowerShell:

~~~powershell
.\gradlew.bat :app:testPrimaryDebugUnitTest :propagation-contract:test :orbitcore-bridge:testDebugUnitTest :neural-lab-contracts:test :neural-lab:testDebugUnitTest --no-daemon --max-workers=1 --no-parallel --console=plain
~~~

Linux/macOS:

~~~shell
./gradlew :app:testPrimaryDebugUnitTest :propagation-contract:test :orbitcore-bridge:testDebugUnitTest :neural-lab-contracts:test :neural-lab:testDebugUnitTest --no-daemon --max-workers=1 --no-parallel --console=plain
~~~

The `:propagation-contract:test` task currently has no test sources (`NO-SOURCE`); do not count it as a passing test suite.

## 3. Build the Android debug APK

~~~powershell
.\gradlew.bat :app:assemblePrimaryDebug --no-daemon --max-workers=1 --no-parallel
~~~

Expected output:

`app/build/outputs/apk/primary/debug/app-primary-debug.apk`

Package identity:
- debug: `horizon.observatory.v2.debug`;
- release application ID: `horizon.observatory.v2`;
- version: `2.0.0-alpha.2` (versionCode 3).

A debug-signed APK is for development/testing, not a production release.

## 4. ESP32 firmware

From the repository root:

~~~shell
arduino-cli compile --fqbn esp32:esp32:esp32 firmware/esp32-horizon-coprocessor
~~~

Without a local `secrets.h`, Wi-Fi SoftAP remains disabled. Do not create or commit a real credential in the repository. If a local credential is required for an authorized lab build, keep the file untracked and keep the resulting credential-bearing binary private.

Host protocol tests are under `firmware/tests/host`. They require CMake and an installed C++ compiler (MSVC, Clang or GCC). A CMake configure failure caused by a missing compiler is an environment blocker, not a test pass.

## 5. Repository documentation/consistency check

~~~powershell
.\tools\CHECK_REPOSITORY_QUALITY.ps1
git diff --check
~~~

The quality script checks tracked Markdown links and selected repository conventions. It does not prove scientific correctness, hardware operation, production security, migration compatibility or reproducibility.

## 6. Recorded source-snapshot evidence

The following evidence was collected on the Hive Windows workstation against source commit `0672a07aec6096766ca9cdfebd27485de6a20fcc` on 2026-12-06. Raw logs are retained on the authorized validation workstation outside the public repository; no private workstation artifacts are committed.

| Check | Result | Interpretation |
|---|---|---|
| App unit tests | 719 tests, 0 failures, 0 errors, 3 skipped; 106 JUnit XML suites; fresh combined rerun | JVM unit-test evidence |
| OrbitCore bridge tests | 13 tests, 0 failures/errors/skips; 2 suites; fresh combined rerun | Bridge test evidence |
| Neural Lab module tests | 15 tests, 0 failures/errors/skips | Fresh combined rerun with --rerun-tasks |
| Neural Lab contracts tests | 4 tests, 0 failures/errors/skips | Fresh combined rerun with --rerun-tasks |
| App debug assembly | BUILD SUCCESSFUL | Debug APK assembled |
| ESP32 Arduino compile | Exit 0; program 947,313 bytes; globals 48,816 bytes | Firmware source compiled |
| ESP32 image-info | Valid image, 4 MiB flash target, checksum/hash validation passed | Binary structure validation, not board flashing |
| Repository quality | PASS; 473 tracked files, 39 active Markdown files, 0 failures/warnings | Static repository consistency only |
| CMake host protocol tests (2026-12-06 baseline) | PASS in Debug; MSVC 19.44.35229.0, CTest 1/1, 8 test groups | At that source baseline, Release failed because NDEBUG disabled assert-based checks |

The app test log emitted Gradle 8.11.1 deprecation and Android SDK XML version warnings, plus nullable warnings in `ResilienceArchitectureFitnessTest`. These did not fail the build.

Documentation refresh validation: 39 Markdown files, 104 relative links checked, zero broken links, zero unbalanced code fences, zero replacement-character encoding errors; git diff --cached --check passed.

A single combined forced Gradle run of all four test tasks completed successfully. The forced Gradle rerun completed in 3m 04s with 82 tasks executed. JUnit XML totals are 751 tests, zero failures, zero errors and three skipped tests: app 719, OrbitCore bridge 13, Neural Lab parser/UI 15, and Neural Lab contracts 4.

## 6.1 Firmware host tests — always-on checks (2026-12-13)

The host test harness now uses explicit always-on checks instead of `assert`, so Release builds retain every test expression under `NDEBUG`. With MSVC 19.44.35229.0, separate CMake NMake builds and CTest runs completed successfully in Debug and Release: 1/1 test each, covering all eight test groups. This validates the host codec executable only; it is not firmware hardware acceptance.

Reproduce from the repository root in a Visual Studio x64 developer environment:

~~~powershell
cmake -S firmware\tests\host -B build\firmware-host-debug -G "NMake Makefiles" -DCMAKE_BUILD_TYPE=Debug
cmake --build build\firmware-host-debug
ctest --test-dir build\firmware-host-debug --output-on-failure
cmake -S firmware\tests\host -B build\firmware-host-release -G "NMake Makefiles" -DCMAKE_BUILD_TYPE=Release
cmake --build build\firmware-host-release
ctest --test-dir build\firmware-host-release --output-on-failure
~~~

## 7. Horizon Observatory 2.0.0-alpha.2 — fresh public-source verification (2026-12-06)

The public candidate was validated from `feature/horizon-observatory-source-2026-12-05` after integrating the TSK-039 export source paths and incrementing the Android app version to versionCode 3 / `2.0.0-alpha.2`.

| Check | Result | Interpretation |
|---|---|---|
| App JVM unit tests | 724 tests, 0 failures, 0 errors, 3 skipped; 107 JUnit XML suites | Includes the updated install-identity fitness test for versionCode 3 / alpha.2 |
| OrbitCore bridge tests | 13 tests, 0 failures/errors/skips; 2 suites | Bridge regression gate |
| Neural Lab module tests | 15 tests, 0 failures/errors/skips; 1 suite | Parser/UI module gate |
| Neural Lab contracts tests | 4 tests, 0 failures/errors/skips; 1 suite | Contract gate |
| Combined test gate | 756 tests, 0 failures, 0 errors, 3 skipped; 111 suites | `BUILD SUCCESSFUL`, 3m 38s, 82 tasks executed |
| Propagation-contract task | `NO-SOURCE` | Not counted as a passing suite |
| Debug APK assembly | `BUILD SUCCESSFUL`; 12,271,362 bytes | Debug-only artifact; not production-signed |
| APK manifest identity | `horizon.observatory.v2.debug`, versionCode 3, versionName `2.0.0-alpha.2` | Verified from the built APK with Android APK Analyzer |
| APK SHA-256 | `BEA9C479EA572B217377D1B10E17E09CB3BADDFEC1764015D3529858069B7F70` | Identifies this local debug artifact; no APK is committed |
| Android lint | 57 findings: 53 warnings, 4 hints, 0 errors; 10 findings in changed export files | Includes one cursor-close false positive on a `.use`-scoped cursor, a storage-availability advisory and SQLite KTX-style suggestions; no lint errors |
| Repository quality | PASS; 476 tracked files, 40 active Markdown files, 0 failures/warnings | Fresh post-staging scan includes the new export document |
| `git diff --cached --check` | Exit 0 | No staged whitespace errors; Git emitted only LF→CRLF working-copy notices |

The fresh test run emitted the existing Gradle 8.11.1 deprecation warning (Kotlin Gradle Plugin 2.5.0 will require at least 8.14.4) and an Android SDK XML v4 compatibility warning. Both were non-fatal. The build/lint gate completed successfully in 3m 15s (169 actionable tasks, 21 executed and 148 up-to-date).

The export's Android-device archive-parity evidence is separate from this public candidate's JVM/build gate and is detailed in [Bounded export pipeline](EXPORT_PIPELINE.md). No connected Android instrumentation test, release build or production signing was performed.

## 8. What these checks do not prove

- no physical phone-to-ESP32 OTG acceptance;
- no proof that a particular firmware image is flashed or running on a board;
- no production-signed APK or release acceptance;
- no full raw-GNSS-to-PVT pipeline or independent positioning accuracy;
- no integrity/protection-level qualification;
- no active neural inference, model calibration or cross-device generalization;
- no live RF/Wi-Fi/BLE behavior acceptance;
- no physical ESP32 protocol acceptance; host codec tests do not exercise UART timing or board behavior.

For device acceptance, record the exact phone, Android version, board, USB-UART bridge, permission result, protocol exchange, heartbeat and failure/recovery behavior. Keep the hardware evidence separate from source compilation.

## 8.1 Connected Android verification and live GNSS capture — 2026-12-13

The following checks ran against the workspace based on `73ffec30e703dc1386b6f1cd4e9e9480d06cb74b` with the source changes published alongside this receipt:

| Check | Result | Interpretation |
|---|---|---|
| App JVM unit tests | 733, 0 failures, 0 errors, 0 skipped | `:app:testPrimaryDebugUnitTest` |
| Neural Lab module | 15, 0 failures/errors/skips | `:neural-lab:testDebugUnitTest` |
| Neural Lab contracts | 4, 0 failures/errors/skips | `:neural-lab-contracts:test` |
| OrbitCore bridge | 13, 0 failures/errors/skips | `:orbitcore-bridge:testDebugUnitTest` |
| Combined JVM tests | 765, 0 failures, 0 errors | `:propagation-contract:test` was `NO-SOURCE`; `orbitcore-v2:testDebugUnitTest` had no test sources and neither is counted |
| Android connected tests | 41 total: 39 passed, 2 skipped, 0 failures/errors | `:app:connectedPrimaryDebugAndroidTest`, Samsung SM-A075F / Android 17; existing OrbitCatalog migration tests skipped |
| App/debug-library lint | Completed successfully | App Primary Debug, OrbitCore bridge, OrbitCore v2, and Neural Lab lint tasks; no lint task failure |
| Primary Debug APK | Successful; 12,469,003 bytes | `app/build/outputs/apk/primary/debug/app-primary-debug.apk`; SHA-256 `3d42d462bb0a2acd80eb24f9f81b173847d017a8c900f5a7abf8d172588b0aae` |
| Firmware host test | CMake Debug build successful; CTest 1/1 passed | MSVC 19.44.35229.0; host codec only, not physical ESP32 acceptance |
| Repository check | `git diff --check` passed | Static whitespace check |

The latest APK was installed on the connected phone. Package identity was `horizon.observatory.v2.debug`, versionCode 3 / versionName `2.0.0-alpha.2`; the installed base APK SHA-256 matched the build artifact. UI smoke navigation kept the process alive. One Overview screenshot showed the `CREATE SESSION` label clipped inside its button on this device.

A separate bounded foreground capture ran from 22:12:37 to 22:13:59 device-local time (+03:30), was explicitly stopped, and reached `COMPLETED`. The export contained 5,289 observations with a contiguous sequence 1..5,289, complete nondecreasing ingestion timestamps, finalized GNSS delivery counters, and exact persisted counts for raw measurements (1,468), clock rows (81), status rows (81) and navigation-message rows (101). The embedded SQLite returned `integrity_check=ok`; ZIP CRC and all 13 member hashes passed. The archive SHA-256 was `dfb185f6c07646bd5b152bcaed9e859194bd3bfe415dd47043fdb021b993578f`.

The live capture also found sensor-channel loss (12,936/16,378 attempted sensor rows rejected as channel-full, 78.98%) and 1,763 source-timestamp regressions in global sequence order. Ingestion timestamps stayed nondecreasing; per-type checks found no monotonic regressions. This does not identify a clock fault and requires investigation before relying on cross-source sensor timing. The detailed, scrubbed receipt is [Live GNSS device verification](verification/LIVE_GNSS_CAPTURE_2026-12-13.md); the machine-readable summary is [the sanitized validation artifact](../artifacts/live-gnss-capture-2026-12-13.json).

The raw session ZIP contains location-bearing observations and remains only on the authorized handset. No raw measurements or coordinates are published. This device run verifies acquisition delivery, persistence, and archive integrity only. It did not use an independent surveyed position, establish PVT accuracy, validate decoded broadcast ephemerides, calibrate uncertainty, or establish signal integrity. No ESP32 was physically tested.

## Related engineering references

- [Developer guide](DEVELOPER_GUIDE.md)
- [Module/API reference](API_REFERENCE.md)
- [Data contracts](DATA_CONTRACTS.md)
- [State machines and protocols](STATE_MACHINES.md)
- [Traceability matrix](TRACEABILITY_MATRIX.md)
- [Dependencies and licenses](DEPENDENCIES_AND_LICENSES.md)
- [Documentation index](README.md)
