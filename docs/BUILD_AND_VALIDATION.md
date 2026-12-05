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
.\gradlew.bat :app:testPrimaryDebugUnitTest :orbitcore-bridge:testDebugUnitTest :neural-lab:testDebugUnitTest :neural-lab-contracts:test --no-daemon --max-workers=1 --no-parallel --console=plain
~~~

Linux/macOS:

~~~shell
./gradlew :app:testPrimaryDebugUnitTest :orbitcore-bridge:testDebugUnitTest :neural-lab:testDebugUnitTest :neural-lab-contracts:test --no-daemon --max-workers=1 --no-parallel --console=plain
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
- version: `2.0.0-alpha.1` (versionCode 2).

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

The following evidence was collected on the Hive Windows workstation against source commit `0672a07aec6096766ca9cdfebd27485de6a20fcc` on 2026-12-06. Raw logs are stored outside the repository at:

`D:\Horizon2-Stability-Lab\07-logs\source-sync-20261206\`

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

## 7. What these checks do not prove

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
- [Traceability matrix](TRACEABILITY_MATRIX.md)
- [Dependencies and licenses](DEPENDENCIES_AND_LICENSES.md)
- [Documentation index](README.md)
