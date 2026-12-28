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
| Fusion temporal diagnostics | analysis/fusion/FusionAnalysisEngine.kt, FusionModels.kt, FusionEnginePort.kt | FusionAnalysisEngineTest, FusionEnginePortTest, FusionPrimaryProcessingIntegrationTest, FusionSnapshotDisplayPolicyTest | [Fusion data contract](architecture/FUSION_LAB_DATA_CONTRACT.md), [Numerical pipelines](computation/NUMERICAL_PIPELINES.md) |
| Resilience and location publication | resilience/ package | ResilienceRuntimeTest, ResilienceFreshnessTest, ResilientLocationContractTest, SnapshotPublishGateTest | [Capability status](STATUS_AND_LIMITATIONS.md) |
| Navigation-message decoder / callback isolation | `resilience/ConstellationNavDecoder.kt`, `ResilienceRuntime.kt` | `NavDecoderPanelTest` (synthetic format/bit-offset fixtures), `NavigationMessageDiagnosticsTest` | [Decoder reference](architecture/GNSS_NAVIGATION_MESSAGE_DECODER_REFERENCE.md), [Runtime overview](architecture/GNSS_NAVIGATION_DECODER_AND_EMERGENCY_CONTINUITY.md), [Capability status](STATUS_AND_LIMITATIONS.md) |
| Bounded privacy-safe Internal Log | `resilience/InternalLogDetailsFormatter.kt`, `ui/MainActivity.kt` | `InternalLogDetailsFormatterTest` | [GNSS decoder and emergency continuity](architecture/GNSS_NAVIGATION_DECODER_AND_EMERGENCY_CONTINUITY.md) |
| Emergency relative step continuity | `resilience/EmergencyDeadReckoningProcess.kt`, `PedestrianDeadReckoning.kt`, `acquisition/service/ObservatoryService.kt` | `EmergencyDeadReckoningProcessTest`, `PedestrianDeadReckoningTest` | [State machines](STATE_MACHINES.md), [GNSS decoder and emergency continuity](architecture/GNSS_NAVIGATION_DECODER_AND_EMERGENCY_CONTINUITY.md) |
| Navigation-message Markdown Save/Share | `export/NavigationMessageDocument.kt`, `NavigationMessageDocumentActions.kt`, UI action wrapper | `NavigationMessageDocumentExporterTest` | [GNSS decoder and emergency continuity](architecture/GNSS_NAVIGATION_DECODER_AND_EMERGENCY_CONTINUITY.md), [Bounded export pipeline](EXPORT_PIPELINE.md) |
| Sky plot and separate signal spectrum | `ui/SkyDome3D.kt`, `ui/SkyPlotFullscreenDialog.kt`, `ui/MainActivity.kt`, `ui/SignalSpectrumPanel.kt`, `live/ObservedSkyState.kt` | `ObservedSkyStateTest` (geometry/null handling, histogram bands, constellation grouping, positive median and reported-zero counts); visual acceptance remains device/UI work | [GNSS decoder and emergency continuity](architecture/GNSS_NAVIGATION_DECODER_AND_EMERGENCY_CONTINUITY.md) |
| Export and report integrity | `export/ExportEngine.kt`, `export/GnssCorrelationSpool.kt`, `export/GnssDomainSnapshotJsonWriter.kt` | `ExportEngineTest`, `GnssCorrelationEngineTest`, `GnssDomainSnapshotJsonWriterTest`; target-device two-session archive parity/readback | [Bounded export pipeline](EXPORT_PIPELINE.md), [Data contracts](DATA_CONTRACTS.md), [System architecture](architecture/SYSTEM_ARCHITECTURE.md) |

## 2. Orbit and Neural Lab

| Concern | Implementation source | Representative tests | Documentation |
|---|---|---|---|
| OMM parsing and catalog ingestion | astronomy/OmmParser.kt, astronomy/catalog/OrbitCatalogIngestor.kt, RoomOrbitDataSource.kt | OmmParserTest, OrbitCatalogIngestorTest, OrbitCatalogMergePolicyTest | [Numerical pipelines](computation/NUMERICAL_PIPELINES.md) |
| Satellite identity mapping | astronomy/identity/ | GeometricIdentityMatcherTest, IdentityTableCsvTest, SatelliteIdentityResolverTest | [System architecture](architecture/SYSTEM_ARCHITECTURE.md) |
| Orbit propagation contract | propagation-contract/ | Sgp4Sdp4BackendContractTest | [ADR-001](adr/ADR-001-sgp4-sdp4-backend.md) |
| OrbitCore runtime bridge | orbitcore-bridge/ | OrbitCoreSgp4ReferenceVectorTest, OrbitCoreSgp4Sdp4BackendTest | [Build and validation](BUILD_AND_VALIDATION.md), [API reference](API_REFERENCE.md) |
| Orbit geometry/prediction | astronomy/prediction/, astronomy/frames/, astronomy/TopocentricCalculator.kt | SatellitePredictionUseCaseTest, PredictionFramePipelineTest, GroundTrackPassIntegrationTest | [Numerical pipelines](computation/NUMERICAL_PIPELINES.md) |
| Neural Lab CSV parser | neural-lab/.../GnssLoggerRawCsvParser.kt | GnssLoggerRawCsvParserTest | [Neural Lab](neural-lab/README.md), [Research register](research/NEURAL_GNSS_RESEARCH_REGISTER.md) |
| Neural Lab import DTOs | neural-lab-contracts/.../GnssLoggerImportModels.kt | GnssLoggerConstellationTest | [Data contracts](DATA_CONTRACTS.md) |
| GNSS ML policy seam | analysis/ml/GnssMlPolicy.kt | GnssMlPolicyTest | [Neural Lab](neural-lab/README.md), [Research register](research/NEURAL_GNSS_RESEARCH_REGISTER.md) |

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

The 2026-12-28 GNSS observability change adds the decoder, Internal Log, report, PDR, emergency-process and declared Android-glue fitness coverage listed above. Its fresh combined Gradle gate passed 797 JVM tests (app 765 with 3 skipped, OrbitCore bridge 13, Neural Lab 15, Neural Lab contracts 4), with zero failures and zero errors; `:propagation-contract:test` was `NO-SOURCE` and is not counted. `:app:assemblePrimaryDebug` and `:app:lintPrimaryDebug` completed successfully. Lint reported 58 findings (53 warnings, 5 hints, 0 errors). The built debug APK was 13,336,082 bytes with SHA-256 `C77127836903DAE3BA61DBD79056EB8FB1DF51EE0C8F46180E7F75A68D49237E`; it remains a debug-only artifact. The historical 2026-12-06 export/device evidence above is a separate source snapshot.

Update this matrix whenever a new module, contract or test suite is added or a capability is promoted.
