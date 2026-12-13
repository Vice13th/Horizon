# Changelog

## 2026-12-13 - Bound Fusion topology presentation

- Limit the Fusion topology dashboard projection to 12 displayed temporal associations. Report total retained associations, omitted-for-display rows, and engine-level omitted rows separately; the committed snapshot, multimodal evidence, and export inputs remain unchanged.
- Add model tests for the display limit, omission counts, and unavailable-state behavior. The focused dashboard model suite passed (10 tests); debug assembly, lint (52 warnings, 4 hints, 0 errors), and install/launch on SM-A075F / Android 17 (API 37) passed. The updated populated topology presentation has not yet been re-verified on-device.
- Update the current technical handoff and validation receipts with the exact APK SHA-256 and remaining device checks. Both `canonical-app` checks passed for code commit `99ce858`; a documentation-only follow-up may trigger another CI run. ESP32/firmware was not changed.

## 2026-12-13 - Integrate neural decision observatory into Fusion

- Merge the Neural Lab GNSSLogger intake into Fusion and route the legacy Neural Lab section ID to the unified workspace.
- Add a deterministic, versioned 8-channel tensor from one committed Fusion window, excluding stale/untrusted features and preserving explicit missing bits and window provenance.
- Add separate advisory, model-accuracy/calibration, and possible-error observatory panels. The decision output is rule-based and abstains/requires review explicitly; no neural inference or navigation correction is claimed because no validated model/runtime/data receipt is available.
- Add bounded local telemetry summaries for recorded Sensors, Cellular and Timeline windows, plus reason-coded observed GNSS diagnostics and a stable internal decision-log formatter. Missing data remains unavailable; these panels do not start collection or assert signal health.
- Combined JVM gate: 821 tests, 818 passed, 3 skipped, 0 failures/errors; debug APK assembly passed. The final APK was installed with `adb install -r` and launched on SM-A075F / Android 17 (API 37) without clearing app data. `ACCESS_LOCATION_EXTRA_COMMANDS` is absent from both the APK and installed package. SHA-256: `DE7489CBF6CB3A2E243069BCA7455FB3B4ADB35711B322F712A050CB9A4C8491`. This is not a PVT/scientific-accuracy validation.
- `:app:lintPrimaryDebug` passed (52 warnings, 4 hints, 0 errors). The two focused `ExportEngineFailureCleanupInstrumentedTest` cases also passed on the connected handset; the full instrumentation suite was not run.
- Updated the public VICE13TH LABS landing page through `Vice13th/Vicelabs#13`; a live scrape verified the Horizon card, source/status links, portfolio visibility count and capability non-claims. Horizon source/docs were pushed to the existing draft PR `Vice13th/Horizon#5`.

## 2026-12-13 - Remove provider assistance requests

- Remove manual and automatic PSDS controls, request policy/controller, Android provider-command permission, service audit events, Fusion request findings, and assistance-request export records. Native Android GNSS observation capture remains unchanged; Android/receiver/carrier-managed assistance is outside Horizon's control.
- Bump the Fusion ZIP schema to v3 because assistance-request CSV, manifest counts and integrity counts are no longer part of the bundle. Update current capability and data-contract documentation.

## 2026-12-13 - GNSS workstream foundations and handset smoke test

- Add isolated GNSS identity discovery, navigation callback telemetry, strict diagnostic SPP input validation, Galileo broadcast-derived ECEF-to-ENU geometry, and sequence diagnostics; generalize WLS to estimate separate receiver clocks per active constellation.
- Add unit coverage and update the API, numerical/data contracts, traceability, status, and execution-plan documentation. These diagnostics are not wired into live UI/session/export paths and do not claim operational PVT.
- Combined JVM suites: 808 tests, 0 failures, 3 skipped (app 776, OrbitCore bridge 13, Neural Lab contracts 4, Neural Lab 15); debug APK assembly, lint, repository consistency, and whitespace checks passed. Lint reported 53 warnings and 4 hints, with no errors.
- Install and short-session smoke on Samsung SM-A075F / Android 17 (API 37): recording started, GNSS and cellular acquisition reported available, observation count increased, and the 47-second session finalized. Android reported 11 SVs across four constellations, 10 used. No crash or session-transition race was observed.
- APK SHA-256: `6675D0CDECC02AD932635AB48F6B845197AD3DB1530AF42BA40CD869799D0F78`. This validates acquisition and lifecycle only, not positioning accuracy, scientific correctness, or the new isolated modules on-device.

## 2026-12-12 - GST week resolution engineering slice

- Add an isolated, integer-exact Galileo broadcast week resolver with explicit epoch bounds and reason-coded abstention; no live PVT integration.
- Four new JVM tests pass; 784 combined test receipts, 781 passed, 3 skipped, zero failures/errors (other module receipts up-to-date). [Evidence](docs/GST_WEEK_RESOLUTION_CHECKPOINT_2026-12-12.md).
- Add CRC-qualified, bounded Galileo I/NAV word 5/word 6 historical GST association; matching is session/SVID/window/TOW constrained and remains outside live PVT.

## 2026-12-13 - GST handoff and device diagnosis

- Document the complete GST branch scope, resolver contract, synthetic CRC-qualified word-5/word-6 association, test/build evidence, GitHub PR state, device observations and remaining scientific/device gates in the [technical handoff](docs/HANDOFF_GST_WEEK_RESOLUTION_2026-12-13.md).
- Add a staged, evidence-gated [execution plan](docs/HORIZON_MASTER_PROMPT_EXECUTION_PLAN.md) for all five supplied Horizon engineering master-prompt workstreams; extracted source document remains local and git-ignored.
- Final-source module gate: 788 JVM tests (785 passed, 3 skipped), debug assembly and lint successful (43 warnings, 4 hints, 0 errors); final debug APK SHA-256 `E613242D7C88AB60E2147A3B6D1260B457E6C460BCDEF65470AAB162F996CDAF`.
- ADB showed the app recording with location permission and the location service enabled, but zero GNSS raw rows in the selected window and repeated Android `GnssMeasurements[0]` callbacks. No cause beyond the observed empty measurements is inferred.
- Installing the debug APK required uninstalling a signature-incompatible prior debug package; that uninstall deleted its local app data. No production release or GNSS acceptance is claimed.

## 2026-12-09 - Galileo / GNSS NavLab engineering checkpoint

- Retain cancelled or timed-out collectors in shutdown accounting.
- Decode Galileo nominal I/NAV, CRC-24Q and typed CED words 1-4; compute reference-epoch ECEF/clock diagnostics.
- Bound GNSS callback capacity to 512 and batch durable persistence (16 rows, 8 ms target); Room schema remains 7.
- Two A07 live sessions: 1,142/1,142 GNSS rows persisted; controlled device stress: 1,600/1,600 raw rows plus 800 competing rows, zero rejected/pending.
- Public historical RINEX/SP3 comparison: 4,616 states; public nonzero TimeOffset arithmetic regression: 117 GPS rows. No fully aligned SISRE or physical timing calibration claim.
- App JVM 748 total, 745 passed, 3 skipped; prior Room 7/7 and new stress 1/1 on A07. [Evidence](docs/GNSS_EXTERNAL_VALIDATION_CHECKPOINT_2026-12-09.md).
- Side-by-side debug NavLab, versionName 2.0.0-alpha.2/versionCode 3. No live PVT, production signing or firmware change.

## 2026-12-06 — Horizon Observatory 2.0.0-alpha.2

- Integrated the verified TSK-039 bounded GNSS export path: 256-row keyset ingestion, private per-export SQLite spool, indexed correlation queries, cancellation-aware reads and streamed domain JSON/CSV output.
- Preserved the in-memory `GnssCorrelationEngine` as the semantic reference and added regression coverage for status ranking, navigation duplicate handling, latest-evidence tie behavior and status-window boundaries.
- Removed session-wide correlation row/payload cutoffs while retaining the per-status-row pathological-input guard of 2,000 satellites; no persisted rows are silently truncated.
- Bumped Android app metadata to versionCode 3 / `2.0.0-alpha.2`. Room schema remains version 7; no migration or schema change was introduced.
- Added the technical export/data-completeness reference with anonymized target-device measurements, parity/integrity results, reproducibility steps and explicit verification limits.
- Target-device evidence: exact GNSS snapshot parity for 84,970- and 145,550-observation sessions; all 13 archive member checksums and ZIP CRC checks passed; exported SQLite integrity and sequence checks passed; Room source database remained byte-identical.
- Critical limitation: one measured session rejected 29,954 of 97,830 GNSS callbacks (30.62%) before Room persistence. This is a separate upstream acquisition/backpressure issue; the exporter preserves only persisted evidence.
- Fresh public-candidate gate: 756 JVM tests passed (0 failures, 0 errors, 3 skipped); debug APK assembly and lint succeeded (57 findings: 53 warnings, 4 hints, 0 errors); repository consistency and `git diff --check` passed.
- No production release signing, release build, instrumentation suite or deliberate failure/cancellation fault injection is claimed.


## 2026-12-06 - Engineering documentation expansion

- Added module/API reference, data contracts, Room schema and migration notes, timestamp/unit/provenance semantics, and source-to-test traceability.
- Added session/service/analysis/USB state machines, protocol payload layouts, serial transport bounds, error paths, and an explicit note that USB attach does not auto-launch the Android app.
- Added clean developer setup, Android/firmware build and test commands, migration/protocol/model change workflows, troubleshooting and release gates.
- Expanded Neural Lab research documentation with distinct model tasks, paper references, dataset provenance/licensing blockers, label-identifiability warnings and model promotion gates.
- Added direct dependency/license provenance and supply-chain readiness notes; updated contribution/security guidance, firmware docs and repository documentation navigation.
- Documentation-only change: no application, firmware, model, dataset, APK or hardware state was changed. No physical OTG test or board flash was performed.
- Validation and test results are recorded in docs/BUILD_AND_VALIDATION.md and the final documentation handoff.


## 2026-10-25 — Fusion Lab evidence, bounded history, and final verification receipt

- Bounded on-screen session analysis to the newest 512 observations, avoiding full-history materialization in the UI. This changes the displayed/analysed window; it is not equivalent to full-history scientific analysis.
- Changed the stop-session integrity audit to ordered keyset pages of 512 rows, an incremental audit accumulator, and a persisted row-count check. Unit tests validate the paging callback contract; the stop/drain/recovery path still needs end-to-end replay on the preserved 167,044-row database.
- Corrected the experimental SPP/WLS weighted residual RMS units and explicitly flags the no-residual-redundancy case for four observations/four unknowns. It remains synthetic-only and is not wired to Android raw pseudorange/navigation-message/ephemeris processing.
- Carried forward Fusion bundle schema v2, export/count/hash validation, coordinate input validation/share UI, pseudorange-rate feature mapping, and receiver-observed diagnostics.
- Forced serialized Gradle gate: 88 tasks executed; app 426 tests / 0 failures / 0 errors / 3 skipped; bridge task passed; `:propagation-contract:test` was `NO-SOURCE` and is not counted as a test pass.
- Current Debug APK: 11,624,920 bytes; SHA-256 `93869F9362EA60DD8DFE3D04B3BEBE5524CF672659D1D7D7A39B90EC6BE617A9`. Build output, artifact copy, and previously pulled installed `base.apk` matched. A bounded `adb install -r` cold-start smoke succeeded on Samsung SM-A075F / Android 16; a later read-only ADB recheck was blocked by `no devices/emulators found` and is not counted as a fresh test.
- Implementation commit `30d844cec65345156edb38811382ad58889190a8` and documentation publication commit `6a71e0c5c158dd4ea66d6be266ee99b36f2220f2` were pushed normally to `feat/fusion-lab-2026-10-25`. This refresh is local-only unless separately authorized for publication.
- Current follow-up gates remain open: replay the newest APK against the preserved large DB in isolation; prove stop/drain/audit/recovery end-to-end; implement the actual raw-GNSS-to-pseudorange/navigation-state path; evaluate a public raw-GNSS dataset against independent truth; validate API 26–28 and endurance/process-death behavior; calibrate detectors; verify Room migration provenance, clean-machine reproducibility, and production signing.

See `docs/verification/HORIZON_DOCUMENTATION_AND_ARTIFACT_REFRESH_2026-10-25.md` and `artifacts/fusion-lab-current-receipt-2026-10-25.json` for the consolidated source and artifact ledger.

## 2026-10-25 â€” Nanosecond precision and reference validation

- Removed adapter millisecond truncation by converting full epoch seconds/nanoseconds into the runtime Instant representation.
- Added bounded caching of initialized satellite instances, per-instance synchronization, recovered-period model metadata, typed OMM numeric fields and finite-input/output guards.
- Added sub-millisecond, non-finite-time, concurrent determinism and official CelesTrak Java reference tests.
- Verified the local TLE fixture is byte-identical to the official CelesTrak archive. Added and hash-pinned the archive's Java output as a second tested reference.
- Tightened the reference-time tolerance to 0.5 microseconds. All 629 Vallado/PyPI rows, 37 satellite-23599 rows and 666 successful official Java rows passed.
- Full forced Gradle build: 88 tasks; bridge 12 tests pass; app 380 tests, 0 failures/errors, 3 skipped; contract task NO-SOURCE; debug APK assembled but not installed.
- See docs/verification/RECEIPT_2026-10-25_NANOSECOND_TIME_PRECISION.md and docs/research/ORBIT_ACCURACY_RND_2026-10-25.md.


## 2026-10-24 — Canonical Horizon Parallel migration candidate

- Integrated the approved Horizon Parallel Android implementation at the canonical repository root through `migration/horizon-parallel-canonical-2026-10-24`.
- Preserved the `primary`, `ts`, and `t1` identities and added the `parallel` installation flavor with its own resources and provider authority placeholders.
- Retained the existing three Gradle modules and authentic Room v7 schema; did not fabricate Room v5/v6 baselines.
- Added a file-level documentation/configuration audit, migration provenance, public-disclosure notes, and rollback procedure.
- Carried forward the 2026-10-24 two-session GNSS accounting results with the correct scope; issue #3 and scientific/release gates remain open.
- Excluded generated APK/test-output archives, local screenshots/XML, duplicate raw research exports, private recovery traces, and an unverified third-party source JAR from the canonical tree. Their disposition is recorded in the audit matrix; source history and source repository remain intact.

Earlier dated records remain historical and retain their original findings and artifact hashes.
