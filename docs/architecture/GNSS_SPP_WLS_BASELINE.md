# GNSS pseudorange and SPP/WLS — current implementation boundary

**Status (2026-12-13):** GPS L1 C/A pseudorange derivation and raw-observation adapter are implemented as diagnostic components. The single-epoch SPP/WLS solver is an isolated numerical core with synthetic tests and now models one receiver clock per represented constellation. The full raw-GNSS-to-PVT chain is not connected.

## 1. Current code components

- `acquisition/gnss/GnssObservationSource.kt`: captures Android GNSS measurement, clock and navigation-message observations with event-time context.
- `analysis/gnss/GpsPseudorangeDeriver.kt`: derives GPS L1 C/A code pseudorange from a typed measurement and matching clock sample.
- `analysis/gnss/GpsRawObservationAdapter.kt`: joins persisted clock and measurement rows by exact `eventElapsedRealtimeNanos`, tracks clock continuity and returns a bounded summary with abstention reasons.
- `analysis/SessionAnalysisEngine.kt`: invokes the adapter and includes the result in the session analysis snapshot.
- `analysis/gnss/SppWlsBaseline.kt`: single-epoch weighted least-squares solver for already-derived pseudoranges and supplied satellite ECEF coordinates; models `3 + K` states for K represented constellation codes.
- `analysis/gnss/DiagnosticSppBridge.kt`: isolated input validator requiring explicit compatible time/frame/source metadata, and currently restricted to one constellation.

The adapter does not invoke `SppWlsBaseline`; the solver is not the live positioning output of the app.

Galileo I/NAV decoding, CRC, CED assembly and broadcast reference-epoch ECEF/clock propagation now exist as separate diagnostics. The isolated 2026-12-13 additions also calculate reference-week ECEF-to-ENU geometry and report callback-order sequence findings. Navigation telemetry and raw identity discovery are separate pure diagnostic modules. None are connected to a live transmit-time join, Galileo pseudorange, or PVT path. [Latest validation](../GNSS_WORKSTREAM_VALIDATION_2026-12-13.md).

## 2. GPS L1 C/A derivation contract

Only GPS constellation, code type `C`, and the nominal GPS L1 carrier frequency are accepted. Required clock/measurement evidence includes:
- TimeNanos, negative FullBiasNanos and finite BiasNanos;
- a consistent HardwareClockDiscontinuityCount segment;
- received satellite time within a GPS week;
- GPS code-lock and TOW-decoded flags;
- no GPS millisecond ambiguity;
- finite TimeOffsetNanos and positive received-SV-time uncertainty.

The timing path uses integer nanosecond arithmetic for week normalization before conversion to seconds. The pseudorange is $P=c\Delta t$, with Android FullInterSignalBiasNanos subtracted when present. Satellite-only ISB is not applied a second time. The primary uncertainty uses received-SV-time uncertainty only; Full-ISB uncertainty remains separately reported.

All missing, unsupported, ambiguous, discontinuous, non-finite or non-physical cases abstain with a reason code. See [Numerical pipelines](../computation/NUMERICAL_PIPELINES.md) for the complete equations.

## 3. SPP/WLS input model

The solver expects a single epoch with:
- pseudorange $P_i$ in metres;
- satellite ECEF coordinates in metres;
- positive standard deviation $\sigma_i$ in metres;
- satellite clock correction $b_{s,i}=c\delta t_{s,i}$ in metres;
- signed additive correction $d_i$ in metres.

For K distinct raw constellation codes in the supplied epoch, the unknown vector is $[x_r,y_r,z_r,b_{r,c_1},\dots,b_{r,c_K}]^T$, where receiver position and each per-constellation receiver clock bias are in metres.

$$
\hat P_i=\rho_i+b_{r,c(i)}-b_{s,i}+d_i,
\qquad
v_i=P_i-\hat P_i,
\qquad
w_i=1/\sigma_i^2
$$

The implementation uses Gauss–Newton linearization and solves the weighted design matrix using Householder QR with column pivoting. A one-sided Jacobi SVD of the small $R$ factor is used for numerical rank and 2-norm condition estimation. Normal equations are not formed.

Default gates: at least `max(4, 3 + K)` observations, up to 12 iterations, 1e-4 m update convergence, maximum normalized residual 8 and maximum design-matrix condition number 1e12. Duplicate satellite identities are rejected. The solver allocates a separate clock per constellation but does not convert time systems, calibrate inter-system/signal biases, or establish that mixed-constellation input ranges are physically compatible. The isolated diagnostic bridge currently accepts one constellation only.

## 4. Output meaning

A `SOLVED` status means only that the supplied mathematical inputs passed the solver's numerical checks. It does not certify the physical correctness of satellite states/corrections or the accuracy of the returned ECEF state.

The solver does not currently return a covariance matrix or DOP. Residual redundancy exists only when the observation count exceeds the dynamic state dimension `3 + K`; the result exposes the dimension and whether residual redundancy is available.

## 5. Required upstream and validation work

Before claiming an independent PVT solution:
1. decode and qualify supported broadcast navigation messages into ephemerides;
2. compute satellite clock and satellite ECEF state at signal transmission time;
3. handle time systems, group delays, relativistic terms and Earth rotation consistently;
4. define signal-specific ionosphere/troposphere corrections and uncertainty propagation;
5. independently qualify time-system conversion, signal identity, inter-system/signal biases and uncertainty before allowing mixed constellations into an operational path;
6. validate with fixed, group-disjoint replay partitions and independent reference truth;
7. report horizontal/vertical error distributions, availability, abstention, latency, power and device/OEM dependence;
8. add covariance/DOP and integrity methods only with separately reviewed assumptions.

## 6. Existing tests and evidence

Tests exercise GPS L1 C/A timing/clock eligibility, event-key adapter behavior, week normalization and the WLS solver's synthetic recovery/abstention/stability cases. They do not establish real-world position accuracy, live satellite-state correctness, NLOS detection or integrity.
