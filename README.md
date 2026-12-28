# Horizon Observatory 2

**Current source version:** `2.0.0-alpha.2` (versionCode `3`; development alpha, not a production release).

Horizon Observatory 2 is an Android-based GNSS, sensor and orbital-observation workbench. It collects time-stamped observations, preserves their provenance, computes bounded diagnostics, displays observed and predicted sky state, and can communicate with an optional ESP32 coprocessor over USB serial.

This repository contains the Android application and Kotlin libraries, the OrbitCore SGP4/SDP4 propagation backend, experimental GNSS numerical components, the Neural Lab CSV intake feature, ESP32/Uno firmware sources, tests and engineering documentation.

> **Implementation boundary:** Horizon is not currently an end-to-end independent GNSS positioning receiver. Raw GNSS capture, GPS L1 C/A pseudorange derivation diagnostics, a synthetic-input SPP/WLS solver, event-time Fusion diagnostics and orbital prediction are distinct components. The raw-to-ephemeris-to-satellite-state-to-PVT chain is not complete. The public Neural Lab feature does not run a neural network.

## What the system does

- **Observe:** collect Android GNSS measurements, GNSS status/navigation messages, location fixes, supported sensors and cellular observations. Wi-Fi and BLE scan sources exist, but are not automatically started by ordinary GNSS collection.
- **Preserve:** attach event timestamps, sequence information, evidence/provenance metadata and source identity; persist sessions and observations through Room.
- **Export:** create integrity-checked session archives using 256-row keyset reads, a private per-export SQLite correlation spool and streaming JSON/CSV writers; archive fidelity is verified against persisted Room evidence, not assumed callback completeness.
- **Analyze:** summarize C/N0, AGC, cellular RSRP, sensor magnitude, GNSS-domain relationships, event timing, freshness, sequence gaps and GPS L1 C/A pseudorange derivation outcomes.
- **Predict:** ingest orbit catalog records on explicit request, propagate supported orbital elements through SGP4/SDP4, and transform satellite state to observer-relative azimuth/elevation/range.
- **Connect:** communicate with the ESP32 coprocessor over Android USB Host and CP210x UART. The current firmware protocol supports discovery/capabilities, ping/pong and health heartbeat; generic peripheral commands are rejected.
- **Inspect navigation messages:** show bounded Android GNSS navigation-message callbacks, explicitly partial header decoding, receiver parity metadata, and a portable Markdown report. Decoder diagnostics do not affect a fix or navigation decision.
- **Maintain emergency continuity:** when explicitly enabled and GNSS is lost, service-owned step tracking can report relative displacement from step/rotation sensors. It never publishes coordinates or a new location fix.
- **Compare observed signals:** the sky plot presents receiver-observed geometry with a fullscreen 3D/2D view and live descriptive summaries (fix-use state, geometry exclusions, C/N0/elevation ranges and histograms, and positive median C/N0 by constellation). The separate Signal Spectrum panel shows reported per-satellite C/N0; it is not drawn inside the sky sphere. These views do not estimate DOP, position accuracy or fix quality.
- **Explore:** import a user-selected GNSSLogger Raw CSV into Neural Lab and display aggregate validation statistics. This is local, read-only intake—not model training or inference.

## GNSS navigation-message decoder status

Horizon currently performs **selected header-level diagnostics**, not full broadcast navigation-message decoding. Implemented branches cover GPS L1 C/A, GPS L2/L5 CNAV, QZSS L1 C/A, SBAS L1, GLONASS L1, Galileo I/NAV/F/NAV and legacy NavIC L5 C/A. BeiDou D1/D2 and CNAV, GPS CNAV-2, and newer NavIC L5/L1 message types are explicitly unsupported in this parser.

The GPS/QZSS LNAV path checks the TLM preamble and HOW parity only; Galileo page parts are not assembled; the other supported branches expose selected header fields. Android receiver parity remains separate from Horizon's partial local checks. No parser output creates a fix, ephemeris, satellite state or PVT solution.

For the exact Android type IDs, minimum frame lengths, bit offsets, scales, test-vector scope, service/report bounds and privacy/export boundaries, see the [GNSS navigation-message decoder reference](docs/architecture/GNSS_NAVIGATION_MESSAGE_DECODER_REFERENCE.md). The [runtime overview](docs/architecture/GNSS_NAVIGATION_DECODER_AND_EMERGENCY_CONTINUITY.md) covers the related callback, diagnostic-ledger, report, sky and emergency-continuity paths.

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
3. **SPP/WLS numerical core:** a separate four-state, single-epoch weighted least-squares solver accepts already-derived ranges and satellite ECEF coordinates. It uses QR/SVD stability checks and synthetic tests. It is not connected as a live PVT pipeline.
4. **Fusion:** event-time association and robust deviation screening across observation sources. This is not an ESKF, factor graph or shared physical-state estimator.
5. **Orbit prediction:** SGP4/SDP4 propagation and observer-relative geometry. Predicted orbital state is kept separate from measured GNSS evidence.

See [Numerical pipelines and equations](docs/computation/NUMERICAL_PIPELINES.md) for formulas, variables, units, thresholds and known gaps.

## Neural networks and Neural Lab

The public app's Neural Lab currently implements **GNSSLogger Raw CSV parsing and aggregate-only summaries**. It does not contain model weights, a LiteRT interpreter, an inference backend or a training pipeline.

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

## Hardware and runtime caveats

- The ESP32 firmware source compiling successfully does not prove which firmware is installed on a board.
- Android USB Host support and a successful workstation UART build do not prove phone-to-board OTG acceptance. End-to-end acceptance requires a real target phone/board session, USB permission, framed RX/TX and valid heartbeat.
- The firmware SoftAP is disabled unless a local, untracked `secrets.h` provides a valid `HORIZON_WIFI_PASSWORD`. Never commit credentials or firmware binaries containing them.
- No production-signed release is provided by the debug build.
- GNSS receiver diagnostics, residuals, signal indicators and model reconstruction residuals are not ground truth and are not certified integrity/protection levels.

## Documentation

Start at the [documentation index](docs/README.md). The [GNSS navigation-message decoder reference](docs/architecture/GNSS_NAVIGATION_MESSAGE_DECODER_REFERENCE.md) specifies Android type IDs, parser fields, bit offsets, status semantics, bounds, tests and conformance gates. The [GNSS decoder and emergency continuity reference](docs/architecture/GNSS_NAVIGATION_DECODER_AND_EMERGENCY_CONTINUITY.md) records callback ownership, diagnostic privacy, report export, sky presentation and relative-only dead reckoning. The [bounded export pipeline](docs/EXPORT_PIPELINE.md) records its architecture, parity evidence, target-device measurements and acquisition-loss caveats. Current implementation status and explicit non-claims are in [Capability status](docs/STATUS_AND_LIMITATIONS.md).

## License

The root project is MIT-licensed. See [LICENSE](LICENSE) and retain third-party notices in their respective modules.

## Detailed engineering references

The [documentation index](docs/README.md) links the full engineering set:
- [Module/API reference](docs/API_REFERENCE.md)
- [Data contracts, schemas, timestamps and units](docs/DATA_CONTRACTS.md)
- [Bounded export pipeline and GNSS data-completeness evidence](docs/EXPORT_PIPELINE.md)
- [GNSS navigation-message decoder reference](docs/architecture/GNSS_NAVIGATION_MESSAGE_DECODER_REFERENCE.md)
- [GNSS decoder, signal presentation and emergency continuity](docs/architecture/GNSS_NAVIGATION_DECODER_AND_EMERGENCY_CONTINUITY.md)
- [State machines and USB protocol](docs/STATE_MACHINES.md)
- [Neural/GNSS research register](docs/research/NEURAL_GNSS_RESEARCH_REGISTER.md)
- [Developer guide](docs/DEVELOPER_GUIDE.md)
- [Source/test traceability](docs/TRACEABILITY_MATRIX.md)
- [Glossary](docs/GLOSSARY.md)
- [Dependency versions, licenses and SBOM/locking gaps](docs/DEPENDENCIES_AND_LICENSES.md)
