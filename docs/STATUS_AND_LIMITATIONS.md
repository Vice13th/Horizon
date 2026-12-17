# Capability status and limitations

**Status snapshot:** public source version `2.0.0-alpha.2` (versionCode 3), reviewed 2026-12-17 at issue branch HEAD `76ec7983ebd203ca47838040f36be046043f5c51` (reliability fix introduced at `2a4b0570f10b6548ac4fd1658b04c765f08298f8`). Export implementation and evidence: [Bounded export pipeline](EXPORT_PIPELINE.md). Device verification receipts: [Live GNSS device verification](verification/LIVE_GNSS_CAPTURE_2026-12-13.md), [historical live application audit](verification/LIVE_APP_AUDIT_2026-12-17.md), and [session reliability fix verification](verification/SESSION_RELIABILITY_FIX_2026-12-17.md).

| Capability | Status in this source | What is actually supported | What must not be claimed |
|---|---|---|---|
| Android observation app | Implemented | Kotlin/Compose UI, session lifecycle, acquisition sources, Room persistence, export | Universal sensor/radio availability |
| Session start/stop and panel refresh resilience | Implemented; focused tests pass, manual post-fix session unverified | STOP during startup, defer START during successful shutdown, bounded per-type panel snapshots, same-session empty-refresh retention | Proof that the reported long-session clearing or rapid start/stop/restart issue is resolved on-device |
| Raw GNSS capture | Implemented, device-dependent | Android measurement/status/navigation callbacks and clock context | Complete navigation decoding or independent PVT |
| GNSS callback delivery | Instrumented; device loss observed | Per-stream attempted/accepted/rejected counters; 2026-12-13 persisted 1,468/1,468 raw rows for its counted callback path, while the 2026-12-17 run rejected 1,574/3,522 raw measurement rows (44.69%) and 111/331 status rows (33.53%) | Lossless callback acquisition or complete GNSS evidence; accepted-to-persistence reconciliation does not recover pre-enqueue rejections |
| GNSS session export | Implemented; target-device parity verified | 256-row keyset reads, private SQLite spool, streamed JSON/CSV and verified archive for two preserved sessions | Recovery of pre-Room rejected callbacks, formal worst-case memory bound or complete raw-to-PVT truth |
| GPS L1 C/A pseudorange | Implemented diagnostic path | Exact event-key clock/measurement join, timing checks, reason-coded abstention, optional Full ISB | Multi-constellation range processing or complete uncertainty |
| GNSS signal-quality indicators | Implemented, diagnostic only | C/N0 baseline shifts, AGC indicators, ADR/range-rate consistency, and receiver-clock continuity | Calibrated anomaly probability, causal multipath/NLOS diagnosis, or authenticated spoofing/jamming detection |
| GNSS Health and assistant log | Implemented, diagnostic only | Current-window signal/clock candidate indicators, human-readable constellation names, freshness/tracking rows, finalized GNSS delivery counters, and read-only local rule explanations | New independent detector, cloud/model inference, probability, or integrity verdict |
| Sky dome interaction | Implemented, presentation only | Fixed normal 1x auto-rotation, touch drag, reduced-motion stop; controls removed from inside the dome | Any change to observation bearings, event times, or analysis from camera animation; live orientation is unavailable on devices without the required sensor |
| Session deletion | Implemented for closed sessions | Transactional deletion of COMPLETED/CRASH_CLOSED session and child observation/pending rows; active-session deletion is rejected | Recovery of deleted data or deletion of active sessions |
| SPP/WLS | Implemented, isolated numerical core | Four-state single-epoch WLS from supplied ranges and satellite ECEF; QR/SVD checks; synthetic tests | Live GNSS position, DOP/covariance, integrity or ground-truth accuracy |
| Fusion | Implemented diagnostics | Time-based associations, source freshness, robust MAD deviation candidates, temporal exclusion counters and snapshot feature coverage/freshness telemetry | ESKF, factor graph, shared physical state or causal fault diagnosis |
| Sensor callback delivery | Instrumented; bounded-batch persistence implemented, device re-verification pending | Accepted sensor rows reconcile to Room; sensor collection batches at most 16 observations/50 ms and Room drains ordered batches of at most 128 rows | Complete sensor coverage or proof the 2026-12-13 78.98% channel-full loss has been reduced; repeat device capture required |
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

- The live UI and section reports use a bounded latest window of up to 512 rows **per persisted observation type**. The aggregate UI window can exceed 512 rows and is not a full-session analysis. This prevents high-rate rows from evicting every older low-rate type, but does not guarantee that each panel has fresh or continuous evidence.
- An empty refresh for an already-populated session retains that session's last committed UI snapshot and logs the anomaly; this is presentation resilience, not recovery of missing persisted observations.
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
9. Re-measure sensor callback/channel saturation after bounded batching and investigate cross-stream event-time regressions; repeat device testing before relying on sensor-fusion completeness. The available post-change gate covers unit and Room behavior only; it is not a new acquisition measurement.
10. The Overview session controls now avoid the three-action inline layout below 440 dp or above 1.35 font scale, addressing the previously observed `CREATE SESSION` clipping configuration. Verify the rendered layout on SM-A075F and at supported display/font scales; this source-level layout policy has not been visually re-verified on the locked handset.
11. The asynchronous start/stop race and global cross-type UI-window eviction have passing focused JVM tests and 5 passing Room instrumentation tests (owner-reported). Repeat a >1-minute device session and rapid start/stop/restart on SM-A075F to determine whether the reported UI clearing remains and verify actual service/session lifecycle transitions; the attempted post-fix run was blocked by ADB disconnection.

See [Numerical pipelines](computation/NUMERICAL_PIPELINES.md), [Neural Lab](neural-lab/README.md), [Bounded export pipeline](EXPORT_PIPELINE.md), [GNSS signal quality and anomaly detection](research/GNSS_SIGNAL_QUALITY_AND_ANOMALY_DETECTION.md) and [Build and validation](BUILD_AND_VALIDATION.md).

## USB attach and automatic launch boundary

The Android manifest declares USB Host as optional but the app currently exposes only the normal MAIN/LAUNCHER activity. There is no USB_DEVICE_ATTACHED intent filter or device-filter metadata. Plugging in the ESP32/CP210x board therefore does not auto-launch Horizon in this source snapshot. The user must open the app, scan for the supported VID/PID, grant Android USB permission and connect. See [State machines and protocols](STATE_MACHINES.md).
