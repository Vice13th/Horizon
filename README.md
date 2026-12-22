# Horizon Observatory 2

**Current source version:** `2.0.0-alpha.2` (versionCode `3`; development alpha, not a production release).

Horizon Observatory 2 is an Android-based GNSS, sensor and orbital-observation workbench. It collects time-stamped observations, preserves their provenance, computes bounded diagnostics, displays observed and predicted sky state, and can communicate with an optional ESP32 coprocessor over USB serial.

This repository contains the Android application and Kotlin libraries, the OrbitCore SGP4/SDP4 propagation backend, experimental GNSS numerical components, the Neural Lab CSV intake feature, ESP32/Uno firmware sources, tests and engineering documentation.

> **Implementation boundary:** Horizon is not currently an end-to-end independent GNSS positioning receiver. Raw GNSS capture, GPS L1 C/A pseudorange diagnostics, Galileo I/NAV CED decoding and reference-epoch broadcast state, a separate SPP/WLS solver, event-time Fusion diagnostics and orbital prediction are distinct components. The raw-to-ephemeris-to-satellite-state-to-PVT chain is not complete. The public Neural Lab feature does not run a neural network.

## What the system does

- **Observe:** collect Android GNSS measurements, GNSS status/navigation messages, location fixes, supported sensors and cellular observations. Wi-Fi and BLE scan sources exist, but are not automatically started by ordinary GNSS collection.
- **Preserve:** attach event timestamps, sequence information, evidence/provenance metadata and source identity; persist sessions and observations through Room.
- **Export:** create integrity-checked session archives using 256-row keyset reads, a private per-export SQLite correlation spool and streaming JSON/CSV writers; archive fidelity is verified against persisted Room evidence, not assumed callback completeness.
- **Analyze:** summarize C/N0, AGC, cellular RSRP, sensor magnitude, GNSS-domain relationships, event timing, freshness, sequence gaps and GPS L1 C/A pseudorange derivation outcomes.
- **Inspect:** show bounded, persisted-window summaries for sensor, cellular and timeline observations; unavailable values remain explicit and the panels neither start collection nor make health/integrity claims.
- **Review Fusion evidence:** project one committed Fusion window into a versioned tensor and show separate rule-advisory, model-readiness and possible-error panels. Neural inference remains unavailable and the advisory never changes navigation outputs.
- **Predict:** ingest orbit catalog records on explicit request, propagate supported orbital elements through SGP4/SDP4, and transform satellite state to observer-relative azimuth/elevation/range.
- **Connect:** communicate with the ESP32 coprocessor over Android USB Host and CP210x UART. The current firmware protocol supports discovery/capabilities, ping/pong and health heartbeat; generic peripheral commands are rejected.
- **Explore:** import a user-selected GNSSLogger Raw CSV into Neural Lab and display aggregate validation statistics. This is local, read-only intake—not model training or inference.

## Galileo and GNSS engineering update (2026-12-13)

- Galileo I/NAV nominal pages, CRC-24Q diagnostic verification, typed CED words 1-4, bounded same-session/SVID/IOD assembly and reference-epoch GTRF/ECEF/clock propagation. These are not live satellite positions or authenticated PVT.
- GNSS callback capacity 512, bounded batches up to 16 rows (8 ms collection target), durable Room queue and explicit shutdown accounting. Two A07 live trials preserved 1,142/1,142 GNSS rows; controlled device storage stress preserved 1,600/1,600 raw rows plus 800 competing rows. These are bounded observations, not universal losslessness.
- External comparison: 4,616 historical Galileo RINEX/SP3 states, 24 satellites, 288 epochs; raw position median 0.859 m, p95 1.116 m, max 15.077 m. Reference-point and clock-datum alignment remain open. Android additive TimeOffset contract passed synthetic and 117 public nonzero GPS timing rows; physical sign calibration remains open.
- Isolated diagnostic additions include raw-preserving Android constellation/SVID discovery, navigation callback telemetry, strict single-constellation SPP input validation, Galileo broadcast-derived ECEF-to-ENU geometry, sequence discontinuity findings, and a WLS numerical state with one clock per active constellation. These are not integrated into live PVT/session export and do not qualify mixed-system timing.
- A 47-second A07 / Android 17 acquisition smoke test completed on 2026-12-13: GNSS and cellular acquisition were available, Android reported satellites from four constellations, and the observation session finalized. This is a lifecycle/acquisition check only, not positioning validation.
- See [GNSS engineering and validation](docs/GNSS_EXTERNAL_VALIDATION_CHECKPOINT_2026-12-09.md), [acquisition and satellite-state checkpoint](docs/GALILEO_ECEF_GNSS_ACQUISITION_CHECKPOINT_2026-12-09.md) and [reproduction scripts](scripts/validation/galileo/README.md).
- See the [five-workstream plan](docs/HORIZON_MASTER_PROMPT_EXECUTION_PLAN.md) and [current validation receipt](docs/GNSS_WORKSTREAM_VALIDATION_2026-12-13.md).
- The [current Fusion/Neural Observatory handoff](docs/HANDOFF_FUSION_NEURAL_OBSERVATORY_2026-12-13.md) records the latest bounded topology display: at most 12 temporal edges, with retained, display-omitted and engine-capped counts reported separately. Focused tests cover the display bound without truncating evidence or export input; populated-device presentation remains unverified. See the [validation receipt](docs/GNSS_WORKSTREAM_VALIDATION_2026-12-13.md).
- The [complete engineering handoff](docs/HANDOFF_COMPLETE_2026-12-13.md) consolidates the delivered scope, exact evidence limits, latest artifact receipt, prioritized remaining gates, and next-step checklist.

## Architecture at a glance

~~~mermaid
flowchart TD
    UI[Jetpack Compose UI] --> APP[HorizonContainer / Use cases]
    APP --> ACQ[Android acquisition sources]
    APP --> ANALYSIS[Session analysis]
    APP --> STORE[Room persistence]
    APP --> ORBIT[Orbit catalog + SGP4/SDP4]
    APP --> USB[USB Host / CP210x serial]
    ACQ --> STORE
    STORE --> ANALYSIS
    STORE --> EXPORT[Bounded session export]
    EXPORT --> ARCHIVE[Verified ZIP / SQLite / JSON / CSV]
    ANALYSIS --> VIEWS[Diagnostics and reports]
    ORBIT --> VIEWS
    USB <--> ESP[ESP32 coprocessor]
    CSV[User-selected GNSSLogger CSV] --> NLAB[Neural Lab parser]
    NLAB --> SUMMARY[Aggregate-only import summary]
~~~

The diagrams and detailed boundaries are in [System architecture](docs/architecture/SYSTEM_ARCHITECTURE.md).

## Computations and scientific methods

Horizon contains several different kinds of computation. They must not be conflated:

1. **Observation diagnostics:** descriptive statistics and evidence-aware summaries of captured measurements.
2. **GNSS timing and range diagnostics:** a GPS L1 C/A-only component derives code pseudorange from a matching Android clock/measurement event when all required fields pass strict checks. It reports abstentions instead of manufacturing missing values.
3. **SPP/WLS numerical core:** a separate single-epoch weighted least-squares solver accepts already-derived ranges and satellite ECEF coordinates. It models three position states plus one receiver clock per represented constellation (`3 + K`) and uses QR/SVD stability checks and synthetic tests. It is not connected as a live PVT pipeline; upstream time-scale and signal-bias compatibility remain caller responsibilities.
4. **Fusion:** event-time association and robust deviation screening across observation sources. This is not an ESKF, factor graph or shared physical-state estimator.
5. **Galileo broadcast state:** typed I/NAV ephemeris and reference-epoch position/clock diagnostics; separate from SGP4/SDP4 and not wired into the live WLS solver.
6. **Orbit prediction:** SGP4/SDP4 propagation and observer-relative geometry. Predicted orbital state is kept separate from measured GNSS evidence.

See [Numerical pipelines and equations](docs/computation/NUMERICAL_PIPELINES.md) for formulas, variables, units, thresholds and known gaps.

## Neural networks and Neural Lab

The public app's Neural Lab currently implements **GNSSLogger Raw CSV parsing and aggregate-only summaries**. Its intake is embedded in the Fusion workspace but remains separate from the live Fusion tensor. Fusion exposes a deterministic, evidence-gated rule advisory and separate panels for model readiness and known error sources; this is not neural inference, and no accuracy or numeric error probability is claimed.

The app does not contain model weights, a LiteRT interpreter, an inference backend or a training pipeline.

The repository also contains a fail-closed GNSS ML policy seam (`analysis/ml/GnssMlPolicy`) with model identity, feature-schema hash, uncertainty and correction guardrails. No production model is wired to that seam. The default mode is OFF; SHADOW preserves the legacy value. ACTIVE is a guarded policy branch, not evidence that an active model is shipped.

Separate private research explored feature-reconstruction and candidate GNSS model architectures. Dataset/derived-weight distribution rights remain unresolved, so private datasets, checkpoints, weights and data-derived metrics are intentionally not included here. The public model boundary and the proposed research path are described in [Neural Lab and ML status](docs/neural-lab/README.md).

## Repository layout

| Path | Responsibility |
|---|---|
| `app/` | Android application, UI, acquisition, session analysis, persistence, export and tests |
| `orbitcore-v2/` | SGP4/SDP4 propagation implementation |
| `orbitcore-bridge/` | Runtime adapter from the app propagation contract to OrbitCore |
| `propagation-contract/` | App-owned propagation interfaces and result types |
| `neural-lab/` | GNSSLogger CSV parser and Neural Lab UI |
| `neural-lab-contracts/` | Immutable import summary and constellation contracts |
| `firmware/esp32-horizon-coprocessor/` | ESP32 UART coprocessor and COBS/CRC16 protocol |
| `firmware/HorizonUnoBridge/` | Separate Arduino Uno bridge target |
| `docs/` | Architecture, computation, GNSS export evidence, Neural Lab, build and validation documentation |

## Build and test

Requirements: JDK 17, Android SDK platform/build tools 36, and the checked-in Gradle Wrapper. Dependency resolution may require network access.

**Windows PowerShell**

~~~powershell
.\gradlew.bat :app:testPrimaryDebugUnitTest :propagation-contract:test :orbitcore-bridge:testDebugUnitTest :neural-lab-contracts:test :neural-lab:testDebugUnitTest --no-daemon --max-workers=1 --no-parallel
.\gradlew.bat :app:assemblePrimaryDebug --no-daemon --max-workers=1 --no-parallel
~~~

**Linux/macOS**

~~~shell
./gradlew :app:testPrimaryDebugUnitTest :propagation-contract:test :orbitcore-bridge:testDebugUnitTest :neural-lab-contracts:test :neural-lab:testDebugUnitTest --no-daemon --max-workers=1 --no-parallel
./gradlew :app:assemblePrimaryDebug --no-daemon --max-workers=1 --no-parallel
~~~

The app uses namespace `horizon.observatory`, release application ID `horizon.observatory.v2`, debug application ID `horizon.observatory.v2.debug`, minSdk 26 and target/compile SDK 36. See [Build and validation](docs/BUILD_AND_VALIDATION.md) for the recorded evidence and what it does—and does not—prove.

For side-by-side laboratory installation, build with `-PhorizonNavLab=true` using the canonical primary debug task. This produces `horizon.observatory.v2.debug.navlab` with independent app data; the normal debug/release application IDs are unchanged. Debug signing is not a production security boundary. [Installation and evidence](docs/BUILD_AND_VALIDATION.md).

## Hardware and runtime caveats

- The ESP32 firmware source compiling successfully does not prove which firmware is installed on a board.
- Android USB Host support and a successful workstation UART build do not prove phone-to-board OTG acceptance. End-to-end acceptance requires a real target phone/board session, USB permission, framed RX/TX and valid heartbeat.
- The firmware SoftAP is disabled unless a local, untracked `secrets.h` provides a valid `HORIZON_WIFI_PASSWORD`. Never commit credentials or firmware binaries containing them.
- No production-signed release is provided by the debug build.
- GNSS receiver diagnostics, residuals, signal indicators and model reconstruction residuals are not ground truth and are not certified integrity/protection levels.

## Documentation

Start at the [documentation index](docs/README.md). The [bounded export pipeline](docs/EXPORT_PIPELINE.md) records its architecture, parity evidence, target-device measurements and acquisition-loss caveats. Current implementation status and explicit non-claims are in [Capability status](docs/STATUS_AND_LIMITATIONS.md).

## License

The root project is MIT-licensed. See [LICENSE](LICENSE) and retain third-party notices in their respective modules.

## Detailed engineering references

The [documentation index](docs/README.md) links the full engineering set:
- [Module/API reference](docs/API_REFERENCE.md)
- [Data contracts, schemas, timestamps and units](docs/DATA_CONTRACTS.md)
- [Bounded export pipeline and GNSS data-completeness evidence](docs/EXPORT_PIPELINE.md)
- [State machines and USB protocol](docs/STATE_MACHINES.md)
- [Neural/GNSS research register](docs/research/NEURAL_GNSS_RESEARCH_REGISTER.md)
- [Developer guide](docs/DEVELOPER_GUIDE.md)
- [Source/test traceability](docs/TRACEABILITY_MATRIX.md)
- [Glossary](docs/GLOSSARY.md)
- [Dependency versions, licenses and SBOM/locking gaps](docs/DEPENDENCIES_AND_LICENSES.md)

## Latest engineering checkpoint

See [HMNE 1.3 integration and limitations](docs/HANDOFF_HMNE13_2026-12-22.md) and [GNSS/DR validation](docs/N01_N02_VALIDATION_2026-12-22.md). The board now runs an independent FP32 XOR benchmark alongside immutable INT8 inference; Android exposes read-only TCP/BLE diagnostics. This is not neural navigation inference. BLE reconnect remains open.
