# Module and API reference

**Source baseline:** Horizon Observatory 2.0.0-alpha.2 (versionCode 3), current draft PR source snapshot published 2026-12-13. This is an in-repository engineering reference, not a promise that Kotlin packages form a stable third-party SDK. Verify source signatures before changing call sites.

## 1. Gradle module graph

~~~mermaid
flowchart TD
    APP[":app — Android application"] --> PC[":propagation-contract"]
    APP --> OBR[":orbitcore-bridge"]
    APP --> NL[":neural-lab"]
    NL --> NLC[":neural-lab-contracts"]
    OBR --> PC
    OBR -. runtimeOnly / reflection .-> OC[":orbitcore-v2"]
    FW["firmware/ — independent embedded targets"]
~~~

| Module | Role | Main contract | Dependency boundary |
|---|---|---|---|
| :app | Android app, Compose, acquisition, Room, analysis, export | ObservationSource, RawObservation, SessionRepository, FusionEnginePort, OrbitPropagationEngine | Runtime composition root |
| :neural-lab-contracts | Kotlin/JVM DTO module | GnssLoggerImportSummary, GnssLoggerImportIssue, constellation DTOs | No Android or app dependency |
| :neural-lab | Android library; CSV parser and Compose screen | GnssLoggerRawCsvParser.parse(InputStream) | Exposes contracts; no Fusion dependency |
| :propagation-contract | Kotlin/JVM interface module | Sgp4Sdp4Backend, Sgp4Sdp4Input, BackendResult, PropagationModelFamily | No Android dependency |
| :orbitcore-bridge | Android library adapter | OrbitCoreSgp4Sdp4Backend | Compiles against propagation contract; OrbitCore is runtime-only and reflected |
| :orbitcore-v2 | OrbitCore implementation | SGP4/SDP4 propagation classes | Runtime dependency; Kotlin metadata is isolated behind reflection |
| firmware/esp32-horizon-coprocessor | ESP32 Arduino target | UART frame codec and message handlers | Independent embedded target |
| firmware/HorizonUnoBridge | Arduino Uno target | Separate sketch | Not interchangeable with ESP32 firmware |

The app declares dependencies on propagation-contract, orbitcore-bridge and neural-lab. Neural Lab exports neural-lab-contracts. The bridge deliberately has no compile-time OrbitCore class references.

## 2. Composition and acquisition

### Composition root

HorizonApplication creates HorizonContainer from the application context. The container wires Room, session repository, persistence queue, live bus, acquisition sources, analysis engine/coordinator, Fusion port, export engine, orbit catalog/identity/propagation components and orientation provider.

The container constructs Wi-Fi and BLE scan sources, but ordinary GNSS collection does not automatically start those radio scans. Construction is not activation.

### Acquisition contract

Source: app/src/main/kotlin/horizon/observatory/acquisition/base/ObservationSource.kt

~~~kotlin
interface ObservationSource {
    val status: SourceStatus
    val observationFlow: Flow<RawObservation>
    fun start()
    fun stop()
}
~~~

Implementations include GNSS, location-fix, sensor, cellular, Wi-Fi and BLE sources. Availability is device-, API- and permission-dependent. SourceStatus and CapabilityState are not proof that a measurement was received.

### Foreground collection service

ObservatoryService owns collection jobs and session lifecycle. Its ingress path serializes observations, assigns session sequence numbers and an application-ingress monotonic timestamp, passes accepted observations through the resilience runtime, and queues persistence. Stop/recovery paths drain pending rows and finalize session metadata under bounded deadlines.

Do not start platform listeners from a composable or from the Neural Lab importer. Service ownership and stop ordering are part of the recording contract.

## 3. Persistence and live publication

### SessionRepository

Source: app/src/main/kotlin/horizon/observatory/storage/repository/SessionRepository.kt

Key operations:
- createSession()
- appendObservation(sessionId, observation)
- beginStopping(sessionId)
- closeSession(sessionId) / closeSessionWithDeviceMetadata(...)
- recoverUnclosedSessions() / markCrashClosed(sessionId)
- session and observation Flow accessors, bounded snapshots, keyset pages and counts.

Use the repository rather than direct DAO calls from UI code.

### ObservationPersistenceQueue

Source: app/src/main/kotlin/horizon/observatory/storage/queue/ObservationPersistenceQueue.kt

Contract:
- enqueue(sessionId, observation)
- drain(sessionId)
- pendingCount(sessionId)

The Room implementation writes to pending_observations, then moves the head row into observations and deletes the pending row in a database transaction. Queue draining is serialized. A successful enqueue is not the same as completed session finalization; stop/recovery logic must drain and verify.

### LiveObservationBus

Source: app/src/main/kotlin/horizon/observatory/live/LiveObservationBus.kt

Publishes compact LiveObservationSignal values for live refresh. It is a UI/live notification channel, not the durable observation store and not a replacement for Room.

## 4. Analysis APIs

### SessionAnalysisCoordinator

Source: app/src/main/kotlin/horizon/observatory/analysis/SessionAnalysisCoordinator.kt

Main operations:
- createSnapshot(...): sorts observations, freezes an immutable list and records timestamp domains, event-time basis, session lifecycle, sequence bounds and a SHA-256 identity of the row window.
- begin(...): creates a generation-scoped request for a channel.
- execute(request): executes analysis and optional Fusion against the same snapshot; stale generations are not allowed to publish as current.
- cancel(request): invalidates/cancels the request generation.

SessionAnalysisEnginePort.analyze(observations) is the narrow primary-analysis contract.

### SessionAnalysisEngine

Source: app/src/main/kotlin/horizon/observatory/analysis/SessionAnalysisEngine.kt

analyze(List<ObservationEntity>) returns AnalysisSnapshot. timeline(...) derives timeline points. It summarizes persisted evidence; it does not turn a missing raw field into a fabricated value.

### GPS raw observation adapter and deriver

Sources:
- analysis/gnss/GpsRawObservationAdapter.kt
- analysis/gnss/GpsPseudorangeDeriver.kt

GpsRawObservationAdapter.summarize(observations) joins each persisted measurement to its clock event by the exact eventElapsedRealtimeNanos key and returns GpsPseudorangeSummary with derived samples and reason-coded abstentions.

GpsPseudorangeDeriver.derive(clockSample, measurementSample) is a GPS L1 C/A-only calculation. Typed input records preserve absent Android fields as null. Unsupported constellation/code/frequency, invalid clock values, missing code-lock/TOW state, millisecond ambiguity, discontinuity, invalid uncertainty and non-physical range cause abstention.

This diagnostic result is not passed to the SPP/WLS solver in the current app runtime.

### Galileo navigation and broadcast state diagnostics

- GnssNavigationMessageDecoder.inspect: Android type/SVID/status and nominal Galileo word metadata; receiver parity remains separate from computed CRC.
- GalileoCedDecoder.inspect: CRC-24Q and typed words 1-4 in SI units; GalileoCedAssembler.screen: bounded historical candidates by session, SVID and full IODnav; conflict invalidates the bucket.
- GstWeekResolver.resolve: integer-only broadcast WN modulo 4096/TOW resolution using explicit inclusive GST epoch bounds with provenance; returns a reason-coded abstention unless exactly one era is identified.
- GstNavigationAssembler.screen: bounded historical word-5/word-6 association for CRC-matching, parity-known pages, grouped by session/SVID and a 120-second monotonic window with equal TOW. Synthetic tests only; it does not establish an epoch anchor or supply live PVT.
- GalileoSatellitePropagator.propagate: explicit GST seconds relative to reference week; GTRF/ECEF meters and satellite clock/relativity seconds; diagnostic age gate, no BGD or signal health/absolute GST qualification. No live WLS wiring.
- collectGnssBatches: bounded GNSS row groups; the production writer preserves per-row enqueue and drains pending rows in bounded atomic Room batches. [Acquisition checkpoint](GALILEO_ECEF_GNSS_ACQUISITION_CHECKPOINT_2026-12-09.md).

### GNSS identity discovery

Source: `astronomy/identity/GnssConstellationRegistry.kt`

- `GnssConstellationRegistry.resolve(RawGnssSignalIdentity)` resolves Android constellation codes and documented SVID ranges while preserving the original raw code, SVID, and carrier frequency.
- Out-of-range and unknown identities receive the stable `UNK_C{code}_SV{svid}` display label. GLONASS SVIDs in the 101-124 range are surfaced as a possible `SVID - 100` frequency-channel hint only; they remain explicitly unverified and are never treated as a satellite identity.
- `GnssSignalDiscovery.classify` only calls a row an inactive placeholder when zero C/N0, `usedInFix=false`, and zero navigation-message count are all explicitly present. Missing/invalid evidence remains indeterminate.
- `GnssSignalDiscovery.summarize` returns immutable, deterministically ordered unknown identity signatures with active/placeholder/indeterminate counts, observed finite frequencies, navigation message type codes, and valid monotonic timestamp bounds.

The registry is a pure diagnostic module and is not yet wired to live UI, session persistence, or export. Its Android SVID ranges are a documented mapping policy, not a claim that every device reports every signal convention consistently.

### SPP/WLS numerical core

Source: app/src/main/kotlin/horizon/observatory/analysis/gnss/SppWlsBaseline.kt

SppWlsBaseline.solve(observations, initialEcefMeters) accepts already-derived pseudoranges, satellite ECEF coordinates and per-observation sigma. It estimates receiver ECEF XYZ plus one receiver-clock bias per distinct raw constellation code (`3 + K` states) using iterative weighted least squares. The implementation uses column-pivoted QR and singular-value/condition checks, then applies convergence and normalized-residual gates. `receiverClockBiasMeters` is populated only for one-constellation results; `receiverClockBiasMetersByConstellation` preserves each separate state.

SppWlsResult.outcomeVerified is always false. A solved numerical candidate is not an integrity-certified fix. Residual redundancy is available only when observation count exceeds the dynamic state dimension. The solver is isolated from live raw GNSS and does not decode ephemeris or satellite state. `DiagnosticSppBridge` adds strict single-constellation time-scale, epoch-age, ECEF-frame, uncertainty and provenance gates around the numerical core; it does not convert times or connect to live analysis.

### Broadcast ephemeris geometry and navigation telemetry

- `EphemerisToEcefEnuCalculator.calculate` evaluates the existing Galileo broadcast-derived ECEF state at explicit GST seconds relative to the ephemeris reference week, then computes observer ENU, range, azimuth and elevation using WGS-84 geodetic coordinates. The result is `BROADCAST_EPHEMERIS_DERIVED_DIAGNOSTIC`; range-rate remains unavailable because the current propagator does not provide velocity. It is not a receiver position and is not connected to PVT.
- `GalileoBroadcastSequenceDiagnostics.inspect` reports observed IOD changes, callback-order monotonic regressions, configured observation gaps and invalid records. These are diagnostic findings only; it neither repairs time nor infers missing-word sequence or spoofing.
- `GnssNavigationMessageTelemetry.summarize` aggregates raw records by session/type/SVID, keeps receiver parity separate from computed Galileo CRC, records decoded word types actually observed, and leaves arrival rate unavailable when there is no positive monotonic interval. It does not claim completeness, freshness, authentication or export/UI integration.

### Fusion

Sources:
- analysis/fusion/FusionEnginePort.kt
- analysis/fusion/FusionAnalysisEngine.kt
- analysis/fusion/FusionModels.kt

FusionEnginePort.analyze(observations, nowMonotonicNs) returns FusionAnalysisSnapshot.

The snapshot contains typed feature values, per-source summaries, temporal associations, outlier candidates and findings. Associations indicate temporal proximity, not causation. Outliers are candidate deviations, not fault diagnoses. The engine is deterministic and does not estimate a shared physical navigation state.

Defaults in the current implementation:
- association tolerance: 500 ms;
- robust-z threshold: 3.5;
- minimum samples for an outlier group: 5;
- maximum emitted associations: 500;
- freshness limits vary by source (GNSS 10 s, sensor 5 s, BLE 30 s, cellular 60 s, Wi-Fi 120 s).

These are code policy values, not calibrated physical guarantees.

The Fusion topology dashboard is a UI projection capped at
`PanelScopePolicy.FUSION_TEMPORAL_ASSOCIATION_LIMIT` (12) displayed associations. Its
model exposes the total retained association count, the UI-only omitted count and the
engine omitted count separately. This cap changes presentation only: the multimodal
model/evidence, committed snapshot and exporter evidence are not changed. It is not
scientific validation.

## 5. Orbit catalog and propagation APIs

Key sources:
- astronomy/catalog/OrbitCatalogIngestor.kt
- astronomy/OmmRecord.kt
- astronomy/OrbitDataSource.kt
- astronomy/prediction/SatellitePredictionUseCase.kt
- astronomy/propagation/OrbitPropagationEngine.kt
- propagation-contract/.../Sgp4Sdp4Backend.kt
- orbitcore-bridge/.../OrbitCoreSgp4Sdp4Backend.kt

Main operations:
- OrbitCatalogIngestor.ingest(request) explicitly fetches, parses, records provenance and upserts catalog records.
- OrbitDataSource.getOrbit(noradCatId) returns a catalog record with provenance.
- SatellitePredictionUseCase.predict(request) resolves observed satellite identity, catalog freshness, propagation and frame conversion off the main thread.
- OrbitPropagationEngine.propagate(orbit, at) returns typed success/failure and identifies SGP4 or SDP4.

The identity resolver starts empty unless an operator imports a mapping table. Unmatched, ambiguous and unverified mappings stop the prediction chain; the UI must not guess NORAD identity.

The bridge deliberately has no compile-time OrbitCore class references. It reflects the runtime-only OrbitCore implementation and returns an explicit unavailable result if the backend cannot be loaded.

## 6. Neural Lab APIs

Sources:
- neural-lab/.../GnssLoggerRawCsvParser.kt
- neural-lab-contracts/.../GnssLoggerImportModels.kt
- neural-lab/.../NeuralLabScreen.kt (`NeuralLabImportPanel`)

GnssLoggerRawCsvParser.parse(input) streams a selected Raw CSV and returns an aggregate GnssLoggerImportSummary. The caller owns the stream. Raw rows and document URI are not retained by the parser.

`FusionDecisionTensor.build(snapshot, windowVersion)` (analysis/ml/FusionDecisionTensor.kt) creates a deterministic, fixed-order, normalized input vector with explicit missing bits and a SHA-256 feature-spec identity. Only fresh, trusted evidence is admitted. `FusionDecisionPolicy.assess` emits a bounded rule advisory and explicitly reports that neural inference is unavailable; it never applies a correction.

The integrated UI shows that advisory separately from the main Fusion panels, with model accuracy/calibration and possible-error limitations called out. The app-side GnssMlPolicy remains a fail-closed seam; its GnssMlInferencePort has no production constructor/call site or packaged model. Do not treat it or the tensor as an active model runtime.

## 6a. Local observatory telemetry and event summaries

`LocalTelemetryPanelModel.sensors`, `cellular`, and `timeline` produce bounded display summaries from the persisted observation rows supplied by the caller. Each operation requires a positive row limit. Sensor and timeline ages use monotonic timestamps only; missing or incompatible values remain `UNAVAILABLE` or `CLOCK MISMATCH`. These functions do not start collection or make health/integrity judgments.

`DecisionLogFormatter` reads only persisted `SYSTEM_EVENT` and `ERROR_EVENT` fields. `summarize` counts recorded resilience states, transitions, trust actions and reason codes; `format` exposes a bounded display summary for one event. The output describes recorded decisions, not their cause or scientific validity.

## 7. USB serial API

Sources:
- acquisition/microcontroller/MicrocontrollerTransport.kt
- acquisition/microcontroller/UsbSerialTransport.kt
- acquisition/microcontroller/MicrocontrollerController.kt
- acquisition/microcontroller/MicrocontrollerProtocol.kt

MicrocontrollerTransport exposes device enumeration, connect, write, disconnect, state, dropped-chunk count and incoming byte chunks. MicrocontrollerController owns the decoder, sequence trackers, UI StateFlow, HELLO handshake, PING and diagnostics export.

The current transport accepts only Silicon Labs CP210x VID 0x10C4, PID 0xEA60, configures 115200 baud / 8-N-1 and asks Android for temporary USB permission. It does not expose a general peripheral-control API.

## 8. Session export APIs

Sources:
- `app/src/main/kotlin/horizon/observatory/export/ExportEngine.kt`
- `app/src/main/kotlin/horizon/observatory/export/GnssCorrelationSpool.kt`
- `app/src/main/kotlin/horizon/observatory/export/GnssDomainSnapshotJsonWriter.kt`

`ExportEngine.exportSession(sessionId)` accepts only `COMPLETED` or `CRASH_CLOSED` sessions. It reads observations from the Room repository in ordered 256-row keyset pages, incrementally audits the persisted sequence/timestamp stream, and writes GNSS correlation inputs to a private per-export SQLite spool. The live Room database is not used as scratch storage.

`GnssCorrelationSpool` is an internal Android-SQLite adapter. It stores parsed status/raw/navigation/antenna records, correlated evidence, latest-per-satellite evidence and incremental summaries in indexed tables. Its cursor APIs return pages of at most 256 rows. It is not a public persistence API and its schema is temporary implementation detail.

`GnssDomainSnapshotJsonWriter.write(file, spool)` serializes the GNSS snapshot from spool pages; the existing snapshot overload remains available as the in-memory reference writer. Satellite evidence CSV and antenna JSON are also streamed from the spool. The archive verifier performs disk-backed readback, member checksum, row-count and SQLite checks before publication.

`gnss_observed_diagnostics.json` is generated from persisted `GNSS_STATUS` and `GNSS_NAVIGATION_MESSAGE` rows. It records raw identity values, unknown-identity signatures, mapping state and navigation telemetry with `OBSERVED` / `diagnosticOnly` labels. It does not claim callback completeness, navigation authentication, PVT suitability, position accuracy, or integrity.

The exporter is lossless relative to the persisted Room session when parity checks pass; it cannot recover callbacks rejected before Room. See [Bounded export pipeline](EXPORT_PIPELINE.md) for measured evidence and explicit limits.

## 9. Error and compatibility conventions

- Prefer typed result/status/abstention fields over sentinel numeric values.
- Preserve unknown/missing values as null or explicit UNKNOWN/UNAVAILABLE states.
- Preserve source timestamp, ingestion timestamp and timestamp domain separately.
- Keep immutable DTOs at module boundaries.
- Add tests at the contract boundary when changing field names, units, sequence rules or wire formats.
- Update the traceability matrix and data-contract document whenever a contract changes.

## 10. Related documents

- [Data contracts](DATA_CONTRACTS.md)
- [Bounded export pipeline](EXPORT_PIPELINE.md)
- [State machines and protocols](STATE_MACHINES.md)
- [Developer guide](DEVELOPER_GUIDE.md)
- [Traceability matrix](TRACEABILITY_MATRIX.md)
- [Glossary](GLOSSARY.md)
- [Neural/GNSS research register](research/NEURAL_GNSS_RESEARCH_REGISTER.md)
- [System architecture](architecture/SYSTEM_ARCHITECTURE.md)
- [Numerical pipelines](computation/NUMERICAL_PIPELINES.md)
- [Dependencies and licenses](DEPENDENCIES_AND_LICENSES.md)
