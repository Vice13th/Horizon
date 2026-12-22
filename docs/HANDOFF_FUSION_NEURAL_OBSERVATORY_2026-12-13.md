# Fusion and Neural Observatory handoff

**Snapshot date:** 2026-12-13
**Repository:** `Vice13th/Horizon`
**Published PR branch:** `feature/gnss-gst-week-resolution`
**Topology implementation commit:** `99ce85807356f3b49cf57f7a13101a22a1ff0c64`
**Latest published snapshot at handoff:** `e88890484be49d8c36121aac80949c60f176a8be`
**Application:** `horizon.observatory.v2.debug`, version `2.0.0-alpha.2` (versionCode 3)

## Scope and implementation status

This work keeps Horizon usable as a standalone Android observatory; no external board is required. Firmware and ESP32 behavior were not changed.

- Removed Horizon-managed PSDS/assistance requests, including the controller/policy, Android permission, service events, Fusion findings, and export fields. Native Android GNSS observation callbacks remain. The Fusion bundle schema is v3.
- Added the Fusion/Neural Lab shared workspace. The legacy Neural Lab route opens Fusion, while user-selected GNSSLogger CSV aggregates remain visibly separate from the live Fusion evidence.
- Added the stable `horizon-fusion-decision/1` eight-channel projection for one committed Fusion window. It excludes stale/untrusted feature evidence, carries a missing-channel mask and feature-spec hash, and is not a neural model input in production.
- Added distinct decision, model-accuracy/calibration, and possible-error panels. Decisions are rule-based and explicitly abstain or request review; the app does not claim model inference, accuracy, numeric error probability, normality, or navigation corrections.
- Added bounded Sensors, Cellular, and Timeline telemetry summaries, reason-coded GNSS observed-data diagnostics, and a deterministic internal decision-log formatter.
- Bounded the Fusion topology dashboard to 12 displayed temporal edges. The panel separately reports total retained edges, display-only omissions, and engine-level capped omissions; the committed snapshot, multimodal evidence, and export retain their existing complete/capped data contracts.
- Refreshed API, data-contract, architecture, status, traceability, changelog, and navigation documentation. This handoff is the consolidated engineering status and remaining-work index.

No validated model asset/runtime, labeled training/evaluation data, measured model accuracy, or calibrated error probability is available. The feature is diagnostic/advisory only.

## Build and device receipt

The first combined test/build attempt compiled Kotlin and assembled a debug APK, then failed in the app JVM tests. Five `FusionDecisionTensorTest` cases exposed a mismatch between the seven named feature channels and the eighth fresh-source-fraction channel. Three route tests still expected the old Neural Lab-to-Science navigation. The source invariant and route expectations have since been corrected.

| Gate | Current evidence |
|---|---|
| Targeted regression tests | Passed after correcting the eight-channel invariant and Neural Lab route expectations |
| Combined JVM suites | 821 total: app 789 (3 skipped), OrbitCore bridge 13, Neural Lab contracts 4, Neural Lab 15; 818 passed, 0 failures, 0 errors |
| Propagation contract | `NO-SOURCE`; excluded from the test count |
| Final APK assembly | `:app:assemblePrimaryDebug` passed |
| Final APK | `app/build/outputs/apk/primary/debug/app-primary-debug.apk`, 12,875,931 bytes |
| SHA-256 | `DE7489CBF6CB3A2E243069BCA7455FB3B4ADB35711B322F712A050CB9A4C8491` |
| Handset install and launch | `adb install -r` succeeded; `MainActivity` reached `ResumedActivity`, process remained present, and no fatal/AndroidRuntime signature appeared in that process's log |
| Device | Samsung SM-A075F, Android 17 / API 37 |
| App data | Preserved; no uninstall or app-data clear |
| Foreground location permission | Fine and coarse grants were applied with ADB for the explicitly requested phone-native test; no background-location permission was granted |
| Phone-native GNSS smoke | After granting foreground fine/coarse location permissions for the requested test, a short session showed 115 raw rows, 115 exact clock matches, 30 derived GPS L1 C/A pseudoranges, 85 abstentions, and 6 clock events; stop finalized the session as `COMPLETED` |
| Fusion workspace walkthrough | Manually connected the in-process Fusion engine on the phone without a board. It committed a `PARTIAL` window of 512 observations with 3 source summaries, 386 features and 3 findings. The dashboard explicitly capped temporal associations and reported 6,299 omitted pairs; these are diagnostic outputs, not accuracy or PVT evidence. |
| Neural Lab intake | Confirmed the F9 panel describes local, read-only aggregate CSV intake and separation from the live Fusion window. No CSV was imported because no user-selected test file was available. |
| PSDS permission absence | `ACCESS_LOCATION_EXTRA_COMMANDS` absent from both final APK manifest and installed package |
| Android instrumentation | `ExportEngineFailureCleanupInstrumentedTest`: 2 tests passed on SM-A075F / Android 17 |
| Repository checks | Repository quality passed (522 tracked files, 50 active Markdown files, no failures/warnings); `git diff --check` passed |
| Android lint | `:app:lintPrimaryDebug` passed; 52 warnings, 4 hints, 0 errors |
| Firmware | Not changed or tested as part of this work |

The short handset session verifies acquisition and finalization behavior only; it does not establish receiver completeness, independent positioning truth, scientific accuracy, or PVT acceptance. The debug APK is not a production release.

## Latest bounded-topology follow-up (commit `99ce858`)

- Focused dashboard-model suite: 10 tests passed, 0 failures/errors. Coverage includes the 12-edge display bound, display omissions versus engine truncation, complete multimodal association retention, and unavailable counts when no snapshot is committed.
- `:app:assemblePrimaryDebug` passed. APK size is 12,875,931 bytes; SHA-256 is `D2B3A42424104F872708BA1B7FB34AEEA221440B4EE4FCB35EC6F5BA6F5FC6C7`.
- `:app:lintPrimaryDebug` passed for this source: 52 warnings, 4 hints, 0 errors.
- The APK was installed with `adb install -r` and launched on SM-A075F / Android 17 (API 37), preserving existing app data; the app process was present after launch. This validates installation/launch, not a fresh committed Fusion-window UI walkthrough.
- The prior Fusion handset smoke observed an engine-capped window with 6,299 omitted pairs, but it predates the 12-edge presentation change. The updated APK launch had no committed Fusion snapshot, so the exact new topology count presentation has not yet been visually verified with populated data.
- Both `canonical-app` checks passed for code commit `99ce858` and documentation-only snapshot `e888904`. Keep the PR draft until remaining scientific gates are resolved.

The full test gate is:

```powershell
.\gradlew.bat :app:testPrimaryDebugUnitTest :propagation-contract:test :orbitcore-bridge:testDebugUnitTest :neural-lab-contracts:test :neural-lab:testDebugUnitTest --no-daemon --max-workers=1 --no-parallel --console=plain
.\gradlew.bat :app:assemblePrimaryDebug --no-daemon --max-workers=1 --no-parallel --console=plain
```

`:propagation-contract:test` is currently `NO-SOURCE`; do not count it as a passed suite. Then run `.\tools\CHECK_REPOSITORY_QUALITY.ps1` and `git diff --check`.

## GitHub publication

- Horizon changes are published to the existing draft Galileo/GNSS workstream PR, [Vice13th/Horizon#5](https://github.com/Vice13th/Horizon/pull/5); keep it draft and do not merge before the remaining scientific gates close. CI passed for code commit `99ce858` and documentation snapshot `e888904`.
- The VICE13TH LABS landing-page update was merged through [Vice13th/Vicelabs#13](https://github.com/Vice13th/Vicelabs/pull/13), and the live page <https://vice13th.github.io/Vicelabs/> was checked after publication. The Horizon card now links to the public source and current capability status, and explicitly avoids app-derived PVT, neural-inference, and model-accuracy claims.
- Synchronize only evidence verified against the final source and handset APK. Do not publish a stale APK hash, claim the app is production-ready, or claim scientific acceptance from a build or acquisition smoke test.

## Remaining work, in priority order

| Priority | Work | Acceptance evidence |
|---|---|---|
| P0 | Complete a populated Fusion workspace walkthrough after the topology-display change, then import a user-selected GNSSLogger CSV. Confirm the panel shows the 12-edge bound and separate omission counts, imported aggregates stay separate from the live tensor, and unavailable/model-not-evaluated states are explicit. | Device walkthrough with a committed high-association window and a user-selected CSV; no false model-accuracy claim. The mapper's bound/omission behavior has unit coverage, but populated-device presentation remains unverified. |
| P0 | Validate the bounded Sensors, Cellular and Timeline panels against persisted observations, including empty/stale/partial windows. Validate GNSS observed-diagnostic export and decision-log formatting against the same source records. | Focused unit/instrumentation tests and device evidence for bounded windows and explicit unavailable states. |
| P1 | Finish GNSS scientific qualification: independently anchor GST, replay real Galileo captures through decoding/week association/propagation, and compare the numerical chain against an independent implementation and reference data. | Reproducible capture provenance, time-scale uncertainty, rollover/loss/reordering cases, and quantified residuals. |
| P1 | Complete the raw GNSS → signal-specific pseudorange → trusted satellite state → correction → SPP/PVT path. Keep GPS L1 C/A support distinct from Galileo/BeiDou/GLONASS until each signal, bias, time-scale and frame contract is qualified. | Independent truth comparison with availability/error metrics, device/route splits, and explicit abstentions for unsupported or incompatible inputs. |
| P1 | Qualify orbital identity and propagation accuracy against independent fixtures, especially the documented deep-space reference deviation. Keep measured GNSS geometry distinct from catalog predictions. | Versioned fixture provenance, cross-implementation comparisons, and bounded accuracy claims. |
| P2 | Complete Neural Lab data licensing/provenance, label quality, grouped device splits, leakage checks, calibration, OOD and cross-device evaluation before selecting a runtime or shipping a model. | A reproducible holdout report and validated model/runtime receipt; otherwise preserve inference as unavailable. |
| P2 | Run broader Android instrumentation and failure/cancellation tests for export, Room, service lifecycle, and supported Android versions, including API 26–28. | Targeted instrumentation results and recovery evidence; a JVM test is not a substitute. |
| P3 | Complete privacy/security review, migration/release checks, production signing, and release qualification. | Signed release pipeline and documented privacy, compatibility, and rollback acceptance. |
| Deferred | ESP32/Arduino, USB-Host/OTG and board protocol qualification. | Do not begin until the standalone Android and scientific work is prioritized; keep this path independent of current GNSS functionality. |

## Non-claims

- The decision tensor is not trained-model inference; the rule outcome is not a GNSS fault classifier.
- `NO_RULE_TRIGGERED` does not mean normality, no interference, or a valid position.
- Receiver-reported GNSS acquisition and Android provider SV counts are not independently validated PVT or accuracy.
- A successful APK build/install does not qualify navigation science, RF performance, release signing, or attached-board operation.
- The debug APK is for development and testing only.

## Current checkpoint (2026-12-22)
Historical results above remain unchanged. Current deployment, wireless compile evidence, open gates and next actions: https://github.com/Vice13th/Horizon/tree/feature/independent-wireless/docs/HANDOFF_WIRELESS_STAGE1_2026-12-22.md (local file: D:\HorizonBorn\Appsource\docs\HANDOFF_WIRELESS_STAGE1_2026-12-22.md). Branch publication not yet performed; use local file. Wireless candidate compiled, not flashed; BLE/Android wireless pending.
