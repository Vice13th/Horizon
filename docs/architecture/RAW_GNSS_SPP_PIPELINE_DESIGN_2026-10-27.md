# Raw GNSS â†’ SPP/WLS Pipeline â€” Engineering Gate

**Date:** 2026-10-27
**Status:** Design/evidence note only; no production implementation changes in this pass.
**Workspace:** `C:\Horizon2-fusion-lab` / `feat/fusion-lab-2026-10-25`

## Verified implementation boundary

- `acquisition/gnss/GnssClockCapture.kt` persists a separate `GNSS_CLOCK` observation per measurement event, including `timeNanos`, nullable `fullBiasNanos`, `biasNanos`, uncertainty/drift fields, hardware clock discontinuity count, leap second, and `eventElapsedRealtimeNanos`.
- `acquisition/gnss/GnssObservationSource.kt` persists `GNSS_RAW_MEASUREMENT` rows with `constellationType`, `svid`, `state`, `receivedSvTimeNanos`, `receivedSvTimeUncertaintyNanos`, `timeOffsetNanos`, pseudorange-rate and ADR fields, optional `codeType`, optional `fullInterSignalBiasNanos`, and the same event elapsed-realtime join key.
- Navigation messages are stored as Base64 with type/SVID/message/submessage/status metadata. The inspected code does not decode them into broadcast ephemeris or satellite ECEF states.
- `analysis/gnss/SppWlsBaseline.kt` accepts already-derived pseudoranges and satellite ECEF coordinates. Its synthetic tests validate the solver numerically, not the live raw-GNSS chain.
- The current clock capture does not persist the optional `GnssClock` ISB reference metadata (`referenceConstellationTypeForIsb`, `referenceCodeTypeForIsb`, `referenceCarrierFrequencyHzForIsb`) and the measurement payload does not currently persist satellite-ISB fields. Confirm their API availability and exact correction semantics before bias-aware multi-signal processing. Do not apply any bias twice.

## Recommended implementation sequence

### Gate A â€” versioned event normalization

Join a clock row and its measurement rows using the shared `eventElapsedRealtimeNanos` value, not UTC timestamps. Preserve null/missing fields and event timestamp provenance. Treat a clock discontinuity, missing `fullBiasNanos`, missing/invalid satellite transmit time, or unsuitable signal-state flags as a reason-coded abstention rather than substituting zero.

### Gate B â€” GPS-only pseudorange derivation

Start with one explicitly supported signal/time system (GPS L1 C/A only if the recorded state/code fields support it). Implement receiver time, measurement `timeOffsetNanos`, GPS week/TOW normalization, week rollover, and pseudorange uncertainty in a pure Kotlin component. Pin formulas and signs against Google's public GNSSLogger/GNSS Analysis implementation before coding. The Google sample's `ProcessGnssMeas.m` explicitly subtracts `TimeOffsetNanos` and `BiasNanos` in its receiver-time conversion; the sign and units must be checked against the exact reference path and Android API version, not guessed from field names.

### Gate C â€” navigation message â†’ ephemeris â†’ satellite state

Decode the supported broadcast navigation-message format, validate health/issue-of-data/fit interval/ephemeris age, calculate satellite clock correction, propagate broadcast orbit to signal-transmission time, and apply Earth-rotation/Sagnac correction. Keep the decoder and propagator separate from the WLS solver. The Google reference implementation inspected here is GPS-specific (`GpsEphemerisProto`); it is not evidence of multi-constellation coverage. Explicitly abstain for unsupported constellation/message formats until independently tested.

### Gate D â€” WLS adapter and uncertainty

Construct solver observations only from validated pseudorange/satellite-state pairs. Document which receiver-clock and inter-system/inter-signal bias states are estimated. If the solver has only one receiver clock state, restrict the input to the validated single time system instead of mixing constellations without an inter-system bias model. Weight using justified measurement uncertainty; report geometry/conditioning, residual redundancy and reason-coded abstention. Never convert receiver-reported horizontal accuracy into truth error.

### Gate E â€” independent replay

Use the public Google Smartphone Decimeter Challenge data as a candidate dataset. Pin exact competition/data release, trace split, receiver/log schema, timestamp conversion, coordinate frame, truth interpolation, and allowed use. First compare against a transparent model-based SPP baseline; report horizontal/vertical error distributions, availability, failure/abstention rate, and residual diagnostics. Keep train/reference traces separated from evaluation traces. Do not tune on the final holdout.

## Test matrix before any positioning claim

- Clock-field nullability, large integer precision, negative full bias, fractional bias, time-offset sign, GPS week rollover, invalid/ambiguous TOW state, clock discontinuity, duplicate/missing event join, stale/missing nav message.
- Satellite ephemeris health, age/issue-of-data mismatch, week crossover, clock correction, Earth rotation, degenerate geometry and fewer than four valid satellites.
- Differential numerical vectors against a pinned reference implementation; tolerances and reference versions recorded.
- Dataset replay against independent reference truth with fixed train/validation/holdout split; metrics include median/P90/P95 horizontal error, vertical error where truth supports it, solution availability, and abstention reasons.
- Live-device output remains a separate gate after offline replay; receiver uncertainty and internally consistent position scatter are not ground-truth accuracy.

## Research/source register

1. Android raw GNSS guide: https://developer.android.com/develop/sensors-and-location/sensors/gnss â€” says several fields (pseudorange/rate, nav messages, AGC, ADR, multi-frequency) are optional and chipset-dependent; describes the public Smartphone Decimeter Challenge.
2. Android `GnssClock` API: https://developer.android.com/reference/android/location/GnssClock â€” documents time, full bias, bias and uncertainty fields.
3. Android `GnssMeasurement` API: https://developer.android.com/reference/android/location/GnssMeasurement â€” documents received satellite time, state flags and inter-signal bias semantics/sign conventions.
4. Google GNSSLogger reference `UserPositionVelocityWeightedLeastSquare.java`: https://github.com/google/gps-measurement-tools/blob/15d6daedd120d622c4a53c498b7d61e1abbdb478/GNSSLogger/pseudorange/src/main/java/com/google/location/lbs/gnss/gps/pseudorange/UserPositionVelocityWeightedLeastSquare.java â€” inspected source header declares Apache-2.0; confirm repository-wide license and dependency obligations before copying code.
5. Google broadcast GPS satellite-state reference `SatellitePositionCalculator.java`: https://github.com/google/gps-measurement-tools/blob/15d6daedd120d622c4a53c498b7d61e1abbdb478/GNSSLogger/pseudorange/src/main/java/com/google/location/lbs/gnss/gps/pseudorange/SatellitePositionCalculator.java â€” explicitly GPS ephemeris-based and applies Earth rotation.
6. Google Smartphone Decimeter Challenge: https://www.kaggle.com/competitions/smartphone-decimeter-2023/data â€” confirm exact data version/access and reference metadata before building the replay harness.
7. Suzuki (2023), â€œPrecise Position Estimation Using Smartphone Raw GNSS Data Based on Two-Step Optimization,â€ *Sensors*: https://consensus.app/papers/precise-position-estimation-using-smartphone-raw-gnss-suzuki/ec6b942c277d54e19970df6c25919b92/ â€” study uses velocity/Doppler and TDCP/factor-graph constraints; its reported performance is not a baseline expectation for Horizon.
8. Weng, Ling & Liu (2023), â€œPrNet: A Neural Network for Correcting Pseudoranges to Improve Positioning With Android Raw GNSS Measurements,â€ *IEEE Internet of Things Journal*: https://consensus.app/papers/prnet-a-neural-network-for-correcting-pseudoranges-to-weng-ling/7ae261b696d4540b8eede104595e9460/ â€” shows smartphone pseudorange errors and correction need; learned corrections are out of scope until a defensible data protocol exists.

## Current decision

Do not merge the SPP baseline with live Android raw data until Gates Aâ€“D pass unit/differential tests and Gate E passes on independent truth. First coding slice should be a pure, versioned GPS-only pseudorange derivation component plus explicit input/result/abstention types; keep broadcast navigation decoding as a separately testable module. No source files were changed and no APK was installed in this research pass.


## Pseudorange reference formula checked â€” 2026-10-27

The Google `opensource/ProcessGnssMeas.m` implementation was fetched from the pinned `google/gps-measurement-tools` commit `15d6daedd120d622c4a53c498b7d61e1abbdb478`. For its GPS path it:
- derives the GPS week from `FullBiasNanos`;
- computes integer `tRxNanos = TimeNanos - FullBiasNanos - weekNumberNanos` before converting the large time value to double;
- applies the fractional terms as `tRxSeconds = (tRxNanos - TimeOffsetNanos - BiasNanos) * 1e-9`;
- forms `tTxSeconds = ReceivedSvTimeNanos * 1e-9`, corrects week rollover, and computes `pseudorangeMeters = deltaSeconds * 299792458`;
- derives a code-time uncertainty term from `ReceivedSvTimeUncertaintyNanos * c`.

It asserts GPS state bits for code lock and TOW decoded before processing. Its rollover helper has a TODO saying it needs a unit test and only adjusts the positive half-week branch. Horizon must test both signs of week crossover and must not blindly copy that helper. The reference's `FullBiasNanos(1)` behavior is session-oriented; Horizon's implementation must explicitly define handling for clock discontinuities and missing bias fields rather than silently assuming a continuous receiver clock.


## Gate B implementation update â€” GPS L1 C/A pseudorange v1 (2026-10-27)

Added a pure Kotlin, versioned component and deterministic tests:

- Source: `app/src/main/kotlin/horizon/observatory/analysis/gnss/GpsPseudorangeDeriver.kt`
- Tests: `app/src/test/kotlin/horizon/observatory/analysis/gnss/GpsPseudorangeDeriverTest.kt`
- Algorithm identifier: `gps-l1-ca-pseudorange-v1`

The component accepts typed clock/measurement samples; it is not yet wired to persisted `GNSS_CLOCK`/`GNSS_RAW_MEASUREMENT` rows. It supports only Android GPS constellation type 1 with code type `C` (GPS L1 C/A), requires code-lock and TOW-decoded state bits, and abstains on millisecond ambiguity, missing/invalid clock fields, a supplied hardware-discontinuity counter change, invalid transmit TOW/uncertainty, unsupported signal identity, non-finite offsets, or non-positive/non-physical travel time.

The implementation follows the pinned Google GPS reference order: calculate GPS week from negative `FullBiasNanos`; do large epoch subtraction in integer nanoseconds before conversion to floating point; subtract `TimeOffsetNanos` and `BiasNanos`; normalize the signed modulo-week difference in both directions; multiply positive travel time by `c = 299792458 m/s`. It validates that the uncorrected receiver TOW falls within one GPS week and refuses a result at or beyond half a week. The reported pseudorange uncertainty currently propagates only `ReceivedSvTimeUncertaintyNanos * c`; it is not a full uncertainty budget, satellite-clock-corrected range, or position accuracy.

TDD/verification receipts:
- Initial test-only compile failed because the new API did not exist yet (expected red phase).
- The final focused suite contains 17 cases covering nominal range/uncertainty, time-offset and fractional-bias signs, both modulo-week normalization directions, rollover-boundary behavior, missing full/fractional bias, clock discontinuity, state-bit gates, millisecond ambiguity, constellation/code type gates, invalid TOW/uncertainty, invalid/non-finite fields, receiver-TOW bounds and impossible range guards.
- Latest focused test receipt: `logs/gps-pseudorange-final-focused-20261027.log` and `logs/gps-pseudorange-final-focused-20261027.exit`.
- Full app/bridge JVM suite completed after the final travel-time guard: app 443 tests, 0 failures/errors, 3 skipped (440 passed); bridge 13/13 passed. Final log: logs/gps-pseudorange-final-full-jvm-20261027.log, exit 0.

Still open: no Android acquisition adapter, event-keyed clock/measurement join, navigation-message decoder, ephemeris/satellite-state calculation, WLS integration, public truth replay, or device accuracy validation has been implemented. Do not use this component to claim a solved or validated position.




## Current continuation references — 2026-10-30

For current status, read `state.md` first. The active phase plan is `docs/HORIZON_EXECUTION_ROADMAP_2026-10-30.md`; source retrieval and re-read instructions are in `docs/research/HORIZON_RESEARCH_INDEX_2026-10-30.md`; the first proposed code correction is `docs/superpowers/specs/2026-10-30-gps-signal-identity-design.md`. Update `state.md`, `docs/verification/EXECUTION_LOG_2026-10-30.md` and `docs/VERIFICATION_MATRIX_CURRENT.md` after every task. Historical receipts in this file remain historical and must not be treated as fresh verification.



## Current state and research cross-reference — 2026-10-30
Read `../../state.md` first, then `../research/HORIZON_RESEARCH_INDEX.md` and the active reliability spec. The GPS signal identity discrepancy (Android CODE_TYPE_C shared by L1 C/A and L2 C/A; Android L1 example 1575.45 MHz vs normative 1575.42 MHz) is now a P0 gate. Do not infer L1 from code type alone or treat the current SPP/WLS core as a complete PVT path.


## 2026-11-20 correction — current TimeOffsetNanos implementation state

Earlier text in this design document describes subtraction of `TimeOffsetNanos` following the retrieved Google MATLAB source. That description does not match the current untracked Horizon `GpsPseudorangeDeriver.kt`, which adds `TimeOffsetNanos` and whose current tests assert the positive direction. This continuation did not change the algorithm.

Android API documentation and Stanford `gnss_lib_py` 1.1.1 agree with addition; Google's `ProcessGnssMeas.m` subtracts. The real device trace has zero offset, so the source conflict remains unresolved. Treat both the old design statement and the current implementation as hypotheses pending a non-zero-offset real trace and a known-answer fixture. No sign change is authorized.
