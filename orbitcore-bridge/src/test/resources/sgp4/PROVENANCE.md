# Provenance of the SGP4 verification data (raw data, immutable)

## Vallado / PyPI reference set

SGP4-VER.TLE (inputs) and tcppver.out (reference TEME states, WGS-72) are the published Vallado verification set (AIAA 2006-6753, "Revisiting Spacetrack Report #3"). They were copied byte-for-byte from the PyPI source distribution sgp4-2.27.tar.gz (path sgp4-2.27/sgp4/, MIT-licensed redistribution by Brandon Rhodes) on 2026-10-16. No reference value was typed by hand.

## Direct CelesTrak source-distribution cross-check

On 2026-10-25, the official archive linked from the CelesTrak AIAA 2006-6753 publication page was retrieved from:
https://celestrak.org/publications/AIAA/2006-6753/AIAA-2006-6753.zip

Archive SHA-256:
3642043b706c76be87cf012db3f22e04da6b80498d00f515e51879e0ffadc115

The archive's cpp/testsgp4/SGP4-VER.TLE is byte-identical to the local SGP4-VER.TLE:
sha256 d246d1d9d768ace445a38a965713fa9ba52d80fd8a41a0502ff83d7acffe2881 SGP4-VER.TLE

The archive also includes java/JAVA_SGP4_v2/java_sgp4_ver.out, now preserved as java_sgp4_ver.out and checked as a second reference output:
sha256 c530a31b6244fae9ab0905dd2a1c8961f8ebfa6358ccb95a7d452df60e5ae11f java_sgp4_ver.out

The local tcppver.out is not byte-identical to the official Java output. Both contain 700 lines / 667 numeric state rows; 30 output rows differ in the printed position components by at most 1.20830094558046e-7 km, while the printed velocity components are identical. This small implementation/output-format difference is retained transparently rather than rewriting either reference file. Both files are tested against the runtime.

## Immutable hashes

sha256 d246d1d9d768ace445a38a965713fa9ba52d80fd8a41a0502ff83d7acffe2881 SGP4-VER.TLE
sha256 687bf28dbe52df86e8e60ab5cb4a08d1aa3dbcaf4e63b1f7ab95f044fbe3833b tcppver.out
sha256 c530a31b6244fae9ab0905dd2a1c8961f8ebfa6358ccb95a7d452df60e5ae11f java_sgp4_ver.out
source-sdist-sha256 06d37247c6985739b707b8b39b6b83e06e8af783b2531e31965501ba983985f9 sgp4-2.27.tar.gz

Machine-checked by OrbitCoreSgp4ReferenceVectorTest (do not edit these data files; create a new dated set instead).
