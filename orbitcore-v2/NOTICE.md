# OrbitCore V2 local derivative — provenance and modification notice

This module is a V2-only local build of OrbitCore Kotlin sources copied from
`C:\\Horizon2\\orbit-src\\commonMain` at Horizon repository commit
`a2bec001df26540951905e4a813b8d847832e7ab` (the imported PR #10 source snapshot).
The frozen vendored source directory is not modified by this change.

Upstream project: https://github.com/Parodison/orbit-core
Upstream license: Apache License 2.0 (see [LICENSE](LICENSE)).
The upstream README identifies the published artifact as
`com.parodison:orbit-core:0.1.0`. Exact byte equality between the vendored
snapshot and the upstream repository/tag or source-JAR was not established; do
not infer a precise upstream source commit from the artifact version alone.

## Local change

- Copied 30 Kotlin files from the frozen 0.1.0 vendored source directory.
- 29 files remain byte-identical to the source snapshot; hash comparison is
  recorded in `SOURCE_ORIGIN_MANIFEST.csv`.
- Runtime dependency versions were aligned to the published OrbitCore 0.1.0 POM:
  Kotlin stdlib 2.4.0, kotlinx-datetime 0.8.0, kotlinx-serialization-json 1.9.0.
  The Kotlin serialization compiler plugin is pinned to Kotlin 2.4.0.
- One file is intentionally modified:
  `src/main/kotlin/com/parodison/orbit/core/sgp4/propagation/SecularPropagator.kt`.
- Four finalization calls use signed `Double.rem(TWO_PI)` rather than
  floor-normalized `Double.mod(TWO_PI)`. The change is covered by the
  app's real Gradle runtime regression test for NORAD 23599 against the
  pinned Vallado-style reference vectors.

The correction is evidence-backed for the pinned vector set; it is not proof of
complete SGP4/SDP4 correctness, all orbital regimes, all vector grids, TEME
frame conversions, or field GNSS accuracy.

## Evidence

- Baseline/candidate JVM harness receipts:
  `C:\\Horizon2\\logs\\jvm-harness-sgp4-source-baseline-2026-10-25.log`
  and
  `C:\\Horizon2\\logs\\jvm-harness-sgp4-signed-remainder-candidate-2026-10-25.log`.
- Gradle bridge test receipt: `logs/orbitcore-v2-regression-suite.log`.
- Build/packaging and APK inspection receipts are recorded in the dated V2
  verification/receipt documents after the final build completes.

This module remains local to V2. Do not push it or alter V1 / public PR #10.
