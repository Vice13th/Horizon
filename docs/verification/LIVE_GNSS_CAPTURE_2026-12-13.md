# Live GNSS acquisition verification — 2026-12-13

## Scope and evidence class

This is a target-device acquisition, persistence, and archive-integrity check for the development APK. It records Android-delivered GNSS observations and their persisted provenance. It is **not** a positioning-accuracy, integrity, calibration, or RF-environment acceptance report.

The measurements below are summarized from the completed session's `dataset_manifest.json`, `integrity_audit.json`, finalized session metadata, and embedded `horizon_session.sqlite`. The session archive contains location and raw sensor/GNSS data and is intentionally not committed to this repository. A sanitized machine-readable summary is in [`artifacts/live-gnss-capture-2026-12-13.json`](../../artifacts/live-gnss-capture-2026-12-13.json).

## Device and build

| Item | Verified value |
|---|---|
| Device | Samsung SM-A075F |
| Android | 17 / API 37 |
| Package | `horizon.observatory.v2.debug` |
| Version | `2.0.0-alpha.2` / versionCode 3 |
| APK SHA-256 | `3d42d462bb0a2acd80eb24f9f81b173847d017a8c900f5a7abf8d172588b0aae` |
| Installed APK parity | On-device base APK SHA-256 equaled the built APK SHA-256 |
| Permission and provider preconditions | Fine/coarse location and notifications granted; Android Location enabled |
| Capture interval | 2026-12-13 22:12:37–22:13:59 device local time (+03:30), 82 seconds |
| Session state | Explicitly stopped; persisted as `COMPLETED`; service GNSS registrations removed |

The app's Android receiver fixes are recorded observations. They are not independent reference truth.

## Persisted evidence and integrity checks

| Check | Result |
|---|---|
| Total observations | 5,289 |
| Sequence range | 1–5,289, contiguous |
| Ingestion timestamps | Present for all 5,289; nondecreasing |
| Export manifest and independent audit | Observation count and sequence range agree; `integrityClean=true` |
| Exported SQLite | `PRAGMA integrity_check` returned `ok`; foreign-key check returned no violations |
| ZIP | CRC check passed |
| Member hashes | All 13 entries in `checksums.sha256` matched |
| Archive SHA-256 | `dfb185f6c07646bd5b152bcaed9e859194bd3bfe415dd47043fdb021b993578f` |
| GNSS delivery | Finalized; counts complete; invariants hold |
| App crash/ANR log check | No matching fatal-exception or ANR lines in the inspected logcat window |

Per-type GNSS callback-to-persistence reconciliation was exact:

| Evidence type | Callback attempts | Accepted | Rejected before persistence | Persisted |
|---|---:|---:|---:|---:|
| Raw measurements | 1,468 | 1,468 | 0 | 1,468 |
| Clock rows | 81 | 81 | 0 | 81 |
| Status rows | 81 | 81 | 0 | 81 |
| Navigation-message rows | 101 | 101 | 0 | 101 |
| Android receiver-fix rows | Not in the raw GNSS callback counters | N/A | N/A | 76 |

The raw-measurement rows contained Android constellation codes 1 (GPS, 348 rows), 3 (GLONASS, 236), 5 (BeiDou, 648), and 6 (Galileo, 236). This is observed measurement coverage, not proof that each constellation's navigation message was decoded. The 101 navigation-message rows are captured raw messages; this run did not verify ephemeris decoding or satellite-state computation.

For the 1,468 raw measurement rows, observed C/N0 ranged from 6.40 to 38.59 dB-Hz, with median 18.99 dB-Hz. These are descriptive statistics for one short device/session window, not calibrated signal quality, anomaly probability, or a multipath/NLOS verdict. The on-screen diagnostic said no deviation was flagged and explicitly stated that integrity was not established.

## Observed capture loss and timing caveats

The finalized sensor diagnostics record substantial upstream queue saturation:

| Sensor rows | Attempted | Accepted/persisted | Rejected as channel full | Rejected fraction |
|---|---:|---:|---:|---:|
| Accelerometer | 15,973 | 3,377 | 12,596 | 78.86% |
| Light | 402 | 63 | 339 | 84.33% |
| Step | 2 | 1 | 1 | 50.00% |
| **Total** | **16,378** | **3,442** | **12,936** | **78.98%** |

Accepted sensor rows were conserved to persistence, but the rejected rows are absent and cannot be recovered from this archive. Sensor-based analyses from this capture must disclose the loss and must not treat it as complete sensor evidence.

The session audit counted 1,763 source-timestamp regressions using the then-current global previous-value comparison while all ingestion timestamps remained nondecreasing. A per-observation-type monotonic-time check found no regressions within individual types. Cross-stream regressions can arise from interleaved or delayed/batched source events; this short run does not determine the cause and does not establish a hardware clock reset. The audit's `integrityClean=true` concerns its sequence/ingestion integrity criteria and must not be read as global source-time monotonicity. Horizon now compares source timestamps within each known timestamp domain and excludes `UNKNOWN` values from that diagnostic; this historical count has not been recalculated and is not directly comparable to the updated metric.

The device reported no rotation-vector sensor. The sky view remained north-up; live orientation was unavailable on this handset. An earlier overview screenshot on this device also showed the `CREATE SESSION` text clipped within its button; that UI layout issue remains unverified for other screen sizes and is not a GNSS data issue.

## Scientific interpretation and limitations

**Established by this run:** the device delivered the listed callback evidence; Horizon persisted the listed rows; GNSS raw/clock/status/navigation delivery counts reconciled exactly; the sensor source recorded the queue rejections; the completed-session archive passed its stated hash, ZIP, SQLite, count, sequence, and timestamp checks.

**Not established by this run:** surveyed position error, independent PVT accuracy, calibrated uncertainty, protection levels or integrity risk; spoofing/jamming detection; causal multipath/NLOS classification; complete multi-constellation pseudorange or navigation decoding; lossless sensor collection; or phone-to-ESP32 physical acceptance. Android-reported `used in fix` flags and receiver fixes are not independent validation.

The archive SHA-256 identifies the private archive but does not establish its scientific validity. Preserve the archive only in the authorized device/user location. Do not copy raw location-bearing exports into source control, public issue comments, or public build artifacts.

## Reproduction and follow-up

The device flow used the visible app: check permission and Location state, create a short foreground session from Overview, inspect GNSS Health, explicitly STOP, wait for `COMPLETED`, then export the selected session and verify its ZIP. Keep Location Continuity off for a bounded capture.

Before using sensor fusion from this phone, investigate the sensor callback/channel pressure and repeat a controlled capture. For source timestamps, compare same-stream ordering, event-time batching, and ingress-time order before attributing cross-stream regressions to clock behavior. Any future positioning accuracy claim requires independent surveyed truth and a separately validated raw-measurement/ephemeris/PVT chain.

See [Build and validation](../BUILD_AND_VALIDATION.md), [Bounded export pipeline](../EXPORT_PIPELINE.md), [Capability status and limitations](../STATUS_AND_LIMITATIONS.md), and [GNSS signal quality research](../research/GNSS_SIGNAL_QUALITY_AND_ANOMALY_DETECTION.md).
