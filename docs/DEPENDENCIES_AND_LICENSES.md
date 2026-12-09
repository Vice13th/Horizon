# Dependencies, licenses and software supply-chain notes

This is a direct-dependency and in-repository license inventory, not a complete transitive SBOM or legal opinion. Versions below are read from the checked-in Gradle files on the current source baseline.

## 1. Project-owned and vendored code

| Component | License / provenance | Required handling |
|---|---|---|
| Horizon repository root | MIT, see LICENSE | Retain copyright and license notice |
| orbitcore-v2 | Apache License 2.0, see orbitcore-v2/LICENSE and orbitcore-v2/NOTICE.md | Preserve Apache license and upstream NOTICE attribution; preserve local modification notice |
| OrbitCore upstream | https://github.com/Parodison/orbit-core | Local derivative provenance is recorded in orbitcore-v2/NOTICE.md; do not infer exact upstream source revision from artifact version |

The OrbitCore NOTICE states that 30 Kotlin files were copied from a frozen local source snapshot associated with imported PR #10; 29 files remain byte-identical and one file, SecularPropagator.kt, is intentionally modified. The NOTICE records the local signed-remainder change and its regression-test evidence. It also explicitly says exact byte equality with an upstream tag/source JAR was not established. Do not remove or weaken this provenance statement.

## 2. Direct Android and Kotlin dependencies

The Gradle version catalog is the source of truth for catalog-managed versions: gradle/libs.versions.toml.

| Dependency/tool | Version in source | Declared through |
|---|---:|---|
| Android Gradle Plugin | 8.10.1 | Version catalog plugin |
| Kotlin | 2.4.0 | Version catalog plugin / stdlib |
| KSP | 2.3.10 | Version catalog plugin |
| Gradle wrapper | 8.11.1 | gradle/wrapper/gradle-wrapper.properties |
| AndroidX Core KTX | 1.13.1 | Version catalog |
| Activity Compose | 1.9.3 | Version catalog |
| Lifecycle | 2.8.7 | Version catalog |
| Compose BOM | 2024.12.01 | Version catalog |
| Room | 2.8.5 | Version catalog |
| Kotlin Coroutines | 1.9.0 | Version catalog |
| JUnit | 4.13.2 | Version catalog |
| AndroidX Test Ext JUnit | 1.2.1 | Version catalog |
| AndroidX Test Runner | 1.6.2 | Version catalog |
| org.json | 20240303 | Version catalog |
| Android USB serial library | 3.12.0 | Direct app dependency |
| kotlinx-datetime | 0.8.0 | orbitcore-v2 direct dependency |
| kotlinx-serialization-json | 1.9.0 | orbitcore-v2 direct dependency |

The USB serial library is declared as com.github.mik3y:usb-serial-for-android:3.12.0. Its upstream repository publishes an MIT license: [upstream LICENSE.txt](https://github.com/mik3y/usb-serial-for-android/blob/master/LICENSE.txt). The v3.12.0 release record is [here](https://github.com/mik3y/usb-serial-for-android/releases/tag/v3.12.0). Retain its upstream copyright/license notice when redistributing the dependency.

AndroidX, Kotlin, Gradle, KSP, JUnit and other transitive artifacts are resolved from their upstream repositories. This document does not claim that every transitive artifact has been individually license-reviewed.

## 3. Firmware toolchain provenance

The ESP32 sketch is compiled with Arduino CLI using FQBN esp32:esp32:esp32. The source-sync evidence records Arduino CLI 1.5.1. The repository build command pins the board family/FQBN, but this snapshot does not contain a complete machine-independent Arduino package index lock or an explicit ESP32 core version lock. Record Arduino CLI version, ESP32 core version, board options and compiler output with each release firmware build.

The Arduino Uno bridge is a separate target. Do not reuse the ESP32 core version or protocol assumptions without checking its own build configuration.

## 4. Locking, checksums and SBOM status

The following files/settings were not found in this source snapshot:
- Gradle dependency lockfiles;
- gradle/verification-metadata.xml dependency checksum verification;
- a committed SPDX or CycloneDX SBOM;
- a complete transitive dependency license report.

The Windows Gradle bootstrap script pins Gradle 8.11.1 and verifies the downloaded distribution SHA-256 before extraction. That check does not verify every Maven artifact.

Consequences:
- a successful Gradle build proves dependency resolution/build success for that environment, not that every dependency is reproducible or vulnerability-free;
- version catalog entries pin direct versions but do not by themselves freeze every transitive dependency;
- the repository does not yet publish a complete machine-readable software bill of materials.

## 5. Release supply-chain gate

Before a public production release:
1. Generate and review an SPDX or CycloneDX SBOM for the resolved release runtime and build dependencies.
2. Enable and commit Gradle dependency locking for relevant configurations, then review lockfile diffs.
3. Evaluate Gradle dependency verification metadata/checksums and document the trust/bootstrap process.
4. Scan direct and transitive dependencies for known vulnerabilities and record the scan date, tool and exceptions.
5. Review license and NOTICE obligations for every shipped dependency, including AndroidX, Kotlin, serialization, datetime, USB serial and firmware core packages.
6. Retain the OrbitCore Apache 2.0 LICENSE and NOTICE, including the local derivative/modification record.
7. Record Arduino CLI, ESP32 core, board FQBN/options, compiler version, firmware SHA-256 and build environment.
8. Keep private datasets, model checkpoints, signing keys, Wi-Fi secrets and user observation data outside the public source and build artifacts unless a separate approval explicitly permits distribution.

No dependency vulnerability scan, full transitive license audit or SBOM generation was performed during this documentation update.

## Public timing fixture

The 117-row numeric timing fixture derives from Google's Apache-2.0 GPS Measurement Tools sample. Attribution, hash and license are retained in [reference reproduction](../scripts/validation/galileo/README.md) and [upstream license](../app/src/test/resources/gnss/GOOGLE_GPS_MEASUREMENT_TOOLS_LICENSE.txt). It contains no location or sensor fields. RINEX/SP3 binaries are not redistributed. No new runtime dependency.
