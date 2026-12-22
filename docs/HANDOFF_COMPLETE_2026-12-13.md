# Horizon Observatory — Complete Engineering Handoff

**Snapshot date:** 2026-12-13  
**Repository:** `Vice13th/Horizon`  
**Published workstream:** [Draft PR #5](https://github.com/Vice13th/Horizon/pull/5), branch `feature/gnss-gst-week-resolution`  
**Runtime:** `horizon.observatory.v2.debug`, `2.0.0-alpha.2` (versionCode 3)  
**Audience:** engineering, validation, release, and future implementation owners

## Executive summary

Horizon is a standalone Android observatory for phone-native GNSS, supported device sensors/cellular observations, bounded diagnostics, session persistence/export, and orbital visualization. The current source combines the GNSS/Galileo engineering workstream with the Fusion/Neural Observatory integration. No external board is required for those paths. ESP32/Arduino, USB-Host/OTG and firmware qualification remain deferred and were not changed by the latest work.

The latest Fusion improvement bounds topology-panel rendering to 12 temporal associations and distinguishes total retained edges, UI-only omissions, and engine-level omissions. This changes presentation only: it does not truncate the committed association set, multimodal evidence, or export input. The focused model tests, debug build, lint, install/launch smoke, repository-quality check, and CI for the last published source/documentation snapshot passed. The updated topology labels have not yet been visually checked with a populated Fusion snapshot on-device.

This is not a production release or a scientifically qualified navigation receiver. Neural inference/model accuracy, independent absolute GST anchoring, and end-to-end application-derived PVT are not established. Do not infer completion of those gates from source presence, synthetic tests, CI, or a successful handset acquisition.

## Delivered capabilities and boundaries

### Android acquisition and evidence

- Android GNSS measurement/status/navigation and clock callbacks, provider fixes, and device-dependent sensor/cellular observations are collected in user-controlled sessions and persisted with event/sequence provenance.
- GNSS observation delivery and session export have bounded buffering, batching, durable Room persistence, a private per-export SQLite correlation spool, bounded keyset reads, streaming archive generation, and integrity checks.
- GNSS observatory screens show received data and explicit unavailable states. Receiver-reported AGC/C/N0 and Android provider satellite usage remain device-reported evidence, not calibrated RF quality or proof of position accuracy.
- Bounded Sensors, Cellular, Timeline and persisted decision-log summaries describe recorded evidence. They do not silently start collection or establish causality, health, spoofing/jamming, or completeness.
- Session export contains diagnostic identity/navigation summaries while preserving source rows. CRC/parity, decoded fields, and source-reported telemetry remain explicitly distinct; these do not establish authentication or complete navigation decoding.

### GNSS/Galileo diagnostics

- GPS L1 C/A pseudorange derivation is a diagnostic path using exact event-key matching and fail-closed timing checks; unsupported or incomplete inputs abstain.
- Galileo I/NAV nominal decoding, CRC-24Q diagnostics, typed CED words 1–4, bounded word association, reference-epoch broadcast state and reference-week ECEF-to-ENU geometry exist as isolated/diagnostic modules.
- The GST week resolver requires explicit caller-provided inclusive epoch bounds and provenance. Synthetic tests validate week/TOW arithmetic and bounded historical word association; no independent live GST anchor or qualified GGTO is provided.
- A diagnostic single-constellation SPP input bridge validates provenance, frame, time domain, epoch age, uncertainty and duplicate constraints before the numerical solver. It is not connected to the live session path.
- WLS supports a numerical state with three position states plus one receiver-clock state per represented constellation. That math does not convert time scales, resolve signal biases, establish mixed-system compatibility, or provide an app-derived PVT.
- Historical reference comparisons and device captures are evidence about their specific datasets/runs only. They are not a substitute for independent truth, surveyed positions, or qualified operational performance.

### Fusion and Neural Lab

- Fusion consumes one bounded immutable committed session window and provides event-time associations, source/freshness summaries and robust deviation candidates.
- The topology UI shows at most 12 associations. It reports retained total, omitted-for-display count, and engine-truncated count separately. The committed snapshot and evidence/export contracts remain unchanged.
- The integrated Neural Lab route accepts an explicitly user-selected GNSSLogger Raw CSV as local aggregate-only context. Imported aggregates are not mixed with the live Fusion tensor. The file, URI and raw rows are not sent to Fusion.
- The eight-channel `horizon-fusion-decision/1` projection is deterministic and evidence-gated. Its output is rule-based; it is not a trained model input in production. Readiness, calibration, uncertainty and possible-error panels explicitly mark unavailable/unvalidated states.
- No trained inference runtime, validated weights, licensed/labeled holdout set, measured model accuracy, calibrated probability, applied correction, or integrity bound is claimed.

### PSDS and board scope

- Horizon-managed PSDS/provider-assistance requests, related controls, permission, service events, Fusion findings and export fields were removed. The Fusion archive schema is v3.
- Native Android GNSS observation continues. Removal of Horizon-managed requests is not a claim that the OS, modem, carrier, or receiver never uses its own assistance mechanisms.
- ESP32 firmware, board protocol, USB-Host/OTG and connected-board acceptance were not modified or validated.

## Verification and artifact receipt

| Gate | Result | Limits |
|---|---|---|
| Combined JVM suites (integration source gate) | 821 total; 818 passed, 3 skipped, 0 failures/errors | App 789, OrbitCore bridge 13, Neural Lab contracts 4, Neural Lab 15. `:propagation-contract:test` was `NO-SOURCE` and excluded. |
| Latest `FusionDashboardPanelModelsTest` | 10 passed, 0 failures/errors | Covers 12-edge projection, omitted-count semantics, untruncated multimodal data, and no-snapshot states. |
| Debug APK assembly | `:app:assemblePrimaryDebug` passed | Development/debug signing only. |
| Latest APK | 12,875,931 bytes; SHA-256 `D2B3A42424104F872708BA1B7FB34AEEA221440B4EE4FCB35EC6F5BA6F5FC6C7` | Built from topology implementation commit `99ce858`; later source changes in this handoff are documentation-only. |
| Android lint | `:app:lintPrimaryDebug` passed; 52 warnings, 4 hints, 0 errors | Repository-wide lint findings. |
| Focused connected instrumentation | 2 exporter failure-cleanup cases passed | Not the full Android instrumentation suite. |
| Repository consistency | `tools/CHECK_REPOSITORY_QUALITY.ps1` passed: 522 tracked files, 50 active Markdown files, no failures/warnings; `git diff --check` passed | Static consistency only. |
| GitHub CI | Both `canonical-app` checks passed for code commit `99ce858` and documentation-only snapshot `e888904` | See PR #5 for the final handoff-refresh head/check state. PR stays draft. |
| Handset install/launch | `adb install -r` and launch passed on Samsung SM-A075F / Android 17 (API 37); existing app data preserved; app process remained present | Does not validate the populated topology presentation on the updated APK. |
| Prior handset acquisition | Short phone-native session finalized `COMPLETED`: 115 raw GNSS rows, 115 exact clock matches, 30 derived GPS L1 C/A pseudoranges, 85 abstentions, 6 clock events | Acquisition/finalization only; no coordinates or session identifier retained in docs. |
| Prior Fusion walkthrough | `PARTIAL` window: 512 observations, 3 source summaries, 386 features, 3 findings; engine reported 6,299 omitted pairs | This observation predates the 12-edge UI bound. A user CSV was not selected/imported. |

### Exact local debug APK

- Repository-relative path: `app/build/outputs/apk/primary/debug/app-primary-debug.apk`
- Package/version: `horizon.observatory.v2.debug`, `2.0.0-alpha.2` / versionCode 3
- Size: 12,875,931 bytes
- SHA-256: `D2B3A42424104F872708BA1B7FB34AEEA221440B4EE4FCB35EC6F5BA6F5FC6C7`

The source build receipt, APK, and handoff may be bundled together locally. The package manifest must state the source commit separately from the APK's build commit when they differ.

## Open work, ordered by evidence and dependency

### P0 — finish product walkthrough and display verification

1. On a committed high-association Fusion window, verify the new topology panel renders no more than 12 edges and displays total, UI-omitted and engine-omitted counts accurately. Confirm scrolling and the other panels remain usable.
2. Select a user-provided GNSSLogger Raw CSV and verify local aggregate-only import, validation errors, and separation from the live Fusion tensor. Do not fabricate a CSV or call absent input a passed import.
3. Exercise empty, stale and partial states across Sensors, Cellular and Timeline panels; validate observed-diagnostic export and event-log summaries against persisted records.

### P1 — close scientific GNSS and orbit gates only with independent inputs

1. Obtain provenance-pinned Galileo capture(s), independently decoded GST epoch anchor, GGTO/timing uncertainty and reproducible rollover/loss/reordering fixtures.
2. Replay decoder/week association/ephemeris propagation against an independent implementation and reference vectors. Record residuals and uncertainty; do not infer an absolute GST anchor from phone wall time.
3. Complete signal-specific observable to satellite state/corrections/SPP only where time scale, bias, coordinate frame, health and ephemeris contracts are qualified. Compare with surveyed/reference truth across devices/routes and retain explicit abstentions.
4. Investigate documented OrbitCore deep-space propagation deviations against pinned independent fixtures; separate orbital prediction from measured GNSS geometry.

These are blocked where the required source captures, independent anchors, ephemerides, or truth data are unavailable. Synthetic fixtures can improve contract coverage but cannot satisfy these acceptance gates.

### P2/P3 — reliability and release

- Expand service/HAL backpressure and persistence/export fault injection, cancellation, SQLite/disk-full handling, supported API/device coverage (including legacy API levels), and migration checks.
- Complete privacy/security review, dependency/license provenance, production signing, release compatibility and rollback evidence.
- Keep inference unavailable until dataset licensing/provenance, label quality, grouped device splits, leakage checks, calibration, OOD and cross-device evaluation pass a reproducible holdout gate.
- Continue to defer ESP32/USB-Host/OTG/firmware until standalone Android and scientific gates are prioritized and independently scoped.

## GitHub and documentation state

- Horizon source and documentation are on draft [Vice13th/Horizon#5](https://github.com/Vice13th/Horizon/pull/5). Do not merge before remaining scientific gates close.
- The public VICE13TH LABS landing-page change was published through [Vice13th/Vicelabs#13](https://github.com/Vice13th/Vicelabs/pull/13); its live page was checked after publication. This does not substitute for Horizon source CI or scientific acceptance.
- Primary continuation documents: [Fusion/Neural handoff](HANDOFF_FUSION_NEURAL_OBSERVATORY_2026-12-13.md), [GNSS workstream validation](GNSS_WORKSTREAM_VALIDATION_2026-12-13.md), [GST handoff](HANDOFF_GST_WEEK_RESOLUTION_2026-12-13.md), [build and validation](BUILD_AND_VALIDATION.md), [capability status](STATUS_AND_LIMITATIONS.md), [execution plan](HORIZON_MASTER_PROMPT_EXECUTION_PLAN.md), [architecture](architecture/SYSTEM_ARCHITECTURE.md), and [API reference](API_REFERENCE.md).

## Continuation checklist

- [ ] Check the actual latest PR head and `canonical-app` results before merging; keep PR #5 draft otherwise.
- [ ] Verify a populated high-association Fusion window on the current handset APK and capture only privacy-safe evidence.
- [ ] Import a user-provided CSV and test malformed/empty/large input paths without mixing raw file content into Fusion.
- [ ] Keep GST and PVT claims gated until independent reference data and truth are available.
- [ ] Regenerate the local clean source/artifact package after any source change; include a package manifest and SHA-256 checksums, and preserve earlier dated packages unchanged.
- [ ] Leave ESP32/firmware unchanged unless explicitly re-scoped.

## Current checkpoint (2026-12-22)
Historical results above remain unchanged. Current deployment, wireless compile evidence, open gates and next actions: https://github.com/Vice13th/Horizon/tree/feature/independent-wireless/docs/HANDOFF_WIRELESS_STAGE1_2026-12-22.md (local file: D:\HorizonBorn\Appsource\docs\HANDOFF_WIRELESS_STAGE1_2026-12-22.md). Branch publication not yet performed; use local file. Wireless candidate compiled, not flashed; BLE/Android wireless pending.
