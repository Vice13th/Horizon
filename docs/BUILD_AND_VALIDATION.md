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

The following evidence was collected on the Hive Windows workstation against source commit `0672a07aec6096766ca9cdfebd27485de6a20fcc` on 2026-12-06. Raw logs are retained on the authorized validation workstation outside the public repository; no private workstation artifacts are committed. This is a historical receipt; see Section 10 for the latest source/handset validation.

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

## 7a. 2026-12-09 NavLab verification

Use the canonical primary debug task with the opt-in property:

~~~shell
./gradlew :app:testPrimaryDebugUnitTest :app:assemblePrimaryDebug :app:assemblePrimaryDebugAndroidTest -PhorizonNavLab=true
adb install -r app/build/outputs/apk/primary/debug/app-primary-debug.apk
adb shell am start -W -n horizon.observatory.v2.debug.navlab/horizon.observatory.ui.MainActivity
~~~

Verify package and hash before installation. Debug signer must match an already-installed NavLab to update; never uninstall or clear data to bypass a mismatch. Device tests require an authorized idle target. [Actual test evidence](GNSS_EXTERNAL_VALIDATION_CHECKPOINT_2026-12-09.md). Handset-verified APK SHA-256: 20b99731a868b9f16480116388b68b329e93b544d631a689feed84f363bc20ef; runtime source commit f1f362ed1f5475ccddbd760bb94e78db4ade96a5. Later validation-only changes do not modify runtime code. App JVM: 748 total, 745 passed, 3 skipped. No signed production release.

## 8. What these checks do not prove

- no physical phone-to-ESP32 OTG acceptance;
- no proof that a particular firmware image is flashed or running on a board;
- no production-signed APK or release acceptance;
- no full raw-GNSS-to-PVT pipeline or independent positioning accuracy;
- no integrity/protection-level qualification;
- no active neural inference, model calibration or cross-device generalization;
- no live RF/Wi-Fi/BLE behavior acceptance;
- no Release-configuration C++ host-test pass; the Debug CMake/CTest configuration passed, while Release currently disables assert-based checks and fails under warnings-as-errors.

## 9. GST handoff source snapshot (2026-12-13)

The final GST handoff source snapshot was validated with the complete JVM module gate, debug APK assembly, and Android lint:

| Check | Result | Interpretation |
|---|---|---|
| App JVM unit tests | 756 tests, 0 failures, 0 errors, 3 skipped; 113 suites | Includes GST assembler association regressions |
| OrbitCore bridge tests | 13 tests, 0 failures/errors/skips; 2 suites | Bridge regression gate |
| Neural Lab contracts tests | 4 tests, 0 failures/errors/skips; 1 suite | Contract gate |
| Neural Lab module tests | 15 tests, 0 failures/errors/skips; 1 suite | Parser/UI module gate |
| Propagation contract | `NO-SOURCE` | Not counted as a passing suite |
| Combined JVM total | 788 tests, 785 passed, 3 skipped, 0 failures/errors | Module tasks completed successfully |
| Debug APK assembly | `BUILD SUCCESSFUL` | Debug-only artifact; not production-signed |
| APK SHA-256 | `E613242D7C88AB60E2147A3B6D1260B457E6C460BCDEF65470AAB162F996CDAF` | Identifies this final-source local debug artifact |
| Android lint | `BUILD SUCCESSFUL`; 43 warnings, 4 hints, 0 errors | Repository lint report; warnings are not asserted to be introduced by this change |
| Repository quality | PASS; 499 tracked files, 45 active Markdown files, 0 failures/warnings | Static consistency check |
| `git diff --check` | PASS | No whitespace errors |
| ADB device state | No devices attached | No final-source handset install or live GNSS retest |

Gradle emitted the existing 8.11.1 deprecation warning and Android SDK XML v4 compatibility warning. No instrumentation test, release signing, outdoor GNSS test, or surveyed-truth validation was performed. The technical scope and device evidence are detailed in [GST technical handoff](HANDOFF_GST_WEEK_RESOLUTION_2026-12-13.md).

For device acceptance, record the exact phone, Android version, board, USB-UART bridge, permission result, protocol exchange, heartbeat and failure/recovery behavior. Keep the hardware evidence separate from source compilation.

## 10. Current GNSS workstream source and handset receipt (2026-12-13)

The runtime implementation was validated at `c706b00b03e3ad51c0e6470625b2b68ee062bbf0` on `feature/gnss-gst-week-resolution` and is published in open draft PR [#5](https://github.com/Vice13th/Horizon/pull/5). Both `canonical-app` CI checks passed for the code-bearing revision; later documentation-only updates are visible on the PR page. The PR remains unmerged; these isolated numerical/diagnostic foundations do not close scientific acceptance.

| Check | Result | Interpretation |
|---|---|---|
| App JVM unit tests | 776 tests, 773 passed, 3 skipped, 0 failures | Current app module |
| OrbitCore bridge | 13 passed | Bridge regression gate |
| Neural Lab contracts | 4 passed | Contract gate |
| Neural Lab module | 15 passed | Parser/UI module gate |
| Combined JVM suites | 808 tests, 805 passed, 3 skipped, 0 failures | `:propagation-contract:test` was `NO-SOURCE` and is excluded |
| Debug APK assembly | `:app:assemblePrimaryDebug` passed | Development APK, not production-signed |
| APK identity/hash | `horizon.observatory.v2.debug`, `2.0.0-alpha.2`, versionCode 3; SHA-256 `6675D0CDECC02AD932635AB48F6B845197AD3DB1530AF42BA40CD869799D0F78` | Identifies the current local APK |
| Android lint | Passed; 53 warnings, 4 hints, 0 errors | Counts are repository-wide, not attributed solely to this change |
| Repository quality / whitespace | Passed, zero failures/warnings; `git diff --check` passed | Static consistency |
| ADB handset | SM-A075F, Android 17 / API 37; APK installed with `adb install -r` | No uninstall/data clear |
| Acquisition smoke | 47-second session reached RECORDING and COMPLETED; GNSS/cellular AVAILABLE; Android provider logged 11 SVs across four constellations, 10 used | Acquisition and lifecycle only; not PVT accuracy or scientific acceptance |

The HorizonHealth observation count increased from 2,546 to 2,892 before stop; it is not a GNSS-only count or a session-specific persisted-row total. No app crash, low-memory, or session-transition race signature was observed in the inspected logs. A separate earlier diagnostic window on 2026-12-13 had zero raw GNSS measurement rows; do not merge that result with this later, distinct smoke session.

The detailed receipt, session identifier and scientific limits are in [GNSS workstream validation](GNSS_WORKSTREAM_VALIDATION_2026-12-13.md). The API 36-or-newer target check in `scripts/VERIFY_A07.ps1` reflects this handset's API 37 release; the supported application compile/target SDK remains 36.

## Related engineering references

- [Developer guide](DEVELOPER_GUIDE.md)
- [Module/API reference](API_REFERENCE.md)
- [Data contracts](DATA_CONTRACTS.md)
- [State machines and protocols](STATE_MACHINES.md)
- [Traceability matrix](TRACEABILITY_MATRIX.md)
- [Dependencies and licenses](DEPENDENCIES_AND_LICENSES.md)
- [Documentation index](README.md)

## 11. Fusion/Neural Observatory integration and final handset install (2026-12-13)

The integrated Fusion/Neural Lab workspace, decision tensor, telemetry panels and PSDS removal passed the following source gate:

| Check | Result | Interpretation |
|---|---|---|
| App JVM unit tests | 789 tests; 786 passed, 3 skipped, 0 failures/errors | Includes tensor and route regressions |
| OrbitCore bridge | 13 passed | Bridge regression gate |
| Neural Lab contracts | 4 passed | Contract gate |
| Neural Lab module | 15 passed | Parser/UI module gate |
| Combined JVM suites | 821 total; 818 passed, 3 skipped, 0 failures/errors | `:propagation-contract:test` was `NO-SOURCE` and is not counted |
| Debug APK assembly | Passed | Development APK, not production-signed |
| APK identity/hash | `horizon.observatory.v2.debug`, `2.0.0-alpha.2`, versionCode 3; SHA-256 `DE7489CBF6CB3A2E243069BCA7455FB3B4ADB35711B322F712A050CB9A4C8491` | Identifies this local final integration APK |
| APK size | 12,875,931 bytes | Local development artifact |
| Android lint | Passed; 52 warnings, 4 hints, 0 errors | Repository-wide result; counts are not attributed solely to the integration |
| Connected Android instrumentation | `ExportEngineFailureCleanupInstrumentedTest`: 2 tests passed on SM-A075F / Android 17 | Focused cleanup/failure tests only, not the full instrumentation suite |
| Repository quality | Passed; 512 tracked files, 48 active Markdown files, 0 failures/warnings | Static consistency only |
| `git diff --check` | Passed | No whitespace errors |
| ADB handset | SM-A075F, Android 17 / API 37; `adb install -r` and `MainActivity` launch passed | Existing app data preserved |
| Process and permissions | App process remained present; no fatal process log signature; `ACCESS_LOCATION_EXTRA_COMMANDS` absent from APK and installed package | Bounded install/launch check |
| Final-build acquisition smoke | Short phone-native session showed 115 raw GNSS rows, 115 exact clock matches, 30 derived GPS L1 C/A pseudoranges, 85 abstentions and 6 clock events; stop finalized `COMPLETED` | Fine/coarse foreground location was granted for this requested test; no coordinates/session identifier retained |
| Fusion workspace smoke | Manually connected the local engine; a `PARTIAL` result committed for 512 observations, 3 sources, 386 features and 3 findings. Association cap explicitly reported 6,299 omitted pairs. | No board involved; diagnostic output only. CSV file selection/import was not performed. |

This short session verifies acquisition and finalization behavior only; it does not validate callback completeness, RF conditions, PVT accuracy, scientific correctness, neural inference, or board connectivity. See [Fusion/Neural Observatory handoff](HANDOFF_FUSION_NEURAL_OBSERVATORY_2026-12-13.md) for the remaining-work plan and exact scope.

## 12. Bounded Fusion topology presentation (2026-12-13)

The topology panel now renders at most 12 temporal edges and reports total retained edges, display-only omissions, and engine-level omissions separately. Unit coverage verifies that this UI projection does not trim the multimodal association list used by other panels or export.

| Check | Result | Interpretation |
|---|---|---|
| `FusionDashboardPanelModelsTest` | 10 tests; 0 failures/errors | Includes bounded projection, omission accounting, and missing-snapshot semantics |
| `:app:assemblePrimaryDebug` | Passed | Development APK |
| `:app:lintPrimaryDebug` | Passed; 52 warnings, 4 hints, 0 errors | Repository-wide lint report |
| Latest APK | 12,875,931 bytes; SHA-256 `D2B3A42424104F872708BA1B7FB34AEEA221440B4EE4FCB35EC6F5BA6F5FC6C7` | Built from topology implementation commit `99ce85807356f3b49cf57f7a13101a22a1ff0c64`; subsequent `e888904` and this handoff refresh are documentation-only |
| ADB install/launch | Passed on SM-A075F / Android 17 (API 37); existing data preserved, app process present | No populated Fusion snapshot was available after launch, so the changed topology labels were not re-verified visually |
| CI | Both `canonical-app` checks passed for code commit `99ce858` and documentation-only snapshot `e888904` | This final handoff refresh will trigger another docs-only CI run |

The updated source and technical handoff are on draft [Vice13th/Horizon#5](https://github.com/Vice13th/Horizon/pull/5). This display change does not alter the evidence retained in the snapshot or establish scientific correctness.

The public VICE13TH LABS landing page was updated and published through [Vice13th/Vicelabs#13](https://github.com/Vice13th/Vicelabs/pull/13). A post-publication live scrape verified the updated Horizon card, the four-public/two-private count, the explicit PVT/model non-claims, and working repository/capability-status links. Horizon source and documentation are on the updated draft PR [Vice13th/Horizon#5](https://github.com/Vice13th/Horizon/pull/5); keep it draft pending the scientific gates.
