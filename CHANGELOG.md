# Changelog

## 2026-12-05 — Public source snapshot and Android / ESP32 integration boundary

- Published Horizon Observatory 2 as a new public source snapshot in `Vice13th/Horizon` at commit `0672a07aec6096766ca9cdfebd27485de6a20fcc`. This is a new root commit, not a history-preserving import of every earlier development commit; see [project history](docs/PROJECT_HISTORY.md).
- The public tree includes the Android USB Host / CP210x transport, the ESP32 coprocessor firmware, and a separate Arduino Uno bridge target. Protocol framing, CRC, queueing and message responsibilities are documented in [the system architecture](docs/architecture/ANDROID_ESP32_SYSTEM_ARCHITECTURE.md).
- The 2026-12-05 project record reports ESP32 firmware flash/read-back verification and successful PC-side UART protocol checks. Android installation/launch and the microcontroller screen were also checked.
- **Acceptance still open:** direct Android phone-to-board USB OTG handshake. The current app flow is manual Refresh/Connect plus Android USB permission; automatic `USB_DEVICE_ATTACHED` launch is not implemented.
- The application remains `2.0.0-alpha.1`. These engineering checks do not make it a production release or establish independent GNSS accuracy / scientific qualification.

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
