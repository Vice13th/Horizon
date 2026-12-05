# Horizon Observatory 2

**An experimental Android observatory for GNSS measurements, orbital geometry, sensor evidence and reproducible session analysis.**

Horizon Observatory 2 is a Kotlin-based Android application that brings observation acquisition, session persistence, analysis and orbital calculations into one inspectable system. The project is designed around a strict distinction between **raw observations**, **derived analysis**, and **propagated or estimated state**. A computed result is not presented as a raw measurement, and a successful build or device smoke test is not treated as scientific validation.

- **Current source snapshot:** 2026-12-05
- **Application version in this snapshot:** `2.0.0-alpha.1`
- **Configured minSdk:** API 26; target/compile SDK 36
- **JVM target:** 17
- **License:** MIT for project-owned code; third-party assets and datasets retain their own terms.

## What is in this repository

| Area | Role |
| --- | --- |
| `app/` | Android application, Compose UI, acquisition services, persistence, analysis, export and tests |
| `orbitcore-v2/`, `orbitcore-bridge/`, `propagation-contract/` | Orbital propagation implementation and integration contracts |
| `neural-lab/`, `neural-lab-contracts/` | Experimental Neural Lab implementation and its separate contracts |
| `firmware/esp32-horizon-coprocessor/` | ESP32 coprocessor firmware and serial protocol implementation |
| `firmware/HorizonUnoBridge/` | Separate Arduino Uno bridge firmware target |
| `docs/architecture/` | Android, coprocessor, analysis and scientific-method documentation |
| `scripts/`, `tools/` | Build, environment, portability and repository-quality utilities |

## Application architecture

The Android app uses Kotlin, Jetpack Compose / Material 3, coroutines and Flow, and Room for durable session and observation storage. `HorizonApplication` creates the explicit `HorizonContainer` composition root. UI screens delegate work to controllers and use cases; long-running acquisition lifecycle is owned by `ObservatoryService`.

The principal source domains are:

- **Acquisition:** observation-source contracts, GNSS and location inputs, sensor observations, session service and microcontroller transport.
- **Domain and storage:** session identity, sequencing, evidence/provenance metadata, Room entities/DAOs, repositories and bounded persistence.
- **Analysis:** GNSS, integrity and Fusion analysis engines.
- **Astronomy:** coordinate transforms, orbit catalog, visibility/pass calculations and propagation adapters.
- **OrbitCore:** SGP4/SDP4 propagation and the Android integration bridge.
- **Neural Lab:** experimental parsing/model work kept separate from core acquisition contracts.
- **Export and resilience:** session/report export and resilient location snapshot support.

For the exact current source contracts, see [Android and ESP32 system architecture](docs/architecture/ANDROID_ESP32_SYSTEM_ARCHITECTURE.md).

## ESP32 and USB serial boundary

The source includes an optional Android USB Host path for supported USB-serial devices, including the Silicon Labs CP210x bridge. The documented UART configuration is 115200 baud, 8-N-1. Android owns the USB permission flow and serial I/O; Horizon's protocol decoder owns framing, integrity checks, message semantics and sequence validation. The ESP32 firmware exposes a bounded framed protocol; the Uno bridge remains a separate firmware target.

**The implementation and the hardware acceptance evidence are different things.** As recorded on 2026-12-05, the ESP32 firmware had been flashed and read-back verified, and its PC-side UART protocol checks had passed. The Android app had been installed/launched and its microcontroller screen opened. The direct phone-to-board USB OTG handshake was still an open acceptance gate. The app uses manual Refresh/Connect and Android's system permission flow; automatic launch from a USB-device-attach event is not implemented. Do not infer end-to-end phone/board operation from a firmware build, flash verification or PC UART test.

## Engineering status and validation limits

This repository is an **alpha engineering snapshot**, not a production release or a scientifically qualified navigation product.

- The application version remains `2.0.0-alpha.1`; debug signing is not production signing.
- Unit tests and build checks cover software behavior within their documented scope. A passing test suite does not establish hardware behavior or physical accuracy.
- Orbit propagation reference-vector tests do not establish live GNSS positioning accuracy.
- Raw GNSS-to-navigation-state processing, independent ground truth, calibrated integrity/detection performance and broader device/endurance coverage remain separate validation requirements.
- Physical phone-to-ESP32 OTG acceptance remains open in the 2026-12-05 project record.
- Neural Lab work is experimental; no claim of validated model performance or autonomous inference is made here.

See [Project history and provenance](docs/PROJECT_HISTORY.md) for the dated repository lineage and publication boundaries.

## Build and test

Requirements: JDK 17, Android SDK platform/build tools 36, and network access to resolve dependencies. Use the checked-in Gradle Wrapper.

Linux/macOS:

```sh
./gradlew :app:testPrimaryDebugUnitTest :orbitcore-bridge:testDebugUnitTest :neural-lab-contracts:test :neural-lab:test --no-daemon --max-workers=1 --no-parallel
./gradlew :app:assemblePrimaryDebug --no-daemon --max-workers=1 --no-parallel
```

Windows PowerShell:

```powershell
.\gradlew.bat :app:testPrimaryDebugUnitTest :orbitcore-bridge:testDebugUnitTest :neural-lab-contracts:test :neural-lab:test --no-daemon --max-workers=1 --no-parallel
.\gradlew.bat :app:assemblePrimaryDebug --no-daemon --max-workers=1 --no-parallel
```

A Gradle task reported as `NO-SOURCE`, `UP-TO-DATE` or skipped must not be counted as a freshly executed test body. Record the exact commit, task output, environment and artifacts for any new verification claim.

## Security and data handling

Session exports can contain location and observation data and must be treated as sensitive. Do not commit credentials, local machine configuration, app databases, observation exports, private recovery material or raw board-flash images. Keep local secrets outside version control and follow [SECURITY.md](SECURITY.md).

## Project history

The public GitHub repository was created on 2026-12-05 as a new source snapshot. It does **not** contain the complete earlier commit history. The earlier product lineage and the status of the legacy migration PR are documented separately in [docs/PROJECT_HISTORY.md](docs/PROJECT_HISTORY.md).

## License

Project-owned material is licensed under MIT. Third-party dependencies, datasets, reference vectors, icons and other imported materials retain their own licensing and attribution obligations. See [LICENSE](LICENSE) and the relevant provenance records.
