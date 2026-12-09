# Galileo satellite state and GNSS acquisition checkpoint ? 2026-12-09

Scope: diagnostic Galileo broadcast propagation, GNSS ingress batching, Android time-offset contract. Not a production PVT or radio accuracy claim.

Baseline 86e68902f6b41ee84441c64e6be7fbe84efb9728, isolated feature/galileo-inav-word-decoder worktree. No push.

## Satellite ECEF and clock
- Implemented GalileoSatellitePropagator: Galileo OS SIS ICD 2.2 ?5.1.1 and ?5.1.3, explicit seconds relative to the reference GST week, Kepler/Newton, orbital corrections, GTRF, clock polynomial referenced to toc plus eccentricity relativity. BGD, signal health, Sagnac, authentication and absolute GST resolution excluded. Conservative 7200 s reference-age gate and plausible semimajor axis range are diagnostic policies, not broadcast validity claims.
- Wolfram independent 50-digit Kepler root yielded synthetic XYZ 11475021.18976466, 16494474.372005266, 21350335.78170577 m; clock 0.00019998933927290672 s. All three propagator tests passed.
- Profile DB/WAL read-only matched hashes; actual 618 nav rows, 5 candidates, 15 state vectors at toe-600/toe/toe+600. Separate Python fixed-point and complex rotation computation: max 3D numerical residual 7.452908539676128e-08 m, clock residual 0 s. This compares algorithms, not orbit truth. No matched SP3/ANTEX clock/APC physical verification. Public IGS sources researched, precise archive paths were unavailable via web.
- UI computes states at toe in bounded 512-row general observation window; explicitly not live position. No PVT activation.

## GNSS backpressure
- Explicit 512-row callbackFlow capacity; nonblocking trySend rejection diagnostics retained. Bounded GNSS micro-batches <=16 rows / target wait <=8 ms using separate rendezvous flow; per-row durable enqueue and session writer lease retained; drain once per batch. Room moves <=16 rows atomically per transaction; no DB schema change.
- Live A07 trial 1: APK B70CD7197687F0FDE620CD28F56E2004A4CF6A4524666ABB56B259B04E05FA34, 66.540 s, 4043 total records, raw 740/740, clock 66/66, nav 25/25, status 66/66, 897/897 GNSS persisted, 0 rejections. Event-to-ingress mean/max 232.989/474.202 ms.
- Live A07 trial 2 final APK 20B99731A868B9F16480116388B68B329E93B544D631A689FEED84F363BC20EF, 65.867 s, 3941 total records, raw 112/112, clock 65/65, nav 3/3, status 65/65, 245/245 GNSS persisted, 0 rejections. Event-to-ingress mean/max 182.655/288.207 ms.
- Combined 7984 evidence rows, 1142/1142 GNSS persisted, raw 852/852. Both sessions COMPLETED, diagnostics FINALIZED and conserved, unique contiguous sequences, zero pending and open sessions. DB/WAL copies hash matched. Live input rate was lower than earlier profile (1420 and 1600 raw attempts); not a controlled high-load A/B or universal no-loss proof.
- Seven targeted Android Room instrumentation tests passed (including new cross-batch isolation and rollback of second batch with earlier committed rows preserved). Three batching JVM tests passed, including full 512-row FIFO and tail.
- Permissions: granted coarse/fine only to isolated navlab package for test; no global location changes. Original/profile packages not replaced. NavLab sessions retained.

## TimeOffset
- Kept additive Android API and AIDL/HAL measurement time contract, with explicit production comment and independent BigDecimal oracle for signed fractional offsets. No change to prior timing convention or PVT activation.
- Profile 7923 finite raw offsets all zero; two new sessions 852 finite all zero. Real nonzero hardware/simulator oracle not available. API sign verified, empirical hardware sign gate remains open.
- Final Gradle app JVM suite 747 total, 744 passed, 3 skipped, zero failures/errors; final build successful after correcting a UI string escape compile error. Seven targeted device tests passed.
- Final APK installed via ADB and exact installed SHA-256 verified; MainActivity cold launch Status ok. No release signing or remote push.
- References: https://www.gsc-europa.eu/sites/default/files/sites/all/files/Galileo_OS_SIS_ICD_in_force.pdf ; https://developer.android.com/reference/android/location/GnssMeasurement ; https://android.googlesource.com/platform/hardware/interfaces/+/refs/heads/main/gnss/aidl/android/hardware/gnss/GnssMeasurement.aidl ; https://igs.org/mgex/data-products/ ; https://doi.org/10.3390/s20236832 .
