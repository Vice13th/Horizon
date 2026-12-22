# Horizon Observatory 2 — system architecture

**Source baseline:** Horizon Observatory 2.0.0-alpha.2 (versionCode 3), current draft PR source snapshot (2026-12-13)
**Scope:** describes the source tree and runtime paths in this repository. It is not a hardware acceptance or scientific qualification certificate.

## 1. System responsibilities

Horizon combines an Android observation application, deterministic analysis modules, an orbital prediction subsystem, an optional ESP32 serial coprocessor and a bounded Neural Lab intake feature integrated into the Fusion observatory.

The central design rule is to preserve the distinction between:
- **observed evidence** (receiver callbacks and sensor/radio observations),
- **derived diagnostics** (statistics, correlations and pseudorange timing calculations),
- **predictions** (catalog-based orbital propagation),
- **experimental model output** (not active in this public build).

These categories must not be silently substituted for one another. A predicted satellite position is not an observed GNSS measurement; a robust outlier is not a fault diagnosis; and a mathematically converged SPP result is not independently verified truth.

## 2. Runtime composition

`HorizonApplication` creates the manual composition root `HorizonContainer`. The container owns or wires the database, repositories, persistence queue, live observation bus, acquisition sources, analysis engine, Fusion port, export engine, orbit catalog pipeline, propagation adapter and orientation provider.

~~~mermaid
flowchart TB
    APP[HorizonApplication] --> C[HorizonContainer]
    C --> DB[Room AppDatabase]
    C --> Q[ObservationPersistenceQueue]
    C --> BUS[LiveObservationBus]
    C --> SRC[Acquisition sources]
    C --> ANALYSIS[SessionAnalysisEngine]
    C --> FUSION[SessionAnalysisCoordinator / Fusion port]
    C --> ORBIT[Orbit catalog + prediction use cases]
    C --> EXPORT[ExportEngine]
    UI[MainActivity / Compose screens] --> C
    SRC --> Q
    Q --> DB
    BUS --> FUSION
    DB --> ANALYSIS
    DB --> EXPORT[Bounded session export]
    EXPORT --> ARCHIVE[Verified session archive]
    DB --> FUSION
    ORBIT --> UI
    ANALYSIS --> UI
    FUSION --> UI
~~~

The UI owns presentation and user intent. Acquisition lifecycle, persistence and analysis are delegated to sources, services, repositories and engines rather than being implemented as view-only calculations.

## 3. Android application layers

### Presentation
- `MainActivity` hosts the application navigation and Compose screens.
- Compose/Material 3 renders observation, analysis, orbit and microcontroller views.
- `NeuralLabScreen` is a local CSV import/summary surface.
- `MicrocontrollerControlScreen` exposes the optional coprocessor control/diagnostic flow.

### Acquisition
The app contains source components for:
- Android location fixes and raw GNSS measurement/status/navigation callbacks;
- GNSS clock and antenna metadata where supported by the Android API/device;
- sensors;
- cellular cell information;
- Wi-Fi and BLE scan sources;
- USB serial communication with the ESP32 coprocessor.

Availability is capability- and permission-dependent. Constructing a source does not mean that it is started. In particular, Wi-Fi/BLE scan sources are not automatically started by ordinary GNSS collection.

### Domain and evidence
Observation records carry type, source/provider, sequence, timestamps, timestamp domain, evidence status and provenance. Event-time joins must use the recorded event identity/domain rather than assuming that wall-clock timestamps from different sources are interchangeable.

### Persistence
Room stores sessions, observations and orbit catalog data. The database schema is versioned; migrations and exported schemas are compatibility boundaries. The observation queue bounds persistence work and keeps database writes away from callback/UI hot paths.

### Analysis
`SessionAnalysisEngine` derives session-level summaries, including:
- GNSS counts and C/N0 statistics;
- GNSS-domain correlation output;
- GPS L1 C/A pseudorange derivation summary and abstention reasons;
- cellular RSRP and serving-cell summaries;
- sensor magnitude and acquisition/timestamp diagnostics;
- AGC source, range and variation summaries;
- sequence gaps and source/ingestion timestamp regressions.

`FusionAnalysisEngine` performs bounded event-time association, source freshness and robust statistical screening. Its implementation explicitly does not claim a common physical state. It is not an ESKF or factor-graph estimator.

The Fusion topology dashboard projects at most
`PanelScopePolicy.FUSION_TEMPORAL_ASSOCIATION_LIMIT` (12) associations for UI
display. The topology model reports the total retained count, UI-only omitted count
and engine omitted count separately. This is a presentation bound only; it does not
change the multimodal model/evidence, committed snapshot or exporter evidence, and
it is not scientific validation.

## 4. Session export and data integrity

`ExportEngine` reads only completed/crash-closed persisted sessions. It pages Room observations by sequence, builds an incremental integrity audit, and routes GNSS correlation inputs through a private per-export SQLite spool on a single-thread dispatcher. The spool uses indexed status/raw/navigation/evidence tables and 256-row keyset reads; the JSON/CSV writers consume pages instead of requiring a session-sized `GnssDomainSnapshot`.

The archive is staged, read back from disk, checked for expected members and SHA-256 consistency, and validated for observation counts and exported SQLite integrity before publication. The source Room database remains read-only. This is a storage/export guarantee for persisted rows, not a guarantee of lossless Android callback acquisition. The separate GNSS delivery diagnostics must be inspected for upstream rejection counts. See [Bounded export pipeline](../EXPORT_PIPELINE.md).

## 5. Orbital prediction subsystem

The orbit path is distinct from live GNSS acquisition:

1. The orbit catalog fetcher retrieves records only when a caller explicitly invokes ingestion.
2. The catalog source persists parsed OMM/orbital elements through Room.
3. An identity resolver maps catalog identity to satellite identity. The resolver starts empty unless the operator imports an identity table; unmatched satellites remain unmatched rather than being guessed.
4. `SatellitePredictionUseCase` checks catalog/data staleness and calls the app-owned `OrbitPropagationEngine`.
5. `Sgp4Sdp4PropagationEngine` delegates through `orbitcore-bridge` to `orbitcore-v2`. If the runtime backend cannot be loaded, the explicit unavailable backend is used.
6. Propagated inertial state is transformed to Earth-fixed and local ENU coordinates for azimuth/elevation/range presentation.

Orbit catalog fetch is not an automatic telemetry upload. Predicted state is labeled as derived/predicted and must remain separate from observed GNSS evidence.

## 6. GNSS processing boundaries

The current app has a staged but incomplete positioning path:

- `GnssObservationSource` captures Android raw measurements and clock/navigation observations.
- `GpsRawObservationAdapter` joins raw measurement and clock rows by exact `eventElapsedRealtimeNanos`.
- `GpsPseudorangeDeriver` derives a diagnostic GPS L1 C/A code range when strict eligibility checks pass.
- `SessionAnalysisEngine` reports derivation counts and abstention reasons.
- `SppWlsBaseline` is a separate numerical solver for already-derived pseudoranges and supplied satellite ECEF states.

The final solver is not called by the raw-observation adapter or session analysis engine. Broadcast navigation-message decoding, ephemeris qualification, satellite clock/state calculation, complete propagation corrections, covariance/DOP and independent truth replay are not a complete connected pipeline in this snapshot.

The 2026-12-09 Galileo diagnostic path adds I/NAV CRC, typed CED assembly and reference-epoch satellite-state calculation in the bounded GNSS presentation window. It does not connect to a qualified live PVT path. GNSS callbacks use a bounded channel and micro-batches before durable enqueue/drain; other sources retain singleton ingress. [Acquisition checkpoint](../GALILEO_ECEF_GNSS_ACQUISITION_CHECKPOINT_2026-12-09.md).

The 2026-12-13 diagnostic foundations add pure raw identity discovery and navigation telemetry, a fail-closed single-constellation SPP input bridge, reference-week Galileo ECEF-to-ENU geometry and sequence diagnostics, and a numerical WLS state with one receiver clock per represented constellation. These additions are not wired into the live UI/session/export pipeline. Multiple clock states alone do not perform time-system conversion or qualify mixed-signal inputs. See the [current validation receipt](../GNSS_WORKSTREAM_VALIDATION_2026-12-13.md).

## 7. Fusion and neural decision observatory

Fusion remains the primary committed-session analysis module. Its screen also hosts the neural intake and decision observatories; the previous route ID remains a compatibility alias to Fusion rather than a separate screen. The bounded GNSSLogger import reports aggregate counts and C/N0 but is not mixed into the live committed-window tensor.

`FusionDecisionTensor` projects one immutable committed Fusion window into a fixed, versioned set of normalized numeric channels with an explicit missing-feature mask, feature-spec hash, and window identity. Stale and untrusted features are excluded; absent channels use a zero placeholder only when their missing bit is set. This tensor is an input contract, not a model result.

The integrated decision panels emit rule-based advisory labels and explicit abstentions. Model accuracy and numeric error bounds are marked unavailable. No validated neural backend/model asset, labeled holdout set, or calibration receipt is wired into the public source; inference and corrections are not performed. CSV import remains separate evidence. See [Neural Lab and ML status](../neural-lab/README.md).

## 8. ESP32 USB serial boundary

The Android app uses USB Host APIs and the CP210x USB-UART driver boundary. The serial driver transports bytes; the Horizon protocol codec validates frames and message semantics.

The ESP32 firmware:
- initializes UART at 115200 baud, 8-N-1;
- decodes bounded COBS frames and validates CRC-16/CCITT-FALSE;
- handles HELLO/CAPABILITIES and PING/PONG;
- emits a periodic heartbeat with uptime, AP station count and heap counters;
- rejects generic COMMAND messages in this milestone.

SoftAP is disabled unless a local untracked `secrets.h` provides a valid password. The source does not contain production credentials. End-to-end phone/board OTG operation requires separate physical acceptance.

## 9. Threading, lifecycle and resource limits

- Android callbacks should be normalized and moved into bounded asynchronous/persistence paths.
- Long-running acquisition is managed through the service lifecycle and explicit user/session state.
- Serial reads are framed from a byte stream; a USB read boundary is not a protocol-frame boundary.
- Parser input is bounded (file, line and row limits) to avoid unbounded allocation from user-selected documents.
- Fusion engine association output is capped, and the topology UI projection is separately capped at 12 displayed associations; retained, UI-omitted and engine-omitted counts are reported rather than conflated.
- Orbit fetch/ingestion is explicit rather than an implicit startup network operation.

## 10. Security and evidence boundaries

- Never commit `secrets.h`, API credentials, private GNSS data, model checkpoints, local device identifiers or full flash dumps.
- App diagnostic redaction does not sanitize independent backups, exports or binary artifacts.
- A successful build or unit test is not a device acceptance test.
- A model-policy unit test is not evidence that a trained model is packaged or invoked.
- A source-level USB implementation is not proof of OTG compatibility on every Android OEM/device.
