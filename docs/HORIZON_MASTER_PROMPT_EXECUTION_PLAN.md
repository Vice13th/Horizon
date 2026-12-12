# Horizon Master-Prompt Execution Plan

## Purpose and governing constraints

This plan turns the five engineering workstreams in the supplied Horizon master-prompt collection into an ordered, evidence-gated implementation sequence. It is a roadmap, not a claim that every requested capability is present or validated.

All work must preserve raw HAL/protocol evidence, explicit time and frame provenance, immutable session-scoped results, deterministic abstention reasons, and the distinction between observed, diagnostic, and predicted data. Missing inputs remain unavailable; no zero-filling, fabricated confidence, calibrated accuracy, protection level, or `NOMINAL` integrity state is permitted. Android-device, RF, surveyed-truth, and independent-reference checks are release gates, not things unit tests can substitute for.

## Baseline and immediate close-out

The current working branch contains the GST week resolver follow-up, CRC-qualified historical word-5/word-6 association, regression tests, and technical handoff. The handset investigation found a running foreground observation service but zero raw measurement/clock rows in the selected window; it did not establish the RF/OEM cause. The current debug package was reinstalled after a signing mismatch, which deleted the prior package's local data. The device is presently unavailable over ADB.

Before feature work proceeds:

1. Run the complete JVM test gate serially, including all Android and library modules.
2. Build the final-source debug APK and run Android lint.
3. Run repository quality and whitespace checks; record exact test totals, lint findings, and APK SHA-256.
4. Commit and push the verified changes to `feature/gnss-gst-week-resolution`, update PR #5 with evidence and limitations, and review the resulting CI. Keep the PR draft and do not merge.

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

## Execution status

| Workstream | Status |
|---|---|
| GST handoff and bounded historical association | Implemented locally; final-source publication gate in progress |
| Unknown identity/signature registry | Planned; must first be reconciled with existing mappings and session models |
| Navigation UI/fusion/RINEX/ESP32 adapters | Existing raw capture/export paths require feature-by-feature evidence review; integration is not assumed |
| Time alignment and diagnostic SPP seam | Existing numerical cores are documented as diagnostic/isolated; live integration remains gated |
| Broadcast ephemeris-to-ECEF/ENU | Requires ICD/fixture verification before implementation can be treated as valid |
| Multi-constellation single-frequency WLS | Deferred until time-scale and bias semantics are independently specified |

The attached master-prompt DOCX was extracted locally to a git-ignored `.firecrawl/` artifact for analysis; it is not included in the repository changes.
