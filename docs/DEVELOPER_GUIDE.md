# Developer guide — clean setup, build, tests and release discipline

Run all commands from the repository root. This guide describes the checked-in source and the evidence categories used by the project.

## 1. Toolchain

| Component | Current project setting |
|---|---|
| JDK | 17 |
| Android compile SDK | 36 |
| Android target SDK | 36 |
| Android minimum SDK | 26 |
| Kotlin/JVM target | 17 |
| Gradle wrapper | 8.11.1 |
| Android app version | 2.0.0-alpha.2, versionCode 3 (development alpha; no production signing) |
| ESP32 board target used for compile evidence | esp32:esp32:esp32 |
| C++ host protocol test standard | C++17 |

The repository includes a Gradle wrapper. Dependency resolution may need network access.

## 2. Windows setup

1. Install JDK 17 and Android SDK platform/build tools 36.
2. Set ANDROID_SDK_ROOT or ANDROID_HOME.
3. Run the checked-in environment helper:

~~~powershell
.\scripts\SETUP_LOCAL_ENV_WINDOWS.ps1
~~~

If the SDK is absent and you explicitly want the script to bootstrap it:

~~~powershell
.\scripts\SETUP_LOCAL_ENV_WINDOWS.ps1 -InstallMissingSdk
~~~

The script writes machine-specific local.properties. This file is local configuration and must not be committed.

The project also includes scripts/BOOTSTRAP_GRADLE_WINDOWS.ps1, which bootstraps the pinned Gradle 8.11.1 distribution and verifies its SHA-256 before use. The normal Gradle wrapper remains the preferred project entry point.

## 3. Android build and test commands

### Unit tests

Windows PowerShell:

~~~powershell
.\gradlew.bat :app:testPrimaryDebugUnitTest :propagation-contract:test :orbitcore-bridge:testDebugUnitTest :neural-lab-contracts:test :neural-lab:testDebugUnitTest --no-daemon --max-workers=1 --no-parallel --console=plain
~~~

Linux/macOS:

~~~shell
./gradlew :app:testPrimaryDebugUnitTest :propagation-contract:test :orbitcore-bridge:testDebugUnitTest :neural-lab-contracts:test :neural-lab:testDebugUnitTest --no-daemon --max-workers=1 --no-parallel --console=plain
~~~

The :propagation-contract:test task is currently NO-SOURCE. Do not count it as a passing suite. The :orbitcore-v2 module has no dedicated test source directory in the current snapshot; propagation behavior is exercised through app/bridge contract and reference-vector tests.

### Debug APK

~~~powershell
.\gradlew.bat :app:assemblePrimaryDebug --no-daemon --max-workers=1 --no-parallel
~~~

Output:

app/build/outputs/apk/primary/debug/app-primary-debug.apk

Application IDs:
- debug: horizon.observatory.v2.debug;
- release: horizon.observatory.v2.

A debug-signed APK is for development/testing. It is not a production release.

### Instrumentation tests

The app contains Android instrumentation tests under app/src/androidTest. They require a configured emulator or physical Android device and are not included in the JVM unit-test total. Confirm the generated connected-device task with:

~~~shell
./gradlew :app:tasks --all
~~~

Do not claim device-level validation from a successful JVM test run.

### Bounded live GNSS validation

For an authorized physical-device capture, verify fine-location permission and Android Location are enabled, keep the app foregrounded, start a short session from Overview, inspect GNSS Health, and explicitly stop. Wait for `COMPLETED` before exporting. Keep Location Continuity off unless it is the subject of the test. Verify finalized callback-to-persistence diagnostics and archive checks; preserve raw location-bearing archives outside source control.

A passing capture-integrity check does not establish positioning accuracy. This project has no validated live raw-GNSS-to-PVT truth claim; use surveyed independent truth for accuracy testing. See [the 2026-12-13 device receipt](verification/LIVE_GNSS_CAPTURE_2026-12-13.md) for a concrete example and observed sensor backpressure limits.

### Sensor persistence batching

Only the sensor collector uses bounded flow batches: up to 16 callbacks or 50 ms, whichever occurs first. Source closure flushes a final partial batch. Each callback accepted by the channel is still durably written to `pending_observations` before the collector continues; Room then transfers pending rows in ordered batches of at most 128 within one transaction. Other observation sources remain on single-row collector scheduling. No samples are intentionally coalesced or downsampled, but the upstream 64-item callbackFlow buffer can still fill and reject callbacks. The change is not considered a measured loss reduction until a new finalized device session reports the per-sensor attempted/accepted/rejected counters.

Focused source and Room tests:

~~~powershell
.\gradlew.bat :app:testPrimaryDebugUnitTest --tests "horizon.observatory.acquisition.service.ObservationFlowBatchingTest" --tests "horizon.observatory.acquisition.sensor.SensorObservationSourceTest"
.\gradlew.bat :app:connectedPrimaryDebugAndroidTest "-Pandroid.testInstrumentationRunnerArguments.class=horizon.observatory.storage.queue.ObservationPersistenceQueueInstrumentedTest"
~~~

The recorded 2026-12-13 post-change gate passed five focused JVM tests and six queue instrumentation tests on SM-A075F / Android 17. A new sensor capture was not completed; see [Build and validation](BUILD_AND_VALIDATION.md) for the exact artifact and blocker.

## 4. ESP32 firmware

Compile the ESP32 sketch:

~~~shell
arduino-cli compile --fqbn esp32:esp32:esp32 firmware/esp32-horizon-coprocessor
~~~

The public example credential header is firmware/esp32-horizon-coprocessor/secrets.example.h. A real local secrets.h is ignored/untracked. Never commit Wi-Fi credentials, signing keys, private NVS data or credential-bearing binaries.

## 5. C++ host protocol tests

The CMake project is firmware/tests/host.

~~~shell
cmake -S firmware/tests/host -B build/firmware-host
cmake --build build/firmware-host --config Debug
ctest --test-dir build/firmware-host -C Debug --output-on-failure
~~~

It builds `FrameCodecTest.cpp` with the ESP32 `FrameCodec.cpp` using C++17 and warnings-as-errors. The executable contains eight test groups covering the CRC known answer, shared Kotlin/C++ golden vector, round-trip/endianness, invalid inputs, CRC/COBS rejection, stream splitting/concatenation/noise recovery, sequence wrap and sustained bounded input. Test checks use an always-on helper, so Release's `NDEBUG` does not disable them.

If CMake reports that no C++ compiler is available, this is an environment blocker. Do not report the test as passed.

Validate both Debug and Release configurations:

~~~powershell
cmake -S firmware/tests/host -B build/firmware-host
cmake --build build/firmware-host --config Debug
ctest --test-dir build/firmware-host -C Debug --output-on-failure
cmake --build build/firmware-host --config Release
ctest --test-dir build/firmware-host -C Release --output-on-failure
~~~

## 6. Repository checks

~~~powershell
.\tools\CHECK_REPOSITORY_QUALITY.ps1
git diff --check
~~~

The quality script is a static consistency check. It is not scientific validation, hardware test or security audit.

## 7. Test-output locations

Typical Gradle XML results:
- app/build/test-results/testPrimaryDebugUnitTest/;
- orbitcore-bridge/build/test-results/testDebugUnitTest/;
- neural-lab/build/test-results/testDebugUnitTest/;
- neural-lab-contracts/build/test-results/test/.

Keep generated build output out of source control unless a specific artifact is intentionally versioned and reviewed.

## 8. Database and compatibility workflow

Room schema version is currently 7. Before changing an entity or DAO:
1. inspect the exported schema under app/schemas;
2. increment the database version;
3. add an explicit migration path from the previous version;
4. add/update MigrationTestHelper tests;
5. assert that sessions and observations survive;
6. update [Data contracts](DATA_CONTRACTS.md).

Do not add destructive fallback migration. Existing v6→v7 migration intentionally replaces only the re-fetchable orbit cache because old rows lack required SGP4/SDP4 source fields; it does not delete session/observation evidence.

### Export pipeline verification

The exporter is verified against persisted Room data, not against every callback emitted by Android. Before changing export/correlation behavior, preserve the in-memory `GnssCorrelationEngine` as the semantic reference, update the matching/order tests, and rerun the full serialized Gradle gate. For changes to SQLite schema, indexes, keyset continuation, cursor cancellation or archive members, repeat target-device archive parity and SQLite integrity checks. Review the [Bounded export pipeline](EXPORT_PIPELINE.md) evidence limits; a JVM test does not exercise Android's SQLite runtime.

## 9. Protocol change workflow

For any UART change:
1. update Kotlin MicrocontrollerProtocol;
2. update ESP32 FrameCodec / message handlers;
3. add or update shared golden vectors;
4. test CRC, length, COBS, sequence wrap, split streams, malformed frames and bounded overflow;
5. update [State machines and protocols](STATE_MACHINES.md) and firmware/README.md;
6. only then perform physical hardware acceptance.

Do not add a message type and imply its operation exists. The current firmware intentionally rejects generic COMMAND.

## 10. Neural Lab/model change workflow

Keep the data importer and model execution separate. Before adding an inference backend:
- freeze and version a feature schema;
- define units, null/missing mask and normalization;
- hash model and feature specification;
- prove train/serve feature parity;
- use device/drive/route/region grouped splits;
- calibrate uncertainty and test OOD/abstention;
- measure latency, memory, battery and thermal behavior on supported phones;
- keep OFF as default and SHADOW output isolated;
- demonstrate that enabling, disabling or failing Neural Lab cannot change Fusion output unless a separately reviewed architecture decision explicitly changes that boundary.

Training is offline. Do not place private datasets, raw location traces, checkpoints or weights in the public repo until source licensing and derived-artifact redistribution rights are confirmed.

## 11. Privacy and security

- Treat GNSS, cellular, sensor, location and exported reports as sensitive.
- Keep user-selected files local; do not add background uploads without reviewed privacy design and explicit disclosure.
- Use app-specific storage and minimize retention.
- Never commit local.properties, secrets.h, signing material, local databases, raw logs, observation exports, APKs or board flash dumps.
- Keep the signature-protected resilient-location provider boundary intact.
- USB permission is user-granted and temporary; do not bypass it.
- Treat device strings, imported CSVs and external catalog responses as untrusted input.

## 12. Dependency and license review

See [Dependencies and licenses](DEPENDENCIES_AND_LICENSES.md) for direct versions, OrbitCore provenance, upstream notices and the current SBOM/locking gaps. Do not treat a successful build as a dependency vulnerability or license audit.

## 13. Release and change review

Before a release candidate:
- run the full Android JVM suites and app debug/release build as appropriate;
- run Android instrumentation and migration tests on a real emulator/device;
- run firmware host tests with a compiler-enabled environment;
- compile and physically flash the exact firmware image, then record its SHA-256;
- perform phone/board OTG acceptance;
- verify release signing and package identity;
- validate GNSS outputs against independent truth and publish split definitions;
- review privacy, dependency and licensing changes;
- update changelog, capability matrix, source-to-test traceability and validation receipts.

Current source evidence does not establish production signing, full raw-GNSS-to-PVT acceptance or physical OTG acceptance.
- [Dependencies and licenses](DEPENDENCIES_AND_LICENSES.md)

## 14. Troubleshooting

| Symptom | First checks | What the symptom does not prove |
|---|---|---|
| Gradle fails before Kotlin compilation | JDK 17, SDK 36, ANDROID_SDK_ROOT/local.properties, wrapper distribution and dependency resolution | It does not imply a source-code regression until the failing task is isolated |
| Android app cannot see the board | OTG adapter/cable supports data, board is powered, CP210x VID 10C4/PID EA60 appears in Android USB Host enumeration | A charge-only cable or a different USB-UART chip is not supported by the current exact VID/PID filter |
| USB permission is denied or times out | Android permission prompt, device attachment, app foreground state, then scan again | Permission is not permanent and does not auto-launch the app |
| Port connects but CAPABILITIES never arrives | Firmware image/version, 115200 8-N-1, common ground/power, HELLO TX, RX/TX wiring, CRC/COBS counters | Port-open state is not a completed protocol handshake |
| Dropped USB chunks increase | Inspect 64-entry channel pressure, reader thread, app scheduling and serial throughput | A connected port does not mean every frame was received |
| GNSS pseudorange count is zero | Check raw clock/measurement event key, GPS L1 C/A identity, code lock/TOW, clock discontinuity and uncertainty/abstention reasons | It does not imply the device lacks GNSS or that other constellations were processed |
| Fusion shows TIME_NOT_COMPARABLE | Inspect monotonicTimestampNs and timestampDomain on every source | UTC display timestamps do not make incomparable monotonic domains simultaneous |
| Orbit prediction is unavailable | Catalog ingestion, OMM epoch freshness, identity-table mapping, backend availability and frame conversion status | A visible satellite/SVID is not a NORAD identity |
| Neural Lab rejects a CSV | Verify GNSSLogger Raw header, required columns, UTF-8, quoting and resource bounds | Import rejection is not an ML inference failure; no model is run by this importer |
| CMake host-test check fails | Read the always-on check failure's file, line and expression; verify the compiler/configuration | Host codec tests do not establish ESP32 firmware hardware behavior |

## Official platform references

- [Android USB Host guide](https://developer.android.com/develop/connectivity/usb/host) — enumeration, user permission, connection lifecycle and detach handling.
- [Room database migrations](https://developer.android.com/training/data-storage/room/migrating-db-versions) — explicit versioned migrations and migration testing.
- [Room testing](https://developer.android.com/training/data-storage/room/testing-db) — database tests and MigrationTestHelper.
