# Galileo CED diagnostic NavLab checkpoint ? 2026-12-09

Scope: experimental development, host replay, local JVM tests and isolated handset installation. This is not a production release or scientifically validated PVT.

- Baseline c82d122a1c775ef233b0686c95e43aca7da9dcbe.
- New typed Galileo CED words 1?4, CRC-24Q diagnostic gate, bounded session/SVID/full-IOD grouping and conflict handling. The 120 s bucket is a provisional collection policy, not ephemeris validity. The separate diagnostic card consumes the current 512-observation presentation window; missing evidence is expected.
- Actual Kotlin replay: 618 stored navigation rows; 186 nominal CRC matches, zero mismatches; five historical complete buckets from four distinct groups, zero conflicts. Profile DB/WAL hashes unchanged; raw data stays local.
- Gradle offline :app:testPrimaryDebugUnitTest :app:assemblePrimaryDebug -PhorizonNavLab=true exited 0; 740 tests, 737 passed, 3 skipped, 0 failures/errors; all four new tests passed.
- APK SHA-256 FBA347905BBCA848E73F15C912D337305CF6427CCF77286C0EA3D79C23BECF8A. ADB install Success, installed base.apk hash matched. MainActivity cold launch Status ok, total 3276 ms, live PID confirmed. UI hierarchy confirmed GALILEO CED DIAGNOSTICS with zero observations in the new isolated app. No new data collection or permission changes.
- NavLab application ID horizon.observatory.v2.debug.navlab; existing primary and profile packages untouched. No release signing or remote publication.

Open: independent reference ephemeris/orbit comparison, absolute GST and signal health/BGD qualification, live PVT and GNSS acquisition/backpressure/time offset verification, USB/ESP32 and neural fusion. Existing WLS core is not an end-to-end validated solution. Existing four compiler warnings and three skipped tests remain. No production authorization or authentication claim.

Reference: Galileo OS SIS ICD 2.2, Tables 42?45, 67, 70 (https://www.gsc-europa.eu/sites/default/files/sites/all/files/Galileo_OS_SIS_ICD_in_force.pdf); Android GnssNavigationMessage API (https://developer.android.com/reference/android/location/GnssNavigationMessage).
