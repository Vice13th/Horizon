# Reproducible session export and GNSS correlation

- **Application version:** 2.0.0-alpha.2 (versionCode 3)
- **Evidence date:** 2026-12-06
- **Scope:** persisted-session export and derived GNSS evidence only. This document is not a GNSS accuracy certificate, acquisition-loss remedy, or production-release qualification.

## 1. Executive summary

The session exporter now processes persisted observations in ordered keyset pages and moves the GNSS correlation working set into a private, per-export SQLite database. It no longer constructs a session-sized GNSS correlation input list or a complete in-memory `GnssDomainSnapshot` before serialization.

The exporter streams the derived GNSS snapshot, satellite evidence CSV, antenna evidence JSON, primary observation/event JSON and CSV, and the remaining archive members. It then verifies counts, hashes, SQLite readback and ZIP contents before publishing the archive.

The correctness claim is deliberately narrow:

> For the two preserved device sessions tested, the new exporter reproduced the prior in-memory GNSS snapshot exactly and preserved the persisted Room evidence in the exported archive.

This does **not** prove that every Android callback reached Room, that the receiver produced complete measurements, or that any position estimate is physically accurate.

## 2. Data path and ownership

~~~mermaid
flowchart TD
    ROOM[Room observations — read only] --> PAGE[Ordered keyset reads — 256 rows]
    PAGE --> AUDIT[Incremental integrity / count audit]
    PAGE --> SPOOL[Private per-export SQLite spool]
    SPOOL --> CORR[Indexed time/key correlation]
    CORR --> PAGEOUT[Keyset pages — 256 rows]
    PAGEOUT --> SERIAL[Streaming JSON / CSV writers]
    ROOM --> PRIMARY[Streaming observation and event writers]
    SERIAL --> STAGE[Private staged archive members]
    PRIMARY --> STAGE
    STAGE --> VERIFY[Readback, counts, hashes, SQLite and ZIP checks]
    VERIFY --> PUBLISH[Atomic destination replacement where supported]
~~~

Ownership and isolation rules:

- The source of truth is the completed or crash-closed session persisted in Room.
- Room is read-only during export. The scratch database is a separate ordinary named SQLite file under the export's private cache directory; it is not a Room database and is not a SQL TEMP database.
- Each export owns its spool, one single-thread executor/dispatcher, staging directory and cleanup lifecycle.
- The spool is closed and deleted during the export cleanup path. Successful target-device runs left no spool directory behind.
- The archive is staged and verified before the destination is replaced. Where the filesystem does not support an atomic move, the implementation uses the safest same-directory replacement available; that fallback is not an atomicity guarantee.

## 3. Correlation semantics

Input observation types are `GNSS_STATUS`, `GNSS_RAW_MEASUREMENT`, `GNSS_NAVIGATION_MESSAGE` and `GNSS_ANTENNA_INFO`.

The spool preserves the semantic contract of `GnssCorrelationEngine`, which remains the in-memory reference implementation:

1. **Status-to-raw matching:** candidates share constellation and SVID and lie within the configured status window (default 2,000,000,000 ns). Ranking is frequency compatibility penalty first, absolute monotonic-time distance second, and stable source ordinal third.
2. **Navigation association:** navigation records are selected by SVID and the configured navigation time window (default 5,000,000,000 ns). Because the persisted Android navigation payload does not itself establish constellation identity, association is marked ambiguous unless surrounding status evidence supports one unambiguous constellation.
3. **Status-only evidence:** the latest status record for a satellite is retained when no recent raw measurement exists. It is not relabeled as a raw measurement.
4. **Latest evidence:** latest-per-satellite selection ranks event time and then sequence; exact comparator ties preserve the first source item.
5. **Null and malformed inputs:** missing timestamps remain missing; null is not rewritten as zero or as ingestion time. Parsing retains the reference engine's malformed-payload behavior.
6. **Ordering and statistics:** stable evidence ordering, history, latest-per-satellite output, constellation summaries, frequency statistics and antenna evidence are streamed from indexed spool tables.

The exporter does not reinterpret wall-clock UTC, source monotonic time, ingestion monotonic time and per-session sequence as interchangeable values. Sequence is the persisted ordering identity; event monotonic time is used for correlation.

## 4. Bounded working-set design

The implementation uses the following controls:

- Room ingestion pages contain at most 256 observations.
- Spool reads use SQL `LIMIT 256` and stable keyset continuation keys; cursors are closed after each page.
- A dedicated single-thread dispatcher serializes spool access.
- Inserts are grouped in SQLite transactions.
- Status, raw, navigation, evidence, latest-evidence, antenna, frequency and summary access paths have explicit indexes.
- Startup diagnostics run `EXPLAIN QUERY PLAN` against 14 named hot-query shapes and reject a plan that reports `USE TEMP B-TREE`.
- Long loops check coroutine cancellation; SQLite reads receive an Android `CancellationSignal` tied to the export job.
- JSON and CSV output is written incrementally. Archive readback extracts entries to disk rather than retaining whole entry payloads in heap.
- The only retained pathological-input guard is 2,000 satellites in an individual status row. Session-wide row-count, payload-character and aggregate status-satellite cutoffs were removed; the exporter does not silently truncate persisted evidence.

### What “bounded” means here

The main session-sized source lists and derived snapshot collections have been moved out of the application heap. The dominant data path is page-oriented rather than materializing all rows at once.

This is **not** a formal constant-memory or adversarial worst-case guarantee. A single raw observation can still have a local set of navigation candidates within its match window; Android's SQLite cursor window, native allocations, page cache, filesystem cache and archive writers also consume memory. The observed target-device samples below are empirical checkpoints, not a proof of a universal upper bound.

## 5. Archive contract and verification

The archive contains:

- `dataset_manifest.json`
- `observations.json` and `observations.csv`
- `session_events.json` and `session_events.csv`
- `session_log.txt`
- `integrity_audit.json`
- `capabilities.json` and `permissions.json`
- `gnss_domain_snapshot.json`
- `satellite_evidence.csv`
- `gnss_antenna_evidence.json`
- `checksums.sha256`
- `horizon_session.sqlite`

The readback verifier checks the expected archive members, member checksums, manifest/session identity, JSON/CSV/SQLite observation counts, session diagnostics consistency and required non-empty outputs. The exported SQLite database is opened read-only for verification.

The archive is not accepted merely because a ZIP file exists. It must pass CRC checks, member hashes, SQLite `PRAGMA integrity_check`, and the observation count/sequence-range checks.

## 6. Target-device evidence

- **Device used:** Samsung Galaxy A07 4G (SM-A075F), Android 16 / API 36.
- **SQLite runtime:** 3.44.5.
- **Source database:** 396,460,032 bytes before and after the tested exports; its SHA-256 remained identical to the preserved pre-export baseline.

| Measurement | Session A | Session B |
|---|---:|---:|
| Persisted observations | 84,970 | 145,550 |
| GNSS correlation source rows | 39,257 | 67,876 |
| Raw payload characters | 42,879,188 | 75,352,854 |
| Spool database bytes | 19,734,528 | 34,910,208 |
| ZIP bytes | 21,487,880 | 37,198,227 |
| Spool completion time | 112.189 s | 187.758 s |
| Sampled process PSS | ~135,667 KB | ~119,080 KB |
| Sampled Java heap used | ~12.4 MB | ~17.1 MB of 256 MB |

For Session B, 75,352,854 payload characters correspond to 71.8621 MiB only as a character-count conversion using 1,048,576 units; this is not a measured UTF-8 byte count. The 34,910,208-byte spool database is 33.293 MiB, and the 37,198,227-byte ZIP is 35.475 MiB.

These are two observations on one handset and two preserved sessions. PSS and heap are sampled checkpoints, not continuous peak measurements. They must not be extrapolated into a universal device budget or throughput guarantee.

## 7. Semantic parity and integrity results

Both tested baseline/spool archive pairs passed ZIP CRC validation and all 13 member SHA-256 checks.

For both sessions:

- The full `gnss_domain_snapshot.json` was exactly equal to the prior in-memory-reference output.
- `satellite_evidence.csv`, `observations.csv`, `session_events.csv` and `session_events.json` were byte-for-byte identical.
- Antenna evidence JSON was semantically identical.
- The exported SQLite database returned `PRAGMA integrity_check = ok`.
- Observation counts matched exactly, with contiguous sequence ranges `1..84,970` and `1..145,550`.
- The source Room database size and SHA-256 were unchanged.

For the larger session, the persisted evidence audit also reported non-decreasing ingestion timestamps and 69,078 source-timestamp regressions under the then-current global previous-value comparison. These are different time axes: source event-time regressions do not imply that persisted sequence order or ingestion-time order regressed. The historical count predates domain-partitioned comparisons and must not be compared directly with current audit results.

## 8. Acquisition completeness is a separate contract

The exporter can preserve only observations that reached Room. Android delivers GNSS measurements through callback events; callback delivery, queue acceptance and durable persistence are separate stages. The Android platform API describes the measurement callback and event-associated clock/measurement data, but it does not guarantee that this application's downstream queue accepts every callback.

In one finalized device session, the persisted GNSS delivery diagnostics reported:

| Callback stream | Attempted | Accepted | Rejected before Room | Rejection rate |
|---|---:|---:|---:|---:|
| Raw measurements | 87,015 | 61,364 | 25,651 | 29.48% |
| Navigation messages | 8,556 | 4,769 | 3,787 | 44.26% |
| Status callbacks | 2,259 | 1,743 | 516 | 22.84% |
| **Total** | **97,830** | **67,876** | **29,954** | **30.62%** |

The per-stream and total counters satisfy the conservation identity:

`attempted = accepted + rejected`

The accepted count (67,876) matches the correlation source rows in that session. Antenna callbacks were zero in this capture.

**Interpretation:** the 30.62% rejected callback rate is an upstream collection/backpressure loss, not an export-spool loss. The exporter cannot reconstruct rejected callbacks. A separate acquisition task must investigate callback/channel pressure, thread constraints and persistence policy; it must not be hidden by describing the exported archive as a complete receiver capture.

## 9. Automated checks and verification limits

The completed TSK-039 implementation gate recorded:

- App JVM tests: 724 total, 0 failures, 0 errors, 3 skipped.
- OrbitCore bridge tests: 13 total, 0 failures, 0 errors.
- Propagation-contract Gradle task completed with no source tests (`NO-SOURCE`); it is not counted as a passing test suite.
- Debug APK assembly: successful.
- Repository quality script: pass.
- Android lint: 57 findings (53 warnings, 4 hints, 0 errors). Ten findings were in changed export files; see the local execution receipt for classification.
- No Android instrumentation/connected-device test suite was run.
- No deliberate mid-export cancellation, injected I/O failure, injected SQLite failure or disk-full fault was executed on the target device. Success cleanup was observed; failure/cancellation cleanup paths were reviewed but not fault-injection verified.
- A JVM `StreamingJsonArrayWriterTest` injects an `IOException` while the source sequence is being serialized, verifies the same failure propagates, and confirms the partial JSON array fails readback validation. This is a writer-level failure check; it does not verify end-to-end export cleanup, cancellation, SQLite failure or disk-full behavior.
- No release build or production signing was performed.

The 2026-12-06 public alpha.2 candidate reran all four JVM suites: 756 tests, 0 failures, 0 errors and 3 skipped (app 724, OrbitCore bridge 13, Neural Lab 15, Neural Lab contracts 4). The propagation-contract task was NO-SOURCE. Debug APK assembly and Android lint completed successfully; lint reported 57 findings (53 warnings, 4 hints, 0 errors), including 10 advisory findings in changed export files. Post-staging repository quality passed across 476 tracked files and 40 active Markdown files, with zero failures/warnings; `git diff --cached --check` also passed.

### Separate live acquisition receipt (2026-12-13)

A fresh 82-second foreground session on Samsung SM-A075F / Android 17 exported 5,289 persisted observations. The device archive passed ZIP CRC, all 13 member hashes, SQLite integrity/foreign-key checks, and manifest-to-database count/sequence reconciliation. Its GNSS callback-to-persistence totals were exact for raw measurement, clock, status, and navigation-message rows. This demonstrates that one completed session's persisted archive can be verified; it does not amend the two-session semantic parity measurements above or demonstrate general acquisition completeness.

That live capture also records 12,936 channel-full rejections among 16,378 attempted sensor rows, and 1,763 source-timestamp regressions from the legacy global comparison while ingestion timestamps remained nondecreasing. See [Live GNSS device verification](verification/LIVE_GNSS_CAPTURE_2026-12-13.md) for per-type counts, interpretation, hashes and privacy limits. The raw location-bearing ZIP is not in this repository.

## 10. Scientific interpretation and non-claims

This export work improves preservation, scalability and auditability of **persisted** evidence. It does not:

- prove lossless Android callback acquisition;
- decode broadcast navigation messages into a complete ephemeris;
- establish a complete raw-GNSS-to-satellite-state-to-PVT pipeline;
- establish independent position truth, accuracy, integrity or protection levels;
- calibrate receiver timestamps, signal quality or multipath indicators;
- establish a universal memory/time/disk bound for arbitrary sessions.

Any scientific result derived from an exported archive must disclose the source device, Android/API version, session acquisition conditions, callback delivery diagnostics, time-domain semantics, filtering/abstention rules and independent reference data.

## 11. Reproduction

From the repository root, with JDK 17 and Android SDK 36:

~~~powershell
.\gradlew.bat :app:testPrimaryDebugUnitTest :propagation-contract:test :orbitcore-bridge:testDebugUnitTest :neural-lab-contracts:test :neural-lab:testDebugUnitTest --rerun-tasks --no-daemon --max-workers=1 --no-parallel --console=plain
.\gradlew.bat :app:assemblePrimaryDebug --no-daemon --max-workers=1 --no-parallel --console=plain
.\tools\CHECK_REPOSITORY_QUALITY.ps1
git diff --check
~~~

A successful JVM run does not exercise Android's real SQLite engine. Target-device archive parity and SQLite integrity are separate evidence and must be repeated when the exporter or its storage/query behavior changes.

## 12. Primary technical references

- [Android SQLite performance best practices](https://developer.android.com/topic/performance/sqlite-performance-best-practices) — bounded SQL result sets, narrow projections, indexes, transactions and query-plan inspection.
- [Android SQLiteDatabase API](https://developer.android.com/reference/android/database/sqlite/SQLiteDatabase) — parameterized `rawQuery`, cursor and `CancellationSignal` contract.
- [SQLite query planner](https://www.sqlite.org/queryplanner.html) — multi-column index behavior for filtering and ordering.
- [SQLite EXPLAIN QUERY PLAN](https://www.sqlite.org/eqp.html) — identifying temporary B-tree sorts and index-backed query plans.
- [Kotlin coroutine cancellation](https://kotlinlang.org/docs/cancellation-and-timeouts.html) — cooperative cancellation and explicit cancellation checks.
- [Android raw GNSS measurements](https://developer.android.com/develop/sensors-and-location/sensors/gnss) — platform callback-based measurement acquisition and device-dependent field support.
- [GnssMeasurementsEvent.Callback](https://developer.android.com/reference/android/location/GnssMeasurementsEvent.Callback) — Android measurement callback API contract.
