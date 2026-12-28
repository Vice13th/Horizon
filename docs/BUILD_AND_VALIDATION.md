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
| CMake host protocol tests | PASS in Debug; MSVC 19.44.35229.0, CTest 1/1, 8 test groups | Release config currently fails because NDEBUG disables assert-based test expressions under /WX; use Debug |

The app test log emitted Gradle 8.11.1 deprecation and Android SDK XML version warnings, plus nullable warnings in `ResilienceArchitectureFitnessTest`. These did not fail the build.

Documentation refresh validation: 39 Markdown files, 104 relative links checked, zero broken links, zero unbalanced code fences, zero replacement-character encoding errors; git diff --cached --check passed.

A single combined forced Gradle run of all four test tasks completed successfully. The forced Gradle rerun completed in 3m 04s with 82 tasks executed. JUnit XML totals are 751 tests, zero failures, zero errors and three skipped tests: app 719, OrbitCore bridge 13, Neural Lab parser/UI 15, and Neural Lab contracts 4.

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

## 8. 2026-12-28 — fresh GNSS observability and emergency-continuity verification

A forced Windows/Hive Gradle run was performed after the GNSS decoder, privacy-safe diagnostics, portable report, sky presentation and emergency step-continuity changes. The test command used `--rerun-tasks --no-daemon --max-workers=1 --no-parallel --console=plain`.

| Check | Result | Interpretation |
|---|---|---|
| App JVM unit tests | 765 tests, 0 failures, 0 errors, 3 skipped; 113 JUnit XML suites | Includes decoder, Internal Log, PDR, emergency continuity, report and architecture-fitness tests |
| OrbitCore bridge tests | 13 tests, 0 failures, 0 errors, 0 skipped; 2 suites | Bridge regression gate |
| Neural Lab module tests | 15 tests, 0 failures, 0 errors, 0 skipped; 1 suite | Parser/UI regression gate |
| Neural Lab contracts tests | 4 tests, 0 failures, 0 errors, 0 skipped; 1 suite | DTO/contract regression gate |
| Combined test gate | 797 tests, 0 failures, 0 errors, 3 skipped; 117 JUnit suites | `BUILD SUCCESSFUL`, 2m 32s, 82 tasks executed |
| Propagation-contract task | `NO-SOURCE` | Not counted as a passing suite |
| Debug APK assembly | `BUILD SUCCESSFUL`; 13,336,082 bytes | Primary debug artifact only; not production-signed |
| APK manifest identity | `horizon.observatory.v2.debug`, versionCode 3, versionName `2.0.0-alpha.2`, minSdk 26, targetSdk 36 | Verified from the built APK with Android `aapt dump badging` |
| APK SHA-256 | `C77127836903DAE3BA61DBD79056EB8FB1DF51EE0C8F46180E7F75A68D49237E` | Identifies this local debug artifact; APK is not committed |
| Android lint | 58 findings: 53 warnings, 5 hints, 0 errors | `:app:lintPrimaryDebug` completed successfully; the report is `app/build/reports/lint-results-primaryDebug.html` |
| Repository quality | PASS; 493 tracked files, 41 active Markdown files, 0 failures/warnings | Fresh scan after staging the new GNSS engineering reference |
| `git diff --check` / staged check | Pass | No whitespace errors; Git reported only working-copy LF-to-CRLF notices |

The run emitted non-fatal environment/compiler warnings: Gradle 8.11.1 is deprecated for future Kotlin Gradle Plugin compatibility, the installed Android tooling encountered SDK XML v4 while supporting through v3 in that tool, and Kotlin reported existing deprecation/nullability/style warnings. Lint produced no errors in that earlier recorded gate. The test/build/lint gate did not run Android instrumentation tests, install that earlier APK on a device, perform physical GNSS acceptance, create a release build, or production-sign the artifact.

## 8. Incremental source verification receipt — 2026-12-28

After the fullscreen observed-sky, zero-C/N0 summary test and decoder-reference changes, the following complete gate was rerun on the current worktree:

~~~powershell
.\gradlew.bat :app:testPrimaryDebugUnitTest :propagation-contract:test :orbitcore-bridge:testDebugUnitTest :neural-lab-contracts:test :neural-lab:testDebugUnitTest :app:assemblePrimaryDebug --rerun-tasks --no-daemon --max-workers=1 --no-parallel --console=plain
~~~

| Suite | XML result | Notes |
|---|---:|---|
| App JVM unit tests | 772 tests; 0 failures; 0 errors; 3 skipped; 113 XML suites | Includes `ObservedSkyStateTest` zero/positive C/N0 assertions and `NavDecoderPanelTest` format fixtures |
| OrbitCore bridge tests | 13 tests; 0 failures; 0 errors; 2 XML suites | Passed |
| Neural Lab contracts tests | 4 tests; 0 failures; 0 errors; 1 XML suite | Passed |
| Neural Lab module tests | 15 tests; 0 failures; 0 errors; 1 XML suite | Passed |
| Combined test gate | 804 tests; 0 failures; 0 errors; 3 skipped; 117 XML suites | `BUILD SUCCESSFUL`, 2m 30s, 116 tasks executed |
| Propagation-contract task | `NO-SOURCE` | Not counted as a passing suite |
| Primary debug APK assembly | `BUILD SUCCESSFUL`; 12,386,602 bytes | Debug-only artifact; not production-signed and not committed |
| APK identity | `horizon.observatory.v2.debug`, versionCode 3, versionName `2.0.0-alpha.2`, minSdk 26, targetSdk 36 | Verified from the just-built APK using `aapt dump badging` |
| APK SHA-256 | `496402388822E83E55F0D6AD21C3C904F7D2CCEEEAEA81B1F0854D1A8781E061` | Identifies the current local debug artifact after the fullscreen header layout fix; APK is not committed |
| Repository quality / documentation links | PASS; 495 tracked files, 42 active Markdown files, 0 failures/warnings; 19 changed/new Markdown files passed relative-link scan | Post-stage repository quality and documentation-link scans |
| ADB/UI smoke | PASS on Samsung Galaxy A07 (`SM-A075F`, Android 17 / API 37) | `adb install -r` succeeded; `MainActivity` launched and remained foreground; recorded GNSS view rendered 56 observed points and receiver summaries; fullscreen 3D and 2D views both rendered; Close returned to the GNSS screen. Manual UI smoke only, not a device GNSS accuracy test. |
| Whitespace | `git diff --check` passed | Git emitted only working-copy LF-to-CRLF notices |

This incremental gate did not rerun Android lint or Android instrumentation tests. ADB validation was a separate manual interaction on the attached Galaxy A07: install/launch, GNSS page navigation, fullscreen 3D/2D rendering and Close return were checked. Multi-touch pinch and full gesture acceptance were not validated by this ADB smoke test; no fresh satellite-fix or positioning-accuracy acceptance is claimed. Gradle 8.11.1 and SDK XML v4 warnings remain non-fatal environment warnings. The earlier lint result above is a previous snapshot, not a result of this incremental gate.

## 9. What these checks do not prove

- no physical phone-to-ESP32 OTG acceptance;
- no proof that a particular firmware image is flashed or running on a board;
- no production-signed APK or release acceptance;
- no full raw-GNSS-to-PVT pipeline or independent positioning accuracy;
- no integrity/protection-level qualification;
- no active neural inference, model calibration or cross-device generalization;
- no live RF/Wi-Fi/BLE behavior acceptance;
- no Release-configuration C++ host-test pass; the Debug CMake/CTest configuration passed, while Release currently disables assert-based checks and fails under warnings-as-errors.

For device acceptance, record the exact phone, Android version, board, USB-UART bridge, permission result, protocol exchange, heartbeat and failure/recovery behavior. Keep the hardware evidence separate from source compilation.

## Related engineering references

- [Developer guide](DEVELOPER_GUIDE.md)
- [Module/API reference](API_REFERENCE.md)
- [Data contracts](DATA_CONTRACTS.md)
- [State machines and protocols](STATE_MACHINES.md)
- [GNSS navigation-message decoder reference](architecture/GNSS_NAVIGATION_MESSAGE_DECODER_REFERENCE.md)
- [GNSS decoder and emergency continuity](architecture/GNSS_NAVIGATION_DECODER_AND_EMERGENCY_CONTINUITY.md)
- [Traceability matrix](TRACEABILITY_MATRIX.md)
- [Dependencies and licenses](DEPENDENCIES_AND_LICENSES.md)
- [Documentation index](README.md)
