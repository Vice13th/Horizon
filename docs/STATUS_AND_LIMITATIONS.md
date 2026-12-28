# Capability status and limitations

**Status snapshot:** public source version `2.0.0-alpha.2` (versionCode 3); this capability matrix was updated 2026-12-28 for the GNSS decoder, sky observability and emergency continuity changes. Export baseline evidence remains dated 2026-12-06: [Bounded export pipeline](EXPORT_PIPELINE.md). Feature contracts: [GNSS navigation-message decoder reference](architecture/GNSS_NAVIGATION_MESSAGE_DECODER_REFERENCE.md) and [GNSS decoder and emergency continuity](architecture/GNSS_NAVIGATION_DECODER_AND_EMERGENCY_CONTINUITY.md).

| Capability | Status in this source | What is actually supported | What must not be claimed |
|---|---|---|---|
| Android observation app | Implemented | Kotlin/Compose UI, session lifecycle, acquisition sources, Room persistence, export | Universal sensor/radio availability |
| Raw GNSS capture | Implemented, device-dependent | Android measurement/status/navigation callbacks and clock context | Complete navigation decoding or independent PVT |
| Navigation-message decoder | Implemented, deliberately partial | Selected headers for GPS L1 C/A, GPS L2/L5 CNAV, QZSS L1 C/A, SBAS L1, GLONASS L1, Galileo I/NAV/F/NAV and legacy NavIC L5 C/A; explicit abstention; receiver parity kept separate from local checks | Complete page/frame decoding, ephemerides, satellite clock/state, health/iono/UTC, official-ICD conformance or any influence on fix/PVT/navigation decisions |
| Broadcast ephemeris / satellite-state decoder | Not implemented as a connected pipeline | No supported navigation type is currently promoted into qualified broadcast ephemeris or satellite clock/ECEF state | Raw callback capture or partial header extraction must not be described as a broadcast ephemeris decoder |
| Portable navigation report | Implemented | Up to 500 retained panel entries exported as Markdown with callback receipt time, metadata, decoded headers, raw hex and explicit coverage notes | Complete callback archive, satellite message epoch, lossless acquisition, or sanitized raw-data sharing |
| [SatScope](SATSCOPE_INTEGRATION.md) | Offline fixture and monitor | Native file replay, per-segment clock, thermal/battery preview and bounded decision history | SDR capture, spacecraft frame decoding, live throughput, thermal stability, RF waterfall or ML inference |
| Sky plot and Signal Spectrum | Implemented presentation | Receiver-observed azimuth/elevation and fix-use state; fullscreen 3D/2D view; descriptive C/N0/elevation ranges and histograms; positive median reported C/N0 by constellation with zero counts separated; separate per-satellite C/N0 spectrum | DOP, covariance, protection level, calibrated RF quality, fix quality or position accuracy |
| Emergency step continuity | Implemented, explicitly gated and relative-only | Service-owned step/heading displacement while emergency continuity is enabled and GNSS is lost; bounded track | Latitude/longitude, location fix, PVT output, calibrated stride/heading, or dead-reckoning accuracy guarantee |
| GNSS callback delivery | Instrumented, loss observed | Per-stream attempted/accepted/rejected counters and archive conservation checks | Lossless callback acquisition; one measured session rejected 30.62% before Room |
| GNSS session export | Implemented; target-device parity verified | 256-row keyset reads, private SQLite spool, streamed JSON/CSV and verified archive for two preserved sessions | Recovery of pre-Room rejected callbacks, formal worst-case memory bound or complete raw-to-PVT truth |
| GPS L1 C/A pseudorange | Implemented diagnostic path | Exact event-key clock/measurement join, timing checks, reason-coded abstention, optional Full ISB | Multi-constellation range processing or complete uncertainty |
| SPP/WLS | Implemented, isolated numerical core | Four-state single-epoch WLS from supplied ranges and satellite ECEF; QR/SVD checks; synthetic tests | Live GNSS position, DOP/covariance, integrity or ground-truth accuracy |
| Fusion | Implemented diagnostics | Time-based associations, source freshness, robust MAD deviation candidates | ESKF, factor graph, shared physical state or causal fault diagnosis |
| Orbit catalog and prediction | Implemented, gated by data/identity/backend | Explicit catalog ingestion, SGP4/SDP4 bridge, observer-relative geometry | Measured satellite range or guaranteed propagation accuracy for all inputs |
| Neural Lab | Implemented intake feature | Bounded local GNSSLogger CSV parser and aggregate summary | Neural training/inference, NLOS classification or PVT correction |
| GNSS ML policy seam | Implemented, no runtime backend | OFF/SHADOW/guardrail logic and model identity contract | Shipped model, active inference or calibrated confidence |
| Private autoencoder research | Research-only, not in repo | Private offline feature-reconstruction experiment exists in local research records | Public model release, NLOS detection, positioning gain or Android deployment |
| Android USB Host / ESP32 serial | Source implementation present | CP210x transport, protocol codec/controller and firmware | Physical OTG acceptance without device-level RX/TX test |
| ESP32 firmware | Source and compile evidence | HELLO/CAPABILITIES, PING/PONG, HEARTBEAT, ERROR; command rejection | General-purpose peripheral control |
| ESP32 host protocol tests | Verified in Debug | MSVC build and CTest 1/1; eight codec/stream/sequence test groups | Release-config test harness is not currently valid because NDEBUG disables assert checks |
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
4. The ESP32 host protocol test passes in CMake Debug (MSVC, 8 test groups); if Release-mode testing is required, fix the assert/NDEBUG interaction with the warnings-as-errors policy and verify both configurations.
5. Complete neural dataset licensing/provenance, label quality, grouped splits, calibration, OOD and cross-device evaluation before model distribution or deployment.
6. Investigate upstream GNSS callback/channel backpressure; the measured 30.62% rejection rate occurs before Room and is not repaired by export.
7. Run Android instrumentation and deliberate cancellation/I/O/SQLite/disk-full fault injection for the export path.
8. Complete release signing, migration, privacy/security and supported-Android-version acceptance.

See [GNSS decoder and emergency continuity](architecture/GNSS_NAVIGATION_DECODER_AND_EMERGENCY_CONTINUITY.md), [Numerical pipelines](computation/NUMERICAL_PIPELINES.md), [Neural Lab](neural-lab/README.md), [Bounded export pipeline](EXPORT_PIPELINE.md) and [Build and validation](BUILD_AND_VALIDATION.md).

## USB attach and automatic launch boundary

The Android manifest declares USB Host as optional but the app currently exposes only the normal MAIN/LAUNCHER activity. There is no USB_DEVICE_ATTACHED intent filter or device-filter metadata. Plugging in the ESP32/CP210x board therefore does not auto-launch Horizon in this source snapshot. The user must open the app, scan for the supported VID/PID, grant Android USB permission and connect. See [State machines and protocols](STATE_MACHINES.md).
