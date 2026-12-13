# Horizon Master-Prompt Execution Plan

## Purpose and governing constraints

This plan turns the five engineering workstreams in the supplied Horizon master-prompt collection into an ordered, evidence-gated implementation sequence. It is a roadmap, not a claim that every requested capability is present or validated.

All work must preserve raw HAL/protocol evidence, explicit time and frame provenance, immutable session-scoped results, deterministic abstention reasons, and the distinction between observed, diagnostic, and predicted data. Missing inputs remain unavailable; no zero-filling, fabricated confidence, calibrated accuracy, protection level, or `NOMINAL` integrity state is permitted. Android-device, RF, surveyed-truth, and independent-reference checks are release gates, not things unit tests can substitute for.

## Current execution priority and standalone scope

The current product objective is a useful, correct Android observatory without an attached external board. Android GNSS, constellation/signal monitoring, orbit catalog/prediction, and scientific calculations must remain usable independently. Microcontroller, ESP32/Arduino, USB-Host and serial-protocol work is explicitly deferred to a future phase; none is a prerequisite for the current GNSS or orbit workflows.

Execution order is: (1) close the applicable standalone reliability and handset-validation gates first; (2) connect observed GNSS identity and navigation diagnostics to the live observatory and preserved session exports; (3) qualify time-scale/GST provenance and real-capture replay; (4) complete the raw-GNSS-to-PVT chain and independent truth comparison. The handset smoke test verifies acquisition/lifecycle and available signal evidence only. Physical RF conditions, independently trusted time anchors, and surveyed/reference truth remain required evidence for scientific acceptance.

The current UI phase also integrates aggregate-only Neural Lab CSV intake into Fusion, exposes a versioned evidence-gated decision advisory in separate observatory panels, and adds bounded persisted-window Sensors/Cellular/Timeline summaries. These are diagnostics only: no validated neural inference, model accuracy, app-derived PVT, or navigation correction is claimed.

Horizon intentionally does not issue PSDS/GNSS assistance provider commands. Android, receiver firmware or carrier services may independently manage cached assistance data, but Horizon does not request, download, verify or expose it. This does not implement multi-constellation pseudorange derivation, satellite-state calculation, or PVT in Horizon.

## Baseline and immediate close-out

The published baseline contains the GST week resolver follow-up, CRC-qualified historical word-5/word-6 association, regression tests, and technical handoff. The earlier handset investigation found a running foreground observation service but zero raw measurement/clock rows in its selected window; it did not establish the RF/OEM cause. The latest validation below is a separate, short, successful acquisition session on the same handset after the current debug build was installed with `adb install -r`; no uninstall or app-data clear was performed.

Before feature work proceeds:

1. Complete the serial JVM, APK, lint, repository-quality, and whitespace gates for this implementation phase.
2. Record current APK identity and test the app on the authorized handset without clearing app data.
3. Commit and push the verified changes to the current feature branch, update PR #5 with evidence and limitations, and review the resulting CI. Keep the PR draft and do not merge.

The isolated orbit-catalog HTTP tests passed when rerun without proxy injection, and the full app test task passed serially. This supports a test-runner/environment sensitivity hypothesis but is not sufficient to call the earlier five assertion failures environmental; the full module gate remains required.

## Ordered engineering workstreams

### 1. Unknown identity and signal discovery

**Goal:** Keep raw Android constellation/SVID/message identifiers intact while resolving display identities through a versioned registry. Capture deterministic unknown signatures and distinguish active evidence from empty or unused placeholders.

**Implementation sequence:** Define raw identity and resolved descriptor types; implement table-driven standard mappings and explicit unmapped fallback; classify measurement/navigation activity without treating zero or absent fields as valid observations; aggregate immutable session signatures; expose an inspectable diagnostic/export representation. Add registry promotion only through reviewed mapping entries backed by captured fixtures.

**Acceptance:** Tests cover Android constellation codes, supported SVID ranges, GLONASS numbering conventions, unknown values, zero/unused rows, and stable fallback labels. Stored/exported raw values remain byte-for-byte unchanged. No heuristic frequency match silently upgrades a mapping to verified.

### 2. Navigation-stream diagnostics and downstream adapters

**Goal:** Make decoded message evidence useful without expanding what the evidence proves.

**Implementation sequence:** Keep the existing decoder registry/fallback and Galileo I/NAV parsing independent from Android UI; add explicit per-session/per-SVID counts and completeness from observed valid words only; represent CRC/parity rejection, stale state, and unknown types explicitly; map results into UI/fusion snapshots through a small immutable interface. Treat OSNMA fields as inspected metadata only unless authentication is implemented and independently validated.

**Optional export/transport adapters:** Add RINEX Navigation serialization only for complete, correctly decoded records and validate against independent RINEX parsers/fixtures. Add compact ESP32 summary framing only after the serial protocol's framing, versioning, checksum, backpressure, and compatibility requirements are confirmed. Raw diagnostic ZIP export remains the archival source of truth.

**Acceptance:** Realistic captured fixtures plus malformed/truncated/parity-failed cases; round-trip or independent-reader validation for RINEX; protocol tests for serial framing and corruption; UI/fusion tests proving unknown timing remains `TIME_UNKNOWN`/`UNAVAILABLE`. No decoder output is described as authenticated or suitable for PVT unless separately qualified.

### 3. Time alignment and opt-in diagnostic SPP

**Goal:** Preserve monotonic and constellation time domains and expose an explicit, non-authoritative solver seam.

**Implementation sequence:** Audit cross-source timestamp joins and stale/partial propagation; then define a diagnostic input/result interface around the existing pseudorange and WLS numerical modules. Require signal transmit-time satellite ECEF/clock data, finite positive uncertainty, unique satellites, compatible time/frame tags, and supported constellation scope. Return reason-coded abstentions for all unmet preconditions. Keep device/HAL fixes and experimental results separate in session state and exports.

**Acceptance:** Deterministic tests for week wrap, discontinuity, stale/missing fields, duplicate satellites, rank/conditioning, `N == 4` versus `N > 4`, and export separation. No live solver path is enabled by default. Activation requires independent replay fixtures and surveyed/reference truth.

### 4. Broadcast ephemeris to ECEF/ENU and anomaly diagnostics

**Goal:** Establish a typed diagnostic chain from decoded broadcast parameters to satellite state and observer-relative geometry, without mixing it with OMM predictions or HAL observations.

**Implementation sequence:** First complete ICD-verified field decoding and ephemeris assembly with explicit health, IOD, age, time scale, and missing-field states. Then implement the broadcast orbit/clock calculation and frame/unit conversions as a pure module. Add gap/IOD/clock-segment and observed-versus-derived comparisons as provisional flags. Keep SGP4/SDP4 (`DERIVED_PREDICTED`), broadcast-derived state, and HAL-reported values as distinct provenance variants.

**Acceptance:** Published/independent orbital fixtures, boundary/invalid-input tests, unit/frame invariants, and comparison against a second implementation. Only diagnostic flags may be emitted until real captures and reference comparisons establish validity. No causal spoofing claim, safety-of-life integrity, protection level, or `NOMINAL` state.

### 5. Multi-constellation single-frequency derivation and WLS

**Goal:** Extend eligibility from GPS L1 C/A to Galileo E1 and BeiDou B1 only when the Android-reported code and time-scale semantics are unambiguous. Model receiver clock states per active constellation rather than absorbing offsets.

**Implementation sequence:** Specify an explicit signal policy and time-scale conversion/provenance for each supported signal; retain the existing integer-nanosecond normalization and discontinuity guards; then generalize the WLS state to three position parameters plus one clock parameter per active constellation. Preserve QR with pivoting, condition checks, explicit minimum observations (`3 + K`), and redundancy reporting. Do not silently include unsupported GLONASS/SBAS or unmodeled inter-signal biases.

**Acceptance:** Independent per-constellation derivation fixtures, BDT/GPST handling tests, synthetic K=1/2/3 geometry tests, threshold/rank/condition/abstention tests, and independent numerical comparison. Hardware and surveyed truth are required before any operational positioning claim.

## Cross-cutting verification and release gates

- Every module has an interface small enough to test through its public result types; keep parsing, registry, numeric calculation, and Android adapters separable.
- Maintain immutable outputs and deterministic reason codes; never mutate source timestamps or replace raw rows with derived values.
- Keep documentation, traceability, API reference, changelog, and validation receipts synchronized with each completed phase.
- Run the smallest targeted tests after each change, then the combined module gate, debug assembly, lint, repository quality, and `git diff --check` before publication.
- Preserve device evidence with exact build identity, time-bounded logs, permissions, environment, and failure/recovery behavior. A disconnected ADB target is a stated blocker, not inferred acceptance.
- Do not merge the GST PR or mark end-to-end GNSS accepted until scientific replay, device acquisition, and reference-truth gates are closed.

## Historical GNSS workstream validation receipt

- JVM: app, OrbitCore bridge, Neural Lab contracts and Neural Lab suites passed: 808 tests total, 805 passed, 3 skipped, 0 failures. `:propagation-contract:test` is `NO-SOURCE` and excluded.
- Build/lint: `:app:assemblePrimaryDebug` and `:app:lintPrimaryDebug` passed. Lint reported 53 warnings and 4 hints, with no errors. Repository consistency and `git diff --check` passed.
- APK: `app/build/outputs/apk/primary/debug/app-primary-debug.apk`, package `horizon.observatory.v2.debug`, version `2.0.0-alpha.2`, SHA-256 `6675D0CDECC02AD932635AB48F6B845197AD3DB1530AF42BA40CD869799D0F78`.
- Device: Samsung SM-A075F, Android 17 / API 37. The existing device script was updated to accept this model on API 36 or newer (it previously blocked API 37 before install). The package was installed with `adb install -r`, preserving its data.
- Acquisition smoke test: a new UI-started observation session ran for 47 seconds and finalized as `COMPLETED`. `HorizonHealth` reported `gnss=AVAILABLE`, `cellular=AVAILABLE`, and an increasing observation count (2,892 in the last sampled health event before stop); Android GNSS provider logs reported 11 SVs across GPS, GLONASS, Galileo, and BeiDou, with 10 marked used. No app crash, low-memory, or illegal/concurrent session-transition signature was observed.
- Follow-up standalone handset sample: with no external board connected, a separate ~73-second session finalized `COMPLETED` and persisted 947 raw GNSS measurement, 71 clock, 71 status, and 99 navigation-message rows. Its last sampled status callback contained 55 SV entries, 17 provider-marked used. Raw signals represented GPS L1 C/A, SBAS L1, GLONASS L1, BeiDou B1, and Galileo E1. These remain receiver-reported acquisition evidence, not proof of navigation completeness, GST accuracy, app-derived PVT, or surveyed truth.
- Scope: the handset sessions are successful acquisition/lifecycle smoke tests, not validation of every isolated diagnostic module, independent raw-to-PVT truth, or operational-positioning accuracy.
- Full receipt: [GNSS workstream validation 2026-12-13](GNSS_WORKSTREAM_VALIDATION_2026-12-13.md).

## Execution status

| Workstream | Status |
|---|---|
| Fusion/Neural decision observatory and local telemetry panels | Integrated and unit-tested; final handset install/launch verified; no neural inference or accuracy claim |
| GST handoff and bounded historical association | Published baseline; PR #5 remains draft |
| Unknown identity/signature registry | Implemented as a pure module with synthetic tests; live UI/session/export integration and device capture remain open |
| Navigation message telemetry | Implemented as a pure summary with CRC/parity separation and tests; no UI/fusion/RINEX/ESP32 integration or Galileo completion/authentication claims |
| Time alignment and diagnostic SPP seam | Single-constellation validation bridge implemented and tested; not wired to live session analysis and no cross-constellation conversion is performed |
| Broadcast ephemeris-to-ECEF/ENU | Galileo reference-week diagnostic chain and IOD/time-gap findings implemented with synthetic/reference-vector tests; real capture, absolute GST, and independent second-implementation validation remain open |
| Multi-constellation WLS | Numerical solver supports K=1/2/3 separate clock states and `3 + K` observation minimum; GPS-only pseudorange deriver remains unchanged and Galileo/BeiDou signal/time-scale handling is still gated |
| Handset acquisition smoke test | Two completed sessions on SM-A075F / Android 17, including a ~73-second standalone sample with raw measurements and navigation callbacks; scientific PVT qualification remains open |

The attached master-prompt DOCX was extracted locally to a git-ignored `.firecrawl/` artifact for analysis; it is not included in the repository changes.

## Follow-up Fusion/Neural build and handset receipt

- JVM: 821 tests total; 818 passed, 3 skipped, 0 failures/errors (app 789, OrbitCore bridge 13, Neural Lab contracts 4, Neural Lab 15). `:propagation-contract:test` is `NO-SOURCE`.
- Build: `:app:assemblePrimaryDebug` passed. Android lint is recorded in [Build and validation](BUILD_AND_VALIDATION.md).
- APK: `app/build/outputs/apk/primary/debug/app-primary-debug.apk`, SHA-256 `DE7489CBF6CB3A2E243069BCA7455FB3B4ADB35711B322F712A050CB9A4C8491`.
- Device: Samsung SM-A075F, Android 17 / API 37. The APK installed with `adb install -r`, the app launched and remained in the foreground, and no fatal process log signature was observed. Existing app data was preserved.
- Permissions: `ACCESS_LOCATION_EXTRA_COMMANDS` is absent from both the built APK and installed package.
- Scope: the short final-build phone-native session verified acquisition/finalization only, not PVT validation or scientific acceptance. See [Fusion/Neural Observatory handoff](HANDOFF_FUSION_NEURAL_OBSERVATORY_2026-12-13.md) for remaining gates.
- Publication: Horizon changes and evidence are on draft PR [#5](https://github.com/Vice13th/Horizon/pull/5). The VICE13TH LABS landing-page refresh was merged in [Vice13th/Vicelabs#13](https://github.com/Vice13th/Vicelabs/pull/13) and live-scrape checked at <https://vice13th.github.io/Vicelabs/>.

### Bounded Fusion topology follow-up

The 2026-12-13 follow-up at PR head `99ce858` caps topology-panel rendering at 12 edges and distinguishes display omissions from engine omissions. The dashboard model suite passed (10 tests), and the updated debug APK assembled and installed/launched on SM-A075F / Android 17 (API 37). A committed-data device walkthrough of the updated presentation remains open because the post-install workspace had no committed Fusion snapshot. Both `canonical-app` checks passed for the code-bearing commit; a documentation-only follow-up may trigger a fresh run. See the [current handoff](HANDOFF_FUSION_NEURAL_OBSERVATORY_2026-12-13.md) and [build receipt](BUILD_AND_VALIDATION.md).
