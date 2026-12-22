# Capability status and limitations

**Status snapshot:** public source version `2.0.0-alpha.2` (versionCode 3), reviewed 2026-12-13 against the current draft PR source. Export implementation and evidence: [Bounded export pipeline](EXPORT_PIPELINE.md). Current build and handset evidence is recorded in the [2026-12-13 GNSS workstream validation receipt](GNSS_WORKSTREAM_VALIDATION_2026-12-13.md) and the [Fusion/Neural Observatory handoff](HANDOFF_FUSION_NEURAL_OBSERVATORY_2026-12-13.md).

**Current scope:** the Android app must acquire and analyze phone-native GNSS independently of any external board. ESP32/Arduino, USB-Host and microcontroller protocol work are deferred to a future phase and are not prerequisites for GNSS signal monitoring, orbit visualization or numerical analysis.

| Capability | Status in this source | What is actually supported | What must not be claimed |
|---|---|---|---|
| Android observation app | Implemented | Kotlin/Compose UI, session lifecycle, acquisition sources, Room persistence, export | Universal sensor/radio availability |
| Raw GNSS capture | Implemented, device-dependent | Android measurement/status/navigation callbacks and clock context | Complete navigation decoding or independent PVT |
| Android GNSS assistance request | Not implemented by design | Horizon records observations exposed by Android's native GNSS APIs and does not issue provider assistance commands | Horizon-managed PSDS/A-GNSS refresh, assistance-data download or delivery confirmation |
| Receiver AGC telemetry | Implemented, device/API-dependent | Bounded Android-reported event-level or legacy measurement-level AGC samples, when exposed by the receiver | A Horizon control to raise RF gain; AGC samples do not prove improved signal reception or positioning |
| GNSS observatory panels | Implemented, observation-dependent | Live/recorded 2D azimuth/elevation plot, expandable drag-orbit 3D observed-sky view, signal-quality and geometry summaries, constellation groups, freshness/AGE, and explicit unavailable states | Predicted satellite geometry, calibrated signal quality, DOP, or a new position estimate |
| Local Sensor, Cellular, and Timeline summaries | Implemented, bounded to displayed/persisted rows | Recorded sensor types/values, cellular technology and modem-reported measurements, plus timeline counts and monotonic timestamp coverage | New acquisition, missing-value substitution, causal diagnosis, signal-health judgment, or calibrated freshness |
| Internal decision log | Implemented, persisted-event bounded | Newest 200 `SYSTEM_EVENT`/`ERROR_EVENT` rows queried independently of the 512-row analysis window; recorded resilience states, transitions, trust actions and reason-code counts | Causal explanations, location/source identifiers, or a claim that diagnostic states establish spoofing/jamming |
| GNSS callback delivery | Bounded batching; two live trials and controlled storage stress passed | 512-row channel; 1,142/1,142 live GNSS rows and 1,600/1,600 controlled raw rows | Universal losslessness or full-service high-load proof; historical upstream loss remains recorded |
| Galileo I/NAV and CED | Diagnostic implementation | Nominal words, CRC-24Q, typed words 1-4, bounded grouping | Authentication, full constellation coverage or qualified live ephemeris |
| Galileo ECEF and clock | Numerical and historical external screening | Reference-week propagation; 4,616 RINEX/SP3 comparisons | Fully aligned SISRE, absolute GST, signal-specific BGD or live PVT |
| GST week resolution | Implemented, isolated; synthetic CRC-qualified word-5/word-6 association | Integer week/TOW resolution when caller supplies inclusive GST bounds; historical I/NAV association by session/SVID/120 s window/equal TOW | Independently validated live GST bounds, GGTO, receiver timing uncertainty, real-word replay or live PVT |
| GNSS identity discovery | Implemented | Android constellation code and documented SVID range resolution; stable unknown fallback; GLONASS FCN convention retained only as an unverified hint; grouped GNSS screen and observed diagnostic export summaries | Device-specific mapping qualification or identity inferred from carrier frequency |
| Navigation callback telemetry | Implemented, diagnostic/export integration | Session/type/SVID counts, receiver parity vs Galileo CRC counts, observed word types, timestamp-span arrival rate; bounded incremental export summary | Completeness claims, OSNMA authentication or decoded non-Galileo navigation words |
| Android TimeOffset | Software contract verified | Additive API/HAL convention, synthetic and 117 public nonzero GPS rows | Independent physical sign calibration |
| GNSS session export | Implemented; target-device parity verified | 256-row keyset reads, private SQLite spool, streamed JSON/CSV and verified archive for two preserved sessions | Recovery of pre-Room rejected callbacks, formal worst-case memory bound or complete raw-to-PVT truth |
| GPS L1 C/A pseudorange | Implemented diagnostic path | Exact event-key clock/measurement join, timing checks, reason-coded abstention, optional Full ISB | Multi-constellation range processing or complete uncertainty |
| SPP/WLS | Implemented, isolated numerical core | Single-epoch WLS from supplied ranges and satellite ECEF; QR/SVD checks; one clock bias per active constellation; synthetic K=1/2/3 tests | Live GNSS position, DOP/covariance, integrity or ground-truth accuracy |
| Diagnostic SPP bridge | Implemented, isolated | Single-constellation time/frame/source/epoch-age/uncertainty checks and reason-coded abstention before WLS | Live session wiring, time-scale conversion, ephemeris trust or surveyed accuracy |
| Galileo broadcast ECEF-to-ENU | Implemented, diagnostic/isolated | Existing reference-week broadcast propagation plus WGS-84 observer ENU, range and angles; range-rate unavailable | Absolute GST anchoring, signal corrections, independent capture validation or receiver position |
| Fusion | Implemented diagnostics | Time-based associations, source freshness, robust MAD deviation candidates; topology dashboard shows at most 12 edges and distinguishes UI display omissions from engine-capped omissions | ESKF, factor graph, shared physical state or causal fault diagnosis; the UI cap is not a quality or completeness claim |
| Orbit catalog and prediction | Implemented, gated by data/identity/backend | Explicit catalog ingestion, SGP4/SDP4 bridge, observer-relative geometry | Measured satellite range or guaranteed propagation accuracy for all inputs |
| Fusion + Neural Decision observatory | Integrated, diagnostics/advisory only | One Fusion workspace with committed-window tensor, separate labeled decision/accuracy/error panels, and local aggregate-only GNSSLogger intake | Active neural inference, NLOS classification, model accuracy or numeric error bounds |
| GNSS ML policy seam | Guarded contract only | Model identity, feature-spec, shape, missing-mask, finite-output, uncertainty and confidence checks | Packaged runtime/weights, calibrated inference or applied pseudorange correction |
| Private autoencoder research | Research-only, not in repo | Private offline feature-reconstruction experiment exists in local research records | Public model release, NLOS detection, positioning gain or Android deployment |
| Android USB Host / ESP32 serial | Source implementation present | CP210x transport, protocol codec/controller and firmware | Physical OTG acceptance without device-level RX/TX test |
| ESP32 firmware | Source and compile evidence | HELLO/CAPABILITIES, PING/PONG, HEARTBEAT, ERROR; command rejection | General-purpose peripheral control |
| ESP32 host protocol tests | Verified in Debug | MSVC build and CTest 1/1; eight codec/stream/sequence test groups | Release-config test harness is not currently valid because NDEBUG disables assert checks |
| ESP32 Wi-Fi SoftAP | Optional build-time behavior | Starts only with a valid local password in `secrets.h` | Always-on AP or tested RF behavior |
| Arduino Uno bridge | Separate firmware target | Independent sketch source | Same protocol/feature set as ESP32 unless separately verified |
| Production release | Not established | Debug APK build evidence | Production signing, store readiness or release qualification |

## Important numerical limits

- GPS pseudorange derivation supports GPS L1 C/A only.
- Android, the receiver firmware or the carrier may independently manage cached assistance data. Horizon neither requests nor manages that data and does not infer its availability or use. Native assistance does not add Galileo/BeiDou/GLONASS pseudorange or PVT support in Horizon.
- Android exposes receiver-reported AGC telemetry but no public GNSS API for Horizon to command or boost RF gain. The receiver manages its own gain; AGC readings are diagnostic evidence only and must not be presented as a gain control or a direct measure of positioning quality.
- SPP/WLS numerical core uses three position unknowns plus one receiver-clock state per active constellation; upstream time-scale/bias compatibility is not established by that model. The diagnostic bridge remains single-constellation.
- The WLS solver does not emit a covariance matrix or DOP.
- Fusion's 500 ms association tolerance, source freshness windows and 3.5 MAD-scaled threshold are configurable diagnostics, not calibrated physical limits.
- Orbit identity mapping is not guessed; without a valid identity table, records can remain unmatched.
- Neural reconstruction residual is not an anomaly probability or positioning error.

## Acceptance gates still open

1. Complete and independently validate the raw-GNSS → ephemeris → satellite state → correction → SPP/PVT pipeline.
2. Replay against independent truth with documented device/route splits and full error/availability metrics.
3. **Deferred:** qualify USB OTG end-to-end on each target phone/board combination. This is future microcontroller work, not a current standalone-app acceptance gate.
4. **Deferred:** verify the ESP32 host protocol harness in Release mode and resolve its assert/NDEBUG interaction. No current GNSS or orbit workflow may depend on this future hardware path.
5. Complete neural dataset licensing/provenance, label quality, grouped splits, calibration, OOD and cross-device evaluation before model distribution or deployment.
6. Complete a matched, high-load full-service/HAL backpressure trial. Historical rejection is upstream of export; newer live and controlled storage trials passed. [Evidence](GNSS_EXTERNAL_VALIDATION_CHECKPOINT_2026-12-09.md).
7. Run Android instrumentation and deliberate cancellation/I/O/SQLite/disk-full fault injection for the export path.
8. Complete release signing, migration, privacy/security and supported-Android-version acceptance.
9. Establish a real Galileo GST epoch anchor, validate word association against independently decoded captures, quantify receiver timing uncertainty and GGTO, and replay rollover/loss/reordering cases. An earlier 2026-12-13 diagnostic window reported zero raw measurement rows and repeated empty Android `GnssMeasurements[0]` callbacks. A separate later 47-second smoke session on the same handset reported GNSS available and multiple provider SVs; neither observation establishes positioning accuracy or an independently trusted GST anchor. See the [GST technical handoff](HANDOFF_GST_WEEK_RESOLUTION_2026-12-13.md) and [latest validation receipt](GNSS_WORKSTREAM_VALIDATION_2026-12-13.md).

See [Numerical pipelines](computation/NUMERICAL_PIPELINES.md), [Neural Lab](neural-lab/README.md), [Bounded export pipeline](EXPORT_PIPELINE.md) and [Build and validation](BUILD_AND_VALIDATION.md).

## USB attach and automatic launch boundary

The Android manifest declares USB Host as optional but the app currently exposes only the normal MAIN/LAUNCHER activity. There is no USB_DEVICE_ATTACHED intent filter or device-filter metadata. Plugging in the ESP32/CP210x board therefore does not auto-launch Horizon in this source snapshot. The user must open the app, scan for the supported VID/PID, grant Android USB permission and connect. See [State machines and protocols](STATE_MACHINES.md).
