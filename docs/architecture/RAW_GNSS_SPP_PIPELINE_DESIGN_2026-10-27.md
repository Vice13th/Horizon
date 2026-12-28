# Raw GNSS → SPP/WLS pipeline — implementation and remaining gates

**Original design record:** 2026-10-27
**Current source review:** 2026-12-28
**Status:** several early stages are now implemented in source; the complete satellite-state/PVT chain remains incomplete.

## Implemented source stages

1. **Raw event capture:** Android GNSS clock and measurement callbacks are stored as distinct observation types with `eventElapsedRealtimeNanos`, monotonic timestamp and provenance/evidence fields.
2. **Exact event association:** `GpsRawObservationAdapter` joins each raw measurement to exactly one clock row using the exact event timestamp. Missing/duplicate clock rows or malformed payloads abstain.
3. **Clock continuity:** the adapter tracks `HardwareClockDiscontinuityCount` and anchors the receiver time calculation to the first valid FullBias in a continuous segment.
4. **GPS L1 C/A pseudorange derivation:** `GpsPseudorangeDeriver` applies strict GPS/code/frequency/state/time gates, GPS week normalization and optional FullInterSignalBias correction.
5. **Session diagnostics:** `SessionAnalysisEngine` includes derived/abstained counts, latest diagnostic samples and reason counts.

## Implemented but isolated numerical solver

`SppWlsBaseline` accepts already-derived pseudoranges and satellite ECEF coordinates. It solves a four-state, single-epoch model with weighted Householder QR/column pivoting and Jacobi-SVD rank/condition checks. It is tested with synthetic observations and is not called by the raw observation adapter/session analysis path.

## Not implemented as a connected chain

- Full broadcast-message/frame decoding, cross-page assembly and qualification into broadcast ephemeris. The current ConstellationNavDecoder implements selected header diagnostics only; see [decoder reference](GNSS_NAVIGATION_MESSAGE_DECODER_REFERENCE.md).
- Satellite clock correction and satellite position/velocity at the signal transmission epoch.
- Full signal/time-system support beyond GPS L1 C/A.
- Complete group-delay, relativistic, Sagnac/Earth-rotation and atmospheric correction chain.
- A multi-constellation state with explicit inter-system clock biases.
- Full measurement covariance and propagation to position covariance/DOP.
- Independent ground-truth replay, cross-device evaluation and integrity/protection-level qualification.

## Required scientific gates

### A. Time and signal identity
Pin the Android API/version semantics for TimeNanos, FullBiasNanos, BiasNanos, TimeOffsetNanos, received SV time, code type, carrier frequency, state flags and inter-signal biases. Test week rollover, missing fields and clock discontinuities with independent reference vectors.

### B. Navigation data and satellite state
Decode only explicitly supported message formats. Check satellite health, issue-of-data consistency, ephemeris age/fit interval, satellite clock, relativistic terms and signal group delay. Compute the state at signal transmit time and account for Earth rotation consistently.

### C. Measurement model and weighting
Document the sign and units of each correction. Propagate uncertainty from clock/time, satellite state and correction models. Do not treat receiver-reported horizontal accuracy as ground truth.

### D. Independent evaluation
Use a legal dataset with verified reference provenance. Split by shared drive/session/trip/device/region to prevent leakage. Keep official test partitions sealed until the evaluation protocol is fixed. Report error distributions, availability, abstention and latency; separate software correctness from physical accuracy.

## References

- Android GNSS guide: https://developer.android.com/develop/sensors-and-location/sensors/gnss
- Android GnssClock API: https://developer.android.com/reference/android/location/GnssClock
- Android GnssMeasurement API: https://developer.android.com/reference/android/location/GnssMeasurement
- Google GNSS measurement tools: https://github.com/google/gps-measurement-tools

This document is a source-bound engineering gate, not evidence that the remaining stages are already complete.
