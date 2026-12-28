# Module and API reference

**Source baseline:** Horizon Observatory 2.0.0-alpha.2 public source update (2026-12-28). This is an in-repository engineering reference, not a promise that Kotlin packages form a stable third-party SDK. Verify source signatures before changing call sites.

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

### SPP/WLS numerical core

Source: app/src/main/kotlin/horizon/observatory/analysis/gnss/SppWlsBaseline.kt

SppWlsBaseline.solve(observations, initialEcefMeters) accepts already-derived pseudoranges, satellite ECEF coordinates and per-observation sigma. It estimates receiver ECEF XYZ and receiver clock bias using a four-state iterative weighted least-squares system. The implementation uses column-pivoted QR and singular-value/condition checks, then applies convergence and normalized-residual gates.

SppWlsResult.outcomeVerified is always false. A solved numerical candidate is not an integrity-certified fix. Four observations for four unknowns leave no residual degrees of freedom for outlier detection. The solver is isolated from live raw GNSS and does not decode ephemeris or satellite state.

### Fusion

Sources:
- analysis/fusion/FusionEnginePort.kt
- analysis/fusion/FusionAnalysisEngine.kt
- analysis/fusion/FusionModels.kt

FusionEnginePort.analyze(observations, nowMonotonicNs) returns FusionAnalysisSnapshot.

The snapshot contains typed feature values, per-source summaries, temporal associations, outlier candidates, findings and assistance-request records. Associations indicate temporal proximity, not causation. Outliers are candidate deviations, not fault diagnoses. The engine is deterministic and does not estimate a shared physical navigation state.

Defaults in the current implementation:
- association tolerance: 500 ms;
- robust-z threshold: 3.5;
- minimum samples for an outlier group: 5;
- maximum emitted associations: 500;
- freshness limits vary by source (GNSS 10 s, sensor 5 s, BLE 30 s, cellular 60 s, Wi-Fi 120 s).

These are code policy values, not calibrated physical guarantees.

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
- neural-lab/.../NeuralLabScreen.kt

GnssLoggerRawCsvParser.parse(input) streams a selected Raw CSV and returns an aggregate GnssLoggerImportSummary. The caller owns the stream. Raw rows and document URI are not retained by the parser.

The app-side GnssMlPolicy is a separate fail-closed seam (analysis/ml/GnssMlPolicy.kt). Its GnssMlInferencePort is an interface only; repository search finds no production constructor/call site or packaged model. Default mode is OFF. Do not treat the interface as an active model runtime.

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

The exporter is lossless relative to the persisted Room session when parity checks pass; it cannot recover callbacks rejected before Room. See [Bounded export pipeline](EXPORT_PIPELINE.md) for measured evidence and explicit limits.

## 9. GNSS navigation diagnostics and presentation

Sources:
- `resilience/ConstellationNavDecoder.kt`
- `ui/NavDecoderPanel.kt`
- `ui/SignalSpectrumPanel.kt`
- `ui/SkyDome3D.kt`
- `ui/SkyPlotFullscreenDialog.kt`
- `live/ObservedSkyState.kt`
- `export/NavigationMessageDocument.kt`

`ConstellationNavDecoder.decode(type, data)` returns a signal label, partial decoded fields and an explicit decode status. `diagnosePayload(payloadJson)` adapts an acquisition payload into a bounded diagnostic object. Receiver parity is reported independently from Horizon's partial local validation. Supported headers include GPS L1 C/A, GPS L2/L5 CNAV, QZSS L1 C/A, SBAS L1, GLONASS L1, Galileo I/NAV/F/NAV and legacy NavIC L5 C/A; unsupported formats abstain without inferred fields. This API does not produce ephemeris or navigation state. The [GNSS navigation-message decoder reference](architecture/GNSS_NAVIGATION_MESSAGE_DECODER_REFERENCE.md) documents exact Android type IDs, field offsets, units, minimum payload sizes, status mapping, test coverage and remaining gates.

`ResilienceRuntime.accept(GNSS_NAVIGATION_MESSAGE)` retains the diagnostic assessment and returns `null`. Decoder callbacks do not create a navigation estimate, accepted fix timestamp or navigation-state transition. `NavigationMessageDiagnosticsLedger` caps detailed diagnostic events at 128 per session and emits aggregate low-cardinality counters.

`NavDecoderPanel` registers a panel-lifecycle Android `GnssNavigationMessage.Callback` and retains at most 500 entries locally. `NavigationMessageDocumentExporter.markdown(document)` produces a portable report with callback receipt time, message metadata, decoded headers, raw data as hex when available, and coverage notes. `NavigationMessageDocumentActions.saveTo(...)` uses a caller-selected SAF URI; `share(...)` exposes an app-cache file through FileProvider. This report is distinct from `ReportExporter`'s bounded session ZIP and may contain raw navigation bytes.

`SignalSpectrumPanel` presents receiver-reported C/N0 in a separate panel; it is not part of the 3D sky sphere. The sky evidence readout reports observed geometry and receiver fix-use state, not DOP or accuracy.

## 10. Emergency relative step continuity

Sources:
- `resilience/EmergencyDeadReckoningProcess.kt`
- `resilience/PedestrianDeadReckoning.kt`
- `live/PoseMath.kt`
- `acquisition/service/ObservatoryService.kt`

`EmergencyDeadReckoningProcess.updateState(emergencyEnabled, gnssLost)` controls OFF, ARMED, TRACKING and STEP_SENSOR_UNAVAILABLE phases. It accepts `SENSOR_ROTATION` and `SENSOR_STEP` records only while tracking. Step detector events contribute their bounded event count; a step counter establishes a first baseline and then contributes non-negative deltas. Rotation-vector headings are accepted only while fresh (2 seconds by default). Missing/stale heading counts the step but leaves it unlocated.

`PedestrianDeadReckoning` maintains bounded relative ENU history using a default assumed 0.70 m stride (allowed range 0.40–1.20 m). The process never emits latitude/longitude, location fixes or PVT. Android 10+ step sensor registration depends on `ACTIVITY_RECOGNITION` permission; unavailable sensor/permission is an explicit status, not a reason to synthesize movement.

See [GNSS decoder and emergency continuity](architecture/GNSS_NAVIGATION_DECODER_AND_EMERGENCY_CONTINUITY.md) for the full type coverage, event schemas, privacy boundary and state diagram.

## 11. Error and compatibility conventions

- Prefer typed result/status/abstention fields over sentinel numeric values.
- Preserve unknown/missing values as null or explicit UNKNOWN/UNAVAILABLE states.
- Preserve source timestamp, ingestion timestamp and timestamp domain separately.
- Keep immutable DTOs at module boundaries.
- Add tests at the contract boundary when changing field names, units, sequence rules or wire formats.
- Update the traceability matrix and data-contract document whenever a contract changes.

## 12. Related documents

- [Data contracts](DATA_CONTRACTS.md)
- [Bounded export pipeline](EXPORT_PIPELINE.md)
- [GNSS decoder and emergency continuity](architecture/GNSS_NAVIGATION_DECODER_AND_EMERGENCY_CONTINUITY.md)
- [State machines and protocols](STATE_MACHINES.md)
- [Developer guide](DEVELOPER_GUIDE.md)
- [Traceability matrix](TRACEABILITY_MATRIX.md)
- [Glossary](GLOSSARY.md)
- [Neural/GNSS research register](research/NEURAL_GNSS_RESEARCH_REGISTER.md)
- [System architecture](architecture/SYSTEM_ARCHITECTURE.md)
- [Numerical pipelines](computation/NUMERICAL_PIPELINES.md)
- [Dependencies and licenses](DEPENDENCIES_AND_LICENSES.md)
