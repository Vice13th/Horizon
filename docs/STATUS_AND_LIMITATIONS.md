# Capability status and limitations

**Status snapshot:** public source version `2.0.0-alpha.2` (versionCode 3), reviewed 2026-12-13. Export implementation and evidence: [Bounded export pipeline](EXPORT_PIPELINE.md). A fresh target-device acquisition/persistence check is recorded in [Live GNSS device verification](verification/LIVE_GNSS_CAPTURE_2026-12-13.md).

| Capability | Status in this source | What is actually supported | What must not be claimed |
|---|---|---|---|
| Android observation app | Implemented | Kotlin/Compose UI, session lifecycle, acquisition sources, Room persistence, export | Universal sensor/radio availability |
| Raw GNSS capture | Implemented, device-dependent | Android measurement/status/navigation callbacks and clock context | Complete navigation decoding or independent PVT |
| GNSS callback delivery | Instrumented, verified on device | Per-stream attempted/accepted/rejected counters and archive conservation checks; 1,468/1,468 raw measurement rows reconciled in the 2026-12-13 short capture | Lossless callback acquisition; prior device evidence rejected 30.62% of GNSS callbacks, and the new capture does not establish a generally lossless rate |
| GNSS session export | Implemented; target-device parity verified | 256-row keyset reads, private SQLite spool, streamed JSON/CSV and verified archive for two preserved sessions | Recovery of pre-Room rejected callbacks, formal worst-case memory bound or complete raw-to-PVT truth |
| GPS L1 C/A pseudorange | Implemented diagnostic path | Exact event-key clock/measurement join, timing checks, reason-coded abstention, optional Full ISB | Multi-constellation range processing or complete uncertainty |
| GNSS signal-quality indicators | Implemented, diagnostic only | C/N0 baseline shifts, AGC indicators, ADR/range-rate consistency, and receiver-clock continuity | Calibrated anomaly probability, causal multipath/NLOS diagnosis, or authenticated spoofing/jamming detection |
| GNSS Health and assistant log | Implemented, diagnostic only | Current-window signal/clock candidate indicators, freshness/tracking rows, finalized GNSS delivery counters, and read-only local rule explanations | New independent detector, cloud/model inference, probability, or integrity verdict |
| Sky dome interaction | Implemented, presentation only | Fixed normal 1x auto-rotation, touch drag, reduced-motion stop; controls removed from inside the dome | Any change to observation bearings, event times, or analysis from camera animation; live orientation is unavailable on devices without the required sensor |
| Session deletion | Implemented for closed sessions | Transactional deletion of COMPLETED/CRASH_CLOSED session and child observation/pending rows; active-session deletion is rejected | Recovery of deleted data or deletion of active sessions |
| SPP/WLS | Implemented, isolated numerical core | Four-state single-epoch WLS from supplied ranges and satellite ECEF; QR/SVD checks; synthetic tests | Live GNSS position, DOP/covariance, integrity or ground-truth accuracy |
| Fusion | Implemented diagnostics | Time-based associations, source freshness, robust MAD deviation candidates, temporal exclusion counters and snapshot feature coverage/freshness telemetry | ESKF, factor graph, shared physical state or causal fault diagnosis |
| Sensor callback delivery | Instrumented, lossy on 2026-12-13 device run | Accepted sensor rows reconcile to Room; finalized diagnostics identify channel-full loss | Complete sensor coverage; this run rejected 78.98% of sensor rows before persistence |
| Orbit catalog and prediction | Implemented, gated by data/identity/backend | Explicit catalog ingestion, SGP4/SDP4 bridge, observer-relative geometry | Measured satellite range or guaranteed propagation accuracy for all inputs |
| Neural Lab | Implemented intake feature | Bounded local GNSSLogger CSV parser and aggregate summary | Neural training/inference, NLOS classification or PVT correction |
| GNSS ML policy seam | Implemented, no runtime backend | OFF/SHADOW/guardrail logic and model identity contract | Shipped model, active inference or calibrated confidence |
| Private autoencoder research | Research-only, not in repo | Private offline feature-reconstruction experiment exists in local research records | Public model release, NLOS detection, positioning gain or Android deployment |
| Android USB Host / ESP32 serial | Source implementation present | CP210x transport, protocol codec/controller and firmware | Physical OTG acceptance without device-level RX/TX test |
| ESP32 firmware | Source and compile evidence | HELLO/CAPABILITIES, PING/PONG, HEARTBEAT, ERROR; command rejection | General-purpose peripheral control |
| ESP32 host protocol tests | Verified in Debug and Release | CMake build and CTest 1/1 in both configurations; eight codec/stream/sequence test groups with always-on checks | Does not establish firmware hardware behavior |
| ESP32 Wi-Fi SoftAP | Optional build-time behavior | Starts only with a valid local password in `secrets.h` | Always-on AP or tested RF behavior |
| Arduino Uno bridge | Separate firmware target | Independent sketch source | Same protocol/feature set as ESP32 unless separately verified |
| Production release | Not established | Debug APK build evidence | Production signing, store readiness or release qualification |

## Important numerical limits

- GPS pseudorange derivation supports GPS L1 C/A only.
- SPP/WLS requires one consistent constellation/time system and four unknowns. Mixed constellations are rejected because there are no inter-system clock-bias states.
- The WLS solver does not emit a covariance matrix or DOP.
- Fusion's 500 ms association tolerance, source freshness windows and 3.5 MAD-scaled threshold are configurable diagnostics, not calibrated physical limits.
- Orbit identity mapping is not guessed; without a valid identity table, records can remain unmatched.
- Neural reconstruction residual is not an anomaly probability or positioning error.

## Acceptance gates still open

1. Complete and independently validate the raw-GNSS → ephemeris → satellite state → correction → SPP/PVT pipeline.
2. Replay against independent truth with documented device/route splits and full error/availability metrics.
3. Qualify USB OTG end-to-end on each target phone/board combination.
4. Physical ESP32 protocol acceptance remains open; host codec tests pass in CMake Debug and Release but do not validate UART, timing or board behavior.
5. Complete neural dataset licensing/provenance, label quality, grouped splits, calibration, OOD and cross-device evaluation before model distribution or deployment.
6. Investigate upstream GNSS callback/channel backpressure; the measured 30.62% rejection rate occurs before Room and is not repaired by export.
7. Run Android instrumentation and deliberate cancellation/I/O/SQLite/disk-full fault injection for the export path.
8. Complete release signing, migration, privacy/security and supported-Android-version acceptance.
9. Investigate sensor callback/channel saturation and cross-stream event-time regressions; repeat device testing before relying on sensor-fusion completeness.
10. Resolve the observed `CREATE SESSION` button-label clipping on the tested SM-A075F screen and verify accessible layouts at supported font/display scales.

See [Numerical pipelines](computation/NUMERICAL_PIPELINES.md), [Neural Lab](neural-lab/README.md), [Bounded export pipeline](EXPORT_PIPELINE.md), [GNSS signal quality and anomaly detection](research/GNSS_SIGNAL_QUALITY_AND_ANOMALY_DETECTION.md) and [Build and validation](BUILD_AND_VALIDATION.md).

## USB attach and automatic launch boundary

The Android manifest declares USB Host as optional but the app currently exposes only the normal MAIN/LAUNCHER activity. There is no USB_DEVICE_ATTACHED intent filter or device-filter metadata. Plugging in the ESP32/CP210x board therefore does not auto-launch Horizon in this source snapshot. The user must open the app, scan for the supported VID/PID, grant Android USB permission and connect. See [State machines and protocols](STATE_MACHINES.md).
