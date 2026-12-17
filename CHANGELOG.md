# Changelog

## 2026-12-17 — Session start/stop and live snapshot resilience

- Session controls now expose STOP during the asynchronous start window, and the service completes a pending stop after startup instead of losing the command or leaving a foreground service stranded. Starts received during shutdown are deferred until finalization completes, and the stop latch is cleared only after a successful close.
- Shared panels now read a bounded newest window per persisted observation type, so high-rate streams cannot evict rare types from the common UI snapshot. Empty refreshes retain the last committed rows for that same session; new sessions still start empty until evidence is persisted. Fusion's input counter now labels the aggregate count separately from its per-type maximum.
- Focused JVM tests passed, and all 5 Room instrumentation tests passed on Samsung SM-A075F / Android 17 (reported by the issue worktree owner). Primary Debug assembly from commit `76ec7983ebd203ca47838040f36be046043f5c51` succeeded; the APK SHA-256 is `4D264557CE927EA7A00D0D3A2756411EB6B6B5AE139CB9ED690841F7271CDFEE`.
- A post-fix >1-minute manual session and rapid start/stop/restart cycle remain unverified because ADB disconnected before finalized session evidence was captured. The earlier Dec 17 live audit predates this fix and is not post-fix evidence. See [the reliability-fix verification receipt](docs/verification/SESSION_RELIABILITY_FIX_2026-12-17.md) and its [machine-readable artifact](artifacts/session-reliability-fix-2026-12-17.json).

## 2026-12-17 — GNSS Health constellation names and device audit

- GNSS Health now labels current-evidence rows and constellation summaries with human-readable constellation names (GPS, SBAS, GLONASS, QZSS, BeiDou, Galileo, IRNSS / NavIC). Unrecognized Android constellation codes remain explicitly unmapped and include their numeric code.
- Added pure JVM coverage for known names and unknown-code behavior.
- Ran a 334-second foreground session on Samsung SM-A075F / Android 17, sampled the GNSS Health screen 21 times during 258 seconds, stopped explicitly, confirmed `COMPLETED`, and reviewed finalized delivery counters and the app-reported export result.
- The screen remained populated in all 21 samples, but a short-window reduction was observed once (23 C/N0 samples / 6 correlated rows versus the usual ~70 / ~55), recovering on the next sample. The same run recorded callback rejections; this is not evidence of lossless acquisition.
- This live audit predates the session reliability fix above. Its UI sampling and lifecycle observations are historical and do not verify the later fix.
- Smoke-opened the primary sections and available utility screens. Fusion remained disabled, Cellular and antenna metadata were unavailable, and no CP210x device was attached. See [the full audit receipt](docs/verification/LIVE_APP_AUDIT_2026-12-17.md) for precise limits.

## Follow-up — Domain-aware source timestamp diagnostics

- Updated integrity audit, session analysis, export preflight and session finalization to compare source timestamp regressions within known timestamp domains; unknown-domain values are counted but not compared. Ingestion timestamp integrity remains unchanged.
- Added same-domain/interleaved-domain and cross-domain regression tests. No Room or export schema migration is required.
- Historical global regression counts remain recorded as results of the prior implementation; they are not comparable with the updated diagnostic. No archived device session was recalculated.

## 2026-12-13 — Bounded sensor persistence

- Added sensor-only collector batches capped at 16 observations or 50 ms, whichever occurs first; source close flushes a final partial batch. Sampling rate, raw values, timestamps and callback acceptance/rejection accounting are unchanged.
- Changed Room pending-to-evidence drains to move ordered batches of at most 128 rows atomically. Each row is still durably enqueued before collector delivery is acknowledged; no Room schema change or destructive migration was made.
- Added JVM coverage for maximum batch size, final partial batches and timeout flush, plus Android Room coverage for ordering, duplicate protection, transaction rollback, queue recovery and drains exceeding one batch.
- Focused validation passed: 5 JVM tests across the batching and sensor-source suites; 6 Room instrumentation tests on Samsung SM-A075F / Android 17. Primary Debug APK assembled (SHA-256 `42F1542342A93DE981E0A5A14F873FF907F0497D9CF7CD73C20483A555BEF540`).
- No post-change live sensor capture was completed, so improvement over the previously observed 78.98% channel-full rejection rate is unverified. The device UI was gated behind a Telegram biometric prompt during the attempted smoke launch.
- Reworked the Overview session-control responsive threshold to prevent three actions from compressing the `CREATE SESSION` label below 440 dp; added width/font-scale policy coverage. Visual device verification remains pending because the handset was locked.

## 2026-12-13 — GNSS health, evidence telemetry, and live device verification

- Added the main GNSS health/control surface, current-window signal and clock diagnostics, delivery counters, and a local read-only assistant decision log. Candidate indicators remain diagnostics; they are not spoofing/NLOS verdicts or integrity guarantees.
- Added fixed-rate 1x sky-dome rotation with no in-dome pause/speed controls, retained touch drag and reduced-motion behavior, and synchronized live orientation with the resumed lifecycle. Device smoke inspection found no rotation-vector sensor on SM-A075F; orientation remained unavailable there.
- Added Fusion temporal-alignment exclusion counts and snapshot telemetry for feature coverage/freshness, plus guarded deletion for completed/crash-closed sessions with Android instrumentation coverage.
- Changed ESP32 host protocol test checks to remain active in Release builds (`NDEBUG`); Debug host build and CTest passed on this workspace.
- Latest Android verification: 765 JVM tests passed across app (733), Neural Lab (15), Neural Lab contracts (4), and OrbitCore bridge (13); connected instrumentation reported 39 passed and 2 skipped; app/library lint and Primary Debug APK assembly passed. The two skipped tests are the existing Room migration tests.
- Installed APK on Samsung SM-A075F / Android 17 matched the build artifact SHA-256. A foreground 82-second live session finalized with 5,289 contiguous persisted observations and exact GNSS raw/clock/status/navigation callback-to-persistence reconciliation.
- Live evidence and limitations are recorded in [the device verification receipt](docs/verification/LIVE_GNSS_CAPTURE_2026-12-13.md) and its sanitized [machine-readable artifact](artifacts/live-gnss-capture-2026-12-13.json). The raw location-bearing session ZIP remains on the device and is not committed.
- Material limitation: sensor callback queues rejected 12,936 of 16,378 sensor rows (78.98%) as full; the legacy global source-time audit counted 1,763 regressions while ingestion order remained monotonic. Causes and impact require follow-up; no position accuracy, integrity, or calibrated uncertainty is claimed.
- Existing source and documentation work in the dirty checkout was published together; no APK, raw observations, coordinates, screenshots, or local database was added to source control.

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
- Carried forward Fusion bundle schema v2, export/count/hash validation, coordinate input validation/share UI, pseudorange-rate feature mapping, receiver-observed diagnostics, and best-effort PSDS request tracing. PSDS provider completion is not claimed.
- Forced serialized Gradle gate: 88 tasks executed; app 426 tests / 0 failures / 0 errors / 3 skipped; bridge task passed; `:propagation-contract:test` was `NO-SOURCE` and is not counted as a test pass.
- Current Debug APK: 11,624,920 bytes; SHA-256 `93869F9362EA60DD8DFE3D04B3BEBE5524CF672659D1D7D7A39B90EC6BE617A9`. Build output, artifact copy, and previously pulled installed `base.apk` matched. A bounded `adb install -r` cold-start smoke succeeded on Samsung SM-A075F / Android 16; a later read-only ADB recheck was blocked by `no devices/emulators found` and is not counted as a fresh test.
- Implementation commit `30d844cec65345156edb38811382ad58889190a8` and documentation publication commit `6a71e0c5c158dd4ea66d6be266ee99b36f2220f2` were pushed normally to `feat/fusion-lab-2026-10-25`. This refresh is local-only unless separately authorized for publication.
- Current follow-up gates remain open: replay the newest APK against the preserved large DB in isolation; prove stop/drain/audit/recovery end-to-end; implement the actual raw-GNSS-to-pseudorange/navigation-state path; evaluate a public raw-GNSS dataset against independent truth; validate API 26–28 and endurance/process-death behavior; verify PSDS/OEM radio behavior; calibrate detectors; verify Room migration provenance, clean-machine reproducibility, and production signing.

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
