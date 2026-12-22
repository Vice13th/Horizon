# GST Week Resolution — Technical Handoff (2026-12-13)

## Executive status

The GST work is published on the draft pull request [`#5`](https://github.com/Vice13th/Horizon/pull/5), targeting `feature/galileo-inav-word-decoder`. The pull request adds an isolated Galileo broadcast-week resolver with explicit epoch bounds. A follow-up change in this branch adds CRC-qualified, bounded historical association of Galileo I/NAV word 5 and word 6 timing fields.

Neither component is wired into the live PVT path. No code in this work establishes trusted receiver-time bounds, GGTO, receiver timing uncertainty, satellite health, or independent position accuracy. Treat GST week resolution as incomplete until independent timing evidence and real-data replay are available.

The latest ADB inspection found the app running without a crash and its location foreground service active, but no raw GNSS measurement or clock rows in the selected observation window. Android logcat repeatedly reported `GnssMeasurements[0]` for the app. Location services and precise-location permission were enabled. The evidence points to no measurement payload being delivered by the handset GNSS stack during the observation, not to an app crash; it does not identify whether the cause was RF/environment, device policy, or receiver/OEM behavior.

## Source and GitHub state

| Item | Value |
|---|---|
| Repository | `Vice13th/Horizon` |
| Published topic branch | `feature/gnss-gst-week-resolution` |
| Pull request | [#5 — Resolve Galileo broadcast week using explicit GST epoch bounds](https://github.com/Vice13th/Horizon/pull/5) |
| PR state at last inspection | Open, draft, mergeable; existing CI had one failed and one successful check from the earlier commit |
| Target branch | `feature/galileo-inav-word-decoder` |
| Local development branch | `vice13th-horizon-task` |
| Runtime package / version | `horizon.observatory.v2.debug`, `2.0.0-alpha.2` (versionCode 3) |
| Room schema | Version 7; no schema migration in this GST work |

The local development worktree began at the published GST branch head `24a3947` and contains the later CRC-qualified assembler, regression tests, and documentation updates. These follow-up edits must be committed and pushed to the PR topic branch; the pull request must remain unmerged until its newly triggered CI is reviewed.

## Changes delivered by the GST topic branch

### Previously published branch implementation

- Added `GstWeekResolver`, a pure integer resolver for the Galileo broadcast week number modulo 4096 and TOW in `[0, 604799]`.
- Requires inclusive, caller-provided GST epoch bounds with nonblank provenance. Returns a resolved absolute GST second only when the interval identifies exactly one era; otherwise returns a reason-coded abstention.
- Uses the 2,477,260,800-second 4096-week era and overflow-aware arithmetic. The resolver does not derive bounds from the phone clock or convert GST to UTC/GPST.
- Includes boundary, rollover, absent/contradictory/ambiguous bounds, near-`Long`-limit and deterministic enumeration tests.

The published branch also contains earlier Galileo/GNSS work: bounded GNSS callback buffering and batched durable persistence, source shutdown/recovery changes, nominal I/NAV decoding, CRC-24Q and typed CED words 1–4, isolated Galileo broadcast ECEF/clock diagnostics, public historical replay tooling and checkpoint evidence. Those earlier changes are documented in the dated 2026-12-09 Galileo/GNSS checkpoints; they are not new GST runtime wiring.

### Follow-up implementation in this handoff

- Added `GstNavigationAssembler` alongside `GnssNavigationMessageDecoder`.
- Historical screening accepts supported Galileo I/NAV records only when receiver parity is known and the existing `GalileoCedDecoder.inspect` reports CRC-24Q match.
- Groups records by session and SVID and a 120-second monotonic window; requires one unique word-5 `(week, TOW)` and exactly one word-6 TOW equal to the word-5 TOW. Missing or conflicting values produce no candidate. Inputs are capped at 4,096 records.
- Reports row, CRC-match, CRC-mismatch and conflict counts with any candidates. This is diagnostic association, not authentication, a receiver-time anchor, absolute GST epoch determination or live acquisition/PVT integration.
- Added synthetic CRC-qualified page tests for matching association, TOW mismatch, CRC corruption, session/SVID separation, expired windows and conflicting word-5 values.
- Updated the changelog, capability matrix, numerical/API references, traceability, validation notes and this handoff.

## ADB handset investigation

The handset was a Samsung SM-A075F (`A07`), Android 16 / API 36 when connected. Its ADB serial is intentionally omitted from repository documentation. The following observations were obtained during the session:

1. The debug app process was alive and `MainActivity` was foregrounded; no `FATAL EXCEPTION` or app crash was found in the inspected logs.
2. `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION`, and `POST_NOTIFICATIONS` were granted. `cmd location is-location-enabled` returned `true`; secure location mode was `3`.
3. `ObservatoryService` was running as a foreground location service (`types=0x00000008`). `HorizonHealth` reported `lifecycleState=RECORDING`, `acquisitionRunning=true`, and increasing overall observation counts. These counts include non-GNSS sources and are not GNSS counts.
4. The Overview UI showed an active session and 39 observed/status satellites. The GNSS diagnostics screen showed `Raw rows=0`, `Clock events=0`, `HISTORY SAMPLES: 0`, and no valid GPS L1 C/A pseudorange in the selected 512-observation display window.
5. Android logcat repeatedly recorded `gnss measurements delivered GnssMeasurements[0]` to the Horizon UID, and the vendor GNSS provider logged `SV Count : 0 / 0` during the sampled interval. This is evidence that the callback path was registered but the measurement callback carried zero measurements in that interval.
6. No conclusion was reached about whether the zero-measurement condition came from indoor/weak RF, handset GNSS state, vendor HAL behavior, or another device/environment condition. A controlled outdoor test with sufficient sky view and a second GNSS-capable app or system GNSS status is still needed to separate these causes.
7. Installing the APK initially failed because the installed debug package had a different signing certificate. To proceed, the existing `horizon.observatory.v2.debug` package was uninstalled and the current APK was installed and launched successfully. **Uninstalling deletes that package's local app data.** Do not interpret post-install observations as preservation of the prior debug installation's database.
8. The handset later disconnected from ADB; a subsequent `adb` query reported `no devices/emulators found`. No fresh APK installation or outdoor retest was possible after that disconnect.

No system setting was changed to force GNSS behavior, no mock location was injected, and no claim of raw-GNSS or PVT acceptance is made.

## Verification receipts and artifact boundary

Final-source verification for the handoff and bounded historical assembler:

- Combined gate succeeded: `:app:testPrimaryDebugUnitTest`, `:propagation-contract:test`, `:orbitcore-bridge:testDebugUnitTest`, `:neural-lab-contracts:test`, `:neural-lab:testDebugUnitTest`, `:app:assemblePrimaryDebug`, and `:app:lintPrimaryDebug`.
- JUnit XML totals: 788 tests across the app (756), OrbitCore bridge (13), Neural Lab contracts (4), and Neural Lab (15); 785 passed, 3 skipped, zero failures/errors. `propagation-contract:test` is `NO-SOURCE` and is not counted.
- The Android lint task succeeded with 43 warnings, 4 hints and zero errors. These are repository lint findings, not claims that all warnings are caused by this change.
- `tools/CHECK_REPOSITORY_QUALITY.ps1`: PASS, 499 tracked files, 45 active Markdown files, no failures/warnings. `git diff --check`: PASS.
- Final-source debug APK: `app/build/outputs/apk/primary/debug/app-primary-debug.apk`; SHA-256 `E613242D7C88AB60E2147A3B6D1260B457E6C460BCDEF65470AAB162F996CDAF`.
- ADB currently reports no connected devices. The final-source APK has not been installed or tested on a handset. Earlier pre-final APK/device evidence is described above and does not identify this final artifact.
- No release signing, instrumentation acceptance, controlled outdoor GNSS test, live PVT validation, or surveyed-truth result is claimed.

## Remaining work, ordered by evidence dependency

1. **Establish receiver-time evidence:** acquire CRC-qualified Galileo word 5/word 6 from a real capture; verify the exact ICD bit allocations and time association against independent fixtures; obtain a GST epoch interval from an independent, uncertainty-bounded source. Do not use phone wall time as a silent substitute.
2. **Resolve time conversion:** establish GST-to-GPST/UTC handling and GGTO, with explicit provenance, validity intervals, units and uncertainty propagation. Keep unverified conversions abstaining.
3. **Replay real data:** add public or otherwise distributable raw Galileo captures with provenance; exercise CRC, word association, rollover, loss, reordering and conflict behavior against an independent decoder/reference.
4. **Repeat handset diagnosis under controlled RF:** outdoors with clear sky, Location enabled, app foreground and permissions confirmed; collect time-bounded logcat, Android satellite status, callback counters and persisted per-type counts. Compare with an independent GNSS status tool. Preserve the environment and app build identity.
5. **Validate the end-to-end GNSS solution:** connect eligible measurements, valid ephemeris, satellite clock/state at transmit time, signal/bias and Earth-rotation/atmospheric corrections, uncertainty and geometry screening to SPP/PVT; replay against independent surveyed or qualified truth.
6. **Close resilience and platform gates:** complete matched high-load full-service/HAL backpressure trials, process-death/recovery tests, stop/drain/fault injection, Android instrumentation, API 26–28 behavior and OEM/device matrix.
7. **Close separate acceptance gates:** physical USB OTG RX/TX/heartbeat on each target pairing; Neural Lab dataset rights, label and grouped-split audit, calibration/OOD/cross-device evaluation; migration/privacy/security and production-signing/release qualification.
8. **GitHub gate:** commit the verified source/docs on `feature/gnss-gst-week-resolution`, push to update PR #5, inspect the new CI results, and keep it draft until scientific and device claims are accurately bounded.

## References

- [GST week resolution checkpoint](GST_WEEK_RESOLUTION_CHECKPOINT_2026-12-12.md)
- [Capability status and limitations](STATUS_AND_LIMITATIONS.md)
- [Numerical pipelines](computation/NUMERICAL_PIPELINES.md)
- [API reference](API_REFERENCE.md)
- [Traceability matrix](TRACEABILITY_MATRIX.md)
- [Galileo/GNSS external validation checkpoint](GNSS_EXTERNAL_VALIDATION_CHECKPOINT_2026-12-09.md)
- [Master-prompt execution plan](HORIZON_MASTER_PROMPT_EXECUTION_PLAN.md)
- [Official Galileo OS SIS ICD reference](https://www.gsc-europa.eu/sites/default/files/sites/all/files/Galileo_OS_SIS_ICD_in_force.pdf)

## Post-handoff source and device update (2026-12-13)

This addendum supersedes the earlier "follow-up edits must be committed" and "no connected devices/current APK not installed" statements above for the current PR head only. The earlier handset zero-measurement result remains a valid observation of its own selected window; it is not overwritten by this later smoke test.

- Additional work across identity discovery, navigation telemetry, diagnostic SPP validation, Galileo ECEF-to-ENU/sequence diagnostics and per-constellation WLS clocks was published to PR #5. The code-bearing revision `c706b00b03e3ad51c0e6470625b2b68ee062bbf0` passed both `canonical-app` checks; subsequent changes refreshed documentation only. PR #5 remains open and draft.
- The current debug APK (`horizon.observatory.v2.debug`, version `2.0.0-alpha.2`) has SHA-256 `6675D0CDECC02AD932635AB48F6B845197AD3DB1530AF42BA40CD869799D0F78`.
- The APK was installed on the Samsung SM-A075F / Android 17 (API 37) with `adb install -r`; app data was not cleared. A 47-second UI-started session reached `RECORDING` and finalized as `COMPLETED`. The app reported GNSS and cellular acquisition available, with increasing observation counts. Android provider logs reported 11 SVs across GPS, GLONASS, Galileo and BeiDou, 10 used. No crash, low-memory or session-transition-race signature was observed in the inspected logs.
- The original `scripts/VERIFY_A07.ps1` rejected API 37 before install because it was pinned to API 36. It now accepts the intended SM-A075F on API 36 or newer; the app's compile/target SDK remains 36.
- Current source verification: 808 JVM tests across app/bridge/Neural Lab modules (805 passed, 3 skipped, 0 failures); debug assembly and lint passed (53 warnings, 4 hints, 0 errors); repository quality and whitespace checks passed.
- This device run verifies acquisition/lifecycle only. It does not establish a successful fix, accuracy, integrity, controlled outdoor RF behavior, or on-device validity of the newly isolated diagnostic modules. Absolute GST anchoring, time conversions, independent Galileo capture replay and the complete raw-to-PVT path remain open.

See the [GNSS workstream validation receipt](GNSS_WORKSTREAM_VALIDATION_2026-12-13.md) for exact evidence and boundaries. The versioned local package is retained under `D:\HorizonObservatoryLab\reports\gst\`; the earlier `gst-week-resolution-2026-12-12` and `handoff-packages` archives remain historical and unmodified.

## Current checkpoint (2026-12-22)
Historical results above remain unchanged. Current deployment, wireless compile evidence, open gates and next actions: https://github.com/Vice13th/Horizon/tree/feature/independent-wireless/docs/HANDOFF_WIRELESS_STAGE1_2026-12-22.md (local file: D:\HorizonBorn\Appsource\docs\HANDOFF_WIRELESS_STAGE1_2026-12-22.md). Branch publication not yet performed; use local file. Wireless candidate compiled, not flashed; BLE/Android wireless pending.
