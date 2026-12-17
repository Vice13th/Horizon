# Source-to-test-to-documentation traceability

This matrix is a navigation aid for code review and change impact analysis. A test passing validates only the behavior asserted by that test; it does not imply device or scientific acceptance.

## 1. Application and domain

| Concern | Implementation source | Representative tests | Documentation |
|---|---|---|---|
| App composition and source wiring | HorizonApplication.kt, core/di/HorizonContainer.kt | HorizonEngineRegistryTest, module-specific tests | [System architecture](architecture/SYSTEM_ARCHITECTURE.md), [API reference](API_REFERENCE.md) |
| Acquisition source contract | acquisition/base/ObservationSource.kt; GNSS/sensor/cellular/Wi-Fi/BLE source files | SensorObservationSourceTest, GnssEventTimestampTest, RadioScanStateClassifierTest | [Data contracts](DATA_CONTRACTS.md) |
| Foreground service and session start/stop | acquisition/service/ObservatoryService.kt, ObservatoryServiceStartPolicy.kt, domain/model/SessionState.kt | ObservatoryServiceStartPolicyTest, SessionStateMachineTest, SourceShutdownTest, SessionWriterGateTest, SessionIntegrityFinalizerTest | [State machines](STATE_MACHINES.md) |
| Pending STOP, start deferral and per-type panel snapshots | acquisition/service/ObservatoryService.kt, ObservatoryServiceStartPolicy.kt, storage/room/ObservationDao.kt, analysis/SessionAnalysisCoordinator.kt | ObservatoryServiceStartPolicyTest, SessionAnalysisCoordinatorTest, PanelScopePolicyTest, ObservationDaoRecentSnapshotInstrumentedTest | [Build and validation](BUILD_AND_VALIDATION.md), [session reliability verification](verification/SESSION_RELIABILITY_FIX_2026-12-17.md) |
| Durable persistence queue | storage/queue/ObservationPersistenceQueue.kt, storage/repository/SessionRepositoryImpl.kt, Room DAOs | ObservationPersistenceQueueInstrumentedTest, SessionFinalizationTransactionInstrumentedTest | [Data contracts](DATA_CONTRACTS.md), [Developer guide](DEVELOPER_GUIDE.md) |
| Bounded sensor collection and Room draining | acquisition/service/ObservationFlowBatching.kt, acquisition/service/ObservatoryService.kt, storage/queue/ObservationPersistenceQueue.kt, storage/room/ObservationDao.kt, storage/room/PendingObservationDao.kt | ObservationFlowBatchingTest, SensorObservationSourceTest, ObservationPersistenceQueueInstrumentedTest | [Data contracts](DATA_CONTRACTS.md), [State machines](STATE_MACHINES.md), [Build and validation](BUILD_AND_VALIDATION.md) |
| Room schema/migrations | storage/entity/Entities.kt, storage/room/AppDatabase.kt, app/schemas/ | OrbitCatalogMigrationTest, OrbitCatalogMigrationSmokeInstrumentedTest, repository instrumentation tests | [Data contracts](DATA_CONTRACTS.md) |
| Session analysis | analysis/SessionAnalysisEngine.kt, SessionAnalysisCoordinator.kt | SessionAnalysisEngineTest, SessionAnalysisCoordinatorTest, SessionAnalysisExecutionStatePolicyTest | [API reference](API_REFERENCE.md) |
| GPS raw clock/measurement join | analysis/gnss/GpsRawObservationAdapter.kt, GpsPseudorangeDeriver.kt | GpsRawObservationAdapterTest, GpsPseudorangeDeriverTest, GpsClockStabilityGateTest | [Numerical pipelines](computation/NUMERICAL_PIPELINES.md), [Data contracts](DATA_CONTRACTS.md) |
| SPP/WLS solver | analysis/gnss/SppWlsBaseline.kt | SppWlsBaselineTest, SppWlsQrStabilityTest | [SPP/WLS baseline](architecture/GNSS_SPP_WLS_BASELINE.md) |
| Fusion temporal diagnostics | analysis/fusion/FusionAnalysisEngine.kt, FusionModels.kt, FusionEnginePort.kt | FusionAnalysisEngineTest, FusionEnginePortTest, FusionPrimaryProcessingIntegrationTest, FusionSnapshotDisplayPolicyTest | [Fusion data contract](architecture/FUSION_LAB_DATA_CONTRACT.md), [Numerical pipelines](computation/NUMERICAL_PIPELINES.md) |
| Fusion snapshot telemetry and temporal exclusions | analysis/fusion/FusionModels.kt, FusionAnalysisEngine.kt; UI `GnssHealthScreen.kt` | FusionAnalysisEngineTest | [Live GNSS device verification](verification/LIVE_GNSS_CAPTURE_2026-12-13.md), [Numerical pipelines](computation/NUMERICAL_PIPELINES.md) |
| GNSS health, named constellations and local decision log | ui/GnssHealthScreen.kt, GnssAssistantDecisionLog.kt, MainActivity.kt, live/SkyDomeStyle.kt | GnssAssistantDecisionLogTest, SkyDomeStyleTest; connected app smoke and 2026-12-17 live audit | [GNSS signal quality research](research/GNSS_SIGNAL_QUALITY_AND_ANOMALY_DETECTION.md), [Live GNSS device verification](verification/LIVE_GNSS_CAPTURE_2026-12-13.md), [Live application audit](verification/LIVE_APP_AUDIT_2026-12-17.md) |
| Sky-dome rotation policy | ui/SkyDome3D.kt, SkyDomeRotationPolicy.kt | SkyDomeRotationPolicyTest, SkyProjectionTest; connected UI smoke | [Capability status](STATUS_AND_LIMITATIONS.md) |
| Responsive session-control action layout | ui/MainActivity.kt, ui/UiLayoutPolicy.kt | UiLayoutPolicyTest | [Capability status](STATUS_AND_LIMITATIONS.md), [Build and validation](BUILD_AND_VALIDATION.md) |
| Closed-session deletion | storage/room/SessionDao.kt, storage/repository/SessionRepositoryImpl.kt, ui/MainActivity.kt | SessionDeletionInstrumentedTest | [State machines](STATE_MACHINES.md), [Developer guide](DEVELOPER_GUIDE.md) |
| Resilience and location publication | resilience/ package | ResilienceRuntimeTest, ResilienceFreshnessTest, ResilientLocationContractTest, SnapshotPublishGateTest | [Capability status](STATUS_AND_LIMITATIONS.md) |
| Export and report integrity | `export/ExportEngine.kt`, `export/GnssCorrelationSpool.kt`, `export/GnssDomainSnapshotJsonWriter.kt` | `ExportEngineTest`, `StreamingJsonArrayWriterTest`, `GnssCorrelationEngineTest`, `GnssDomainSnapshotJsonWriterTest`; target-device two-session archive parity/readback | [Bounded export pipeline](EXPORT_PIPELINE.md), [Data contracts](DATA_CONTRACTS.md), [System architecture](architecture/SYSTEM_ARCHITECTURE.md) |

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

The session reliability change at `2a4b0570f10b6548ac4fd1658b04c765f08298f8` has passing focused JVM tests and five passing Room instrumentation tests on Samsung SM-A075F / Android 17, as reported by the issue worktree owner. Primary Debug assembly succeeded and the APK hash is recorded in the [verification receipt](verification/SESSION_RELIABILITY_FIX_2026-12-17.md) and [machine-readable artifact](../artifacts/session-reliability-fix-2026-12-17.json). A post-fix manual >1-minute session and rapid start/stop/restart remain unverified after ADB disconnected. The separate Dec 17 live UI audit predates this change.

The 2026-12-06 alpha.2 public-source gate passed 756 JVM tests across four suites/tasks: app 724 (3 skipped), OrbitCore bridge 13, Neural Lab 15 and Neural Lab contracts 4; zero failures and zero errors. The propagation-contract task was NO-SOURCE and is not counted. The APK assembled and lint completed with 57 findings (53 warnings, 4 hints, 0 errors). Separately, TSK-039 target-device acceptance covered two persisted sessions (84,970 and 145,550 observations): exact GNSS snapshot parity, 13/13 member checksums, ZIP CRC, SQLite integrity and contiguous sequence checks passed. See [Bounded export pipeline](EXPORT_PIPELINE.md) for metrics and limits.

The source-sync evidence recorded on 2026-12-06 reports 751 JVM tests across four Gradle test tasks: app 719 (3 skipped), OrbitCore bridge 13, Neural Lab 15 and Neural Lab contracts 4; zero failures and zero errors. The propagation-contract test task is NO-SOURCE and is not counted.

The same evidence records:
- repository quality script PASS;
- 39 Markdown files and 104 relative links checked with no broken links;
- app debug APK assembly success;
- ESP32 Arduino compile and image-info validation success;
- CMake host protocol tests passed in Debug on MSVC (CTest 1/1, 8 test groups); at that source baseline, Release failed because NDEBUG disabled assert-based checks under warnings-as-errors.

Follow-up validation on 2026-12-13 replaced the host test's `assert` checks with always-on checks and passed CMake build plus CTest 1/1 in both Debug and Release using MSVC 19.44.35229.0. This supersedes the earlier Release limitation; it does not establish hardware behavior.

Fresh 2026-12-13 verification passed 765 JVM tests, connected Android instrumentation (39 passed, 2 migration tests skipped), Android lint, Primary Debug APK build/install/hash parity, and firmware host CTest 1/1. A separate live session on SM-A075F persisted 5,289 rows and reconciled all attempted GNSS raw/clock/status/navigation rows; ZIP CRC, member checksums and SQLite checks passed. The same capture exposed 78.98% sensor callback rejection and cross-stream source-time regressions. See [the full device receipt](verification/LIVE_GNSS_CAPTURE_2026-12-13.md); this is not independent PVT/accuracy validation.

The subsequent bounded sensor persistence patch passed five focused JVM tests (two collector-batching tests and three sensor-source tests) and six Room queue instrumentation tests on SM-A075F / Android 17, including a 130-row multi-page drain, ordering and rollback checks. The Primary Debug APK assembled with SHA-256 `42F1542342A93DE981E0A5A14F873FF907F0497D9CF7CD73C20483A555BEF540`. This is not a post-change live sensor-capture result; callback-loss reduction remains unverified. The app launch/smoke attempt was blocked by a Telegram biometric prompt on the handset.

Not included in those 751 JVM tests:
- Android instrumentation tests under app/src/androidTest;
- physical phone/board OTG acceptance;
- actual board flashing;
- raw-GNSS-to-PVT independent-truth validation;
- neural model training/inference/generalization;
- production signing or release acceptance.

Update this matrix whenever a new module, contract or test suite is added or a capability is promoted.
