# Source-to-test-to-documentation traceability

This matrix is a navigation aid for code review and change impact analysis. A test passing validates only the behavior asserted by that test; it does not imply device or scientific acceptance.

## 1. Application and domain

| Concern | Implementation source | Representative tests | Documentation |
|---|---|---|---|
| App composition and source wiring | HorizonApplication.kt, core/di/HorizonContainer.kt | HorizonEngineRegistryTest, module-specific tests | [System architecture](architecture/SYSTEM_ARCHITECTURE.md), [API reference](API_REFERENCE.md) |
| Acquisition source contract | acquisition/base/ObservationSource.kt; GNSS/sensor/cellular/Wi-Fi/BLE source files | SensorObservationSourceTest, GnssEventTimestampTest, RadioScanStateClassifierTest | [Data contracts](DATA_CONTRACTS.md) |
| Foreground service and session start/stop | acquisition/service/ObservatoryService.kt, ObservatoryServiceStartPolicy.kt, domain/model/SessionState.kt | ObservatoryServiceStartPolicyTest, SessionStateMachineTest, SourceShutdownTest, SessionWriterGateTest, SessionIntegrityFinalizerTest | [State machines](STATE_MACHINES.md) |
| Durable persistence queue | storage/queue/ObservationPersistenceQueue.kt, storage/repository/SessionRepositoryImpl.kt, Room DAOs | ObservationPersistenceQueueInstrumentedTest, SessionFinalizationTransactionInstrumentedTest | [Data contracts](DATA_CONTRACTS.md), [Developer guide](DEVELOPER_GUIDE.md) |
| Room schema/migrations | storage/entity/Entities.kt, storage/room/AppDatabase.kt, app/schemas/ | OrbitCatalogMigrationTest, OrbitCatalogMigrationSmokeInstrumentedTest, repository instrumentation tests | [Data contracts](DATA_CONTRACTS.md) |
| Session analysis | analysis/SessionAnalysisEngine.kt, SessionAnalysisCoordinator.kt | SessionAnalysisEngineTest, SessionAnalysisCoordinatorTest, SessionAnalysisExecutionStatePolicyTest | [API reference](API_REFERENCE.md) |
| GPS raw clock/measurement join | analysis/gnss/GpsRawObservationAdapter.kt, GpsPseudorangeDeriver.kt | GpsRawObservationAdapterTest, GpsPseudorangeDeriverTest, GpsClockStabilityGateTest | [Numerical pipelines](computation/NUMERICAL_PIPELINES.md), [Data contracts](DATA_CONTRACTS.md) |
| SPP/WLS solver | analysis/gnss/SppWlsBaseline.kt | SppWlsBaselineTest, SppWlsQrStabilityTest | [SPP/WLS baseline](architecture/GNSS_SPP_WLS_BASELINE.md) |
| Diagnostic SPP input validation | analysis/gnss/DiagnosticSppBridge.kt | DiagnosticSppBridgeTest | [Numerical pipelines](computation/NUMERICAL_PIPELINES.md) |
| Dynamic per-constellation WLS clocks | analysis/gnss/SppWlsBaseline.kt | SppWlsBaselineTest (K=1/2/3, minimum count and redundancy) | [Numerical pipelines](computation/NUMERICAL_PIPELINES.md), [data contracts](DATA_CONTRACTS.md) |
| Broadcast Galileo ECEF-to-ENU geometry | analysis/gnss/EphemerisToEcefEnuCalculator.kt; astronomy/CoordinateTransforms.kt | EphemerisToEcefEnuCalculatorTest | [API reference](API_REFERENCE.md) |
| Galileo IOD/time discontinuity diagnostics | analysis/gnss/GalileoBroadcastSequenceDiagnostics.kt | GalileoBroadcastSequenceDiagnosticsTest | [API reference](API_REFERENCE.md) |
| Navigation callback telemetry | analysis/gnss/GnssNavigationMessageTelemetry.kt | GnssNavigationMessageTelemetryTest | [API reference](API_REFERENCE.md) |
| Fusion temporal diagnostics | analysis/fusion/FusionAnalysisEngine.kt, FusionModels.kt, FusionEnginePort.kt | FusionAnalysisEngineTest, FusionEnginePortTest, FusionPrimaryProcessingIntegrationTest, FusionSnapshotDisplayPolicyTest | [Fusion data contract](architecture/FUSION_LAB_DATA_CONTRACT.md), [Numerical pipelines](computation/NUMERICAL_PIPELINES.md) |
| Resilience and location publication | resilience/ package | ResilienceRuntimeTest, ResilienceFreshnessTest, ResilientLocationContractTest, SnapshotPublishGateTest | [Capability status](STATUS_AND_LIMITATIONS.md) |
| Export and report integrity | `export/ExportEngine.kt`, `export/GnssCorrelationSpool.kt`, `export/GnssDomainSnapshotJsonWriter.kt` | `ExportEngineTest`, `GnssCorrelationEngineTest`, `GnssDomainSnapshotJsonWriterTest`; target-device two-session archive parity/readback | [Bounded export pipeline](EXPORT_PIPELINE.md), [Data contracts](DATA_CONTRACTS.md), [System architecture](architecture/SYSTEM_ARCHITECTURE.md) |

## 1a. Galileo and acquisition validation

| Concern | Implementation | Tests / evidence |
|---|---|---|
| GNSS batching and durable drain | GnssBatching.kt, GnssObservationSource.kt, ObservatoryService.kt, PendingObservationDao.kt | GnssBatchingTest, ObservationPersistenceQueueInstrumentedTest, GnssDurableStressInstrumentedTest; two live trials |
| I/NAV, CRC and CED | GnssNavigationMessageDecoder.kt, GalileoCedAssembler.kt | GnssNavigationMessageDecoderTest, GalileoCedAssemblerTest; handset replay |
| GST week and I/NAV timing association | GstWeekResolver.kt, GnssNavigationMessageDecoder.kt (`GstNavigationAssembler`) | GstWeekResolverTest; GnssNavigationMessageDecoderTest synthetic CRC/page-association tests | [GST checkpoint](GST_WEEK_RESOLUTION_CHECKPOINT_2026-12-12.md), [technical handoff](HANDOFF_GST_WEEK_RESOLUTION_2026-12-13.md); independent anchor and real replay open |
| ECEF and clock | GalileoSatellitePropagator.kt | GalileoSatellitePropagatorTest; public RINEX/SP3 replay |
| TimeOffset | GpsPseudorangeDeriver.kt | AndroidTimeOffsetContractTest; public nonzero fixture |

[External validation](GNSS_EXTERNAL_VALIDATION_CHECKPOINT_2026-12-09.md).

## 2. Orbit and Neural Lab

| Concern | Implementation source | Representative tests | Documentation |
|---|---|---|---|
| OMM parsing and catalog ingestion | astronomy/OmmParser.kt, astronomy/catalog/OrbitCatalogIngestor.kt, RoomOrbitDataSource.kt | OmmParserTest, OrbitCatalogIngestorTest, OrbitCatalogMergePolicyTest | [Numerical pipelines](computation/NUMERICAL_PIPELINES.md) |
| Satellite identity mapping | astronomy/identity/ | GeometricIdentityMatcherTest, IdentityTableCsvTest, SatelliteIdentityResolverTest, GnssConstellationRegistryTest | [System architecture](architecture/SYSTEM_ARCHITECTURE.md), [API reference](API_REFERENCE.md) |
| Raw GNSS identity resolution and unknown-signal discovery | astronomy/identity/GnssConstellationRegistry.kt | GnssConstellationRegistryTest | [API reference](API_REFERENCE.md), [master-prompt execution plan](HORIZON_MASTER_PROMPT_EXECUTION_PLAN.md) |
| Orbit propagation contract | propagation-contract/ | Sgp4Sdp4BackendContractTest | [ADR-001](adr/ADR-001-sgp4-sdp4-backend.md) |
| OrbitCore runtime bridge | orbitcore-bridge/ | OrbitCoreSgp4ReferenceVectorTest, OrbitCoreSgp4Sdp4BackendTest | [Build and validation](BUILD_AND_VALIDATION.md), [API reference](API_REFERENCE.md) |
| Orbit geometry/prediction | astronomy/prediction/, astronomy/frames/, astronomy/TopocentricCalculator.kt | SatellitePredictionUseCaseTest, PredictionFramePipelineTest, GroundTrackPassIntegrationTest | [Numerical pipelines](computation/NUMERICAL_PIPELINES.md) |
| Neural Lab CSV parser | neural-lab/.../GnssLoggerRawCsvParser.kt | GnssLoggerRawCsvParserTest | [Neural Lab](neural-lab/README.md), [Research register](research/NEURAL_GNSS_RESEARCH_REGISTER.md) |
| Neural Lab import DTOs | neural-lab-contracts/.../GnssLoggerImportModels.kt | GnssLoggerConstellationTest | [Data contracts](DATA_CONTRACTS.md) |
| GNSS ML policy seam | analysis/ml/GnssMlPolicy.kt | GnssMlPolicyTest | [Neural Lab](neural-lab/README.md), [Research register](research/NEURAL_GNSS_RESEARCH_REGISTER.md) |
| Fusion decision tensor and advisory | analysis/ml/FusionDecisionTensor.kt | FusionDecisionTensorTest | [Fusion data contract](architecture/FUSION_LAB_DATA_CONTRACT.md), [Neural Lab](neural-lab/README.md) |
| Local Sensor, Cellular and Timeline summaries | ui/LocalTelemetryPanelModel.kt, ui/gnss/ | LocalTelemetryPanelModelTest, screen tests | [Local telemetry panels](LOCAL_TELEMETRY_PANELS.md) |
| GNSS observed-data diagnostics and decision log | export/GnssObservedDiagnostics.kt, ui/DecisionLogFormatter.kt | GnssObservedDiagnosticsTest, DecisionLogFormatterTest | [API reference](API_REFERENCE.md), [capability status](STATUS_AND_LIMITATIONS.md) |

## 3. Firmware and transport

| Concern | Implementation source | Representative tests | Documentation |
|---|---|---|---|
| Android USB transport | UsbSerialTransport.kt, MicrocontrollerTransport.kt | MicrocontrollerControllerTest | [Android–ESP32 architecture](architecture/ANDROID_ESP32_SYSTEM_ARCHITECTURE.md), [State machines](STATE_MACHINES.md) |
| Kotlin frame codec and sequence tracker | MicrocontrollerProtocol.kt | MicrocontrollerProtocolTest | [State machines](STATE_MACHINES.md) |
| Controller handshake/heartbeat | MicrocontrollerController.kt | MicrocontrollerControllerTest | [State machines](STATE_MACHINES.md) |
| ESP32 C++ frame codec | firmware/esp32-horizon-coprocessor/protocol/FrameCodec.cpp | firmware/tests/host/FrameCodecTest.cpp (8 test groups) | [Firmware README](../firmware/README.md), [Developer guide](DEVELOPER_GUIDE.md) |
| Arduino Uno bridge | firmware/HorizonUnoBridge/ | No shared ESP32 codec equivalence is assumed | [Firmware README](../firmware/README.md) |

## 4. Verification evidence and exclusions

The 2026-12-06 alpha.2 public-source gate passed 756 JVM tests across four suites/tasks: app 724 (3 skipped), OrbitCore bridge 13, Neural Lab 15 and Neural Lab contracts 4; zero failures and zero errors. The propagation-contract task was NO-SOURCE and is not counted. The APK assembled and lint completed with 57 findings (53 warnings, 4 hints, 0 errors). Separately, TSK-039 target-device acceptance covered two persisted sessions (84,970 and 145,550 observations): exact GNSS snapshot parity, 13/13 member checksums, ZIP CRC, SQLite integrity and contiguous sequence checks passed. See [Bounded export pipeline](EXPORT_PIPELINE.md) for metrics and limits.

The source-sync evidence recorded on 2026-12-06 reports 751 JVM tests across four Gradle test tasks: app 719 (3 skipped), OrbitCore bridge 13, Neural Lab 15 and Neural Lab contracts 4; zero failures and zero errors. The propagation-contract test task is NO-SOURCE and is not counted.

The same evidence records:
- repository quality script PASS;
- 39 Markdown files and 104 relative links checked with no broken links;
- app debug APK assembly success;
- ESP32 Arduino compile and image-info validation success;
- CMake host protocol tests passed in Debug on MSVC (CTest 1/1, 8 test groups); Release configuration currently fails because NDEBUG disables assert-based checks under warnings-as-errors.

Not included in those 751 JVM tests:
- Android instrumentation tests under app/src/androidTest;
- physical phone/board OTG acceptance;
- actual board flashing;
- raw-GNSS-to-PVT independent-truth validation;
- neural model training/inference/generalization;
- production signing or release acceptance.

Update this matrix whenever a new module, contract or test suite is added or a capability is promoted.
