# Horizon numerical pipelines — equations, units and limits

This document describes the computations implemented in the public source snapshot. It deliberately separates observation summaries, range derivation, positioning, Fusion diagnostics and orbit prediction.

## 1. Time and observation identity

Android GNSS data can contain several time values with different meanings. Horizon preserves monotonic event time (`elapsedRealtimeNanos`) and uses the exact `eventElapsedRealtimeNanos` value to associate a measurement callback with its matching clock callback. It does not join by adjacent database row, SVID, UTC timestamp or nearest-time guess.

For sensor/radio cross-source association, the timestamp domain must be comparable. Rows with missing or incompatible event-time domains are excluded from temporal joins rather than treated as simultaneous.

## 2. GPS L1 C/A pseudorange derivation

**Implementation:** `GpsPseudorangeDeriver`, `GpsRawObservationAdapter`
**Runtime use:** the adapter is called by `SessionAnalysisEngine` to produce diagnostic counts/samples. It does not feed the SPP solver.

### 2.1 Eligibility

The deriver accepts GPS constellation only, code type `C` (GPS L1 C/A), nominal L1 carrier frequency 1575.42 MHz, a valid negative Android `FullBiasNanos`, finite `BiasNanos`, nonnegative `TimeNanos`, a matching continuous hardware-clock segment, GPS code-lock and TOW-decoded state bits, no millisecond ambiguity, valid received satellite time and positive finite transmit-time uncertainty.

Unsupported signal identity, missing fields, clock discontinuity, invalid time or non-physical range returns a reason-coded abstention. It does not substitute zero.

### 2.2 Receiver and transmit time

Let:

- $T$ = Android `TimeNanos`;
- $F$ = current `FullBiasNanos`;
- $F_0$ = first valid FullBias anchor in the current continuous hardware-clock segment;
- $B$ = fractional `BiasNanos`;
- $\Delta_o$ = measurement `TimeOffsetNanos`;
- $W=604{,}800{,}000{,}000{,}000$ ns = GPS week;
- $t_{sv}$ = `ReceivedSvTimeNanos`.

The GPS week index is computed from the current full bias:

$$
N_w = \operatorname{floorDiv}(-F,W)
$$

$$
T_{week}=N_w W
$$

The receiver time-of-week integer component is:

$$
T_{rx,ns}=T-F_0-T_{week}
$$

The receive TOW in seconds is:

$$
t_{rx}=(T_{rx,ns}+\Delta_o-B)\times10^{-9}
$$

The satellite transmit TOW is:

$$
t_{tx}=t_{sv}\times10^{-9}
$$

For travel-time arithmetic, the implementation first differences the integer nanosecond epochs, then normalizes the difference to the nearest signed GPS-week interval. This avoids avoidable floating-point cancellation from independently converting large epoch values to `Double`.

$$
\Delta t =
\left(
\operatorname{normalizeWeek}(T_{rx,ns}-t_{sv})
+\Delta_o-B
\right)\times10^{-9}
$$

The raw code pseudorange is:

$$
P_{raw}=c\Delta t
$$

where $c=299{,}792{,}458\;m/s$.

When Android provides `FullInterSignalBiasNanos`, the code applies the documented correction:

$$
P=P_{raw}-c\cdot FISB\cdot10^{-9}
$$

The satellite-only ISB is a component of the full bias and is not subtracted a second time. Full-ISB uncertainty is retained separately; the implementation does not combine it with the primary range uncertainty without a validated covariance model.

The current primary uncertainty is:

$$
\sigma_P = \sigma_{t_{sv}}\cdot c\cdot10^{-9}
$$

where $\sigma_{t_{sv}}$ is Android's reported received-satellite-time uncertainty in nanoseconds. This is not a complete measurement covariance and is not a position-accuracy estimate.

### 2.3 Clock continuity and abstention

The adapter groups clock observations by exact event timestamp. It rejects missing or ambiguous clock events. It tracks `HardwareClockDiscontinuityCount` and anchors `TimeNanos` to the first valid `FullBiasNanos` in each continuous segment. A discontinuity invalidates the transition event; subsequent events use the new segment anchor.

Only GPS L1 C/A is accepted. Other constellations, code types and frequencies abstain. This is intentional: a single receiver-clock state must not silently absorb inter-system or inter-signal time offsets.

## 3. Single-epoch SPP/WLS numerical core

**Implementation:** `SppWlsBaseline`
**Runtime use:** isolated numerical core; current app session analysis does not call it. Unit tests use constructed/synthetic observations.

The solver accepts one epoch of already-derived pseudoranges, satellite ECEF coordinates, per-observation standard deviations, satellite clock corrections and explicitly signed additional corrections.

### 3.1 State and measurement model

For the `K` constellations represented in the epoch, the unknown state is:

$$
\mathbf{x}=[x_r,y_r,z_r,b_{r,c_1},\dots,b_{r,c_K}]^T
$$

where receiver ECEF position $(x_r,y_r,z_r)$ and each per-constellation receiver clock bias $b_{r,c_j}$ are in metres. The minimum observation count is `3 + K`; redundant residual degrees of freedom exist only when `N > 3 + K`.

For satellite $i$:

$$
\hat P_i=\rho_i(\mathbf{x}_r,\mathbf{x}_{s,i})+b_{r,c(i)}-b_{s,i}+d_i
$$

- $\rho_i$: Euclidean geometric range between receiver trial position and supplied satellite ECEF position, metres;
- $b_{s,i}=c\delta t_{s,i}$: satellite clock bias correction, metres, subtracted by the model;
- $d_i$: signed additive correction in metres, e.g. a separately modeled propagation correction;
- $\sigma_i>0$: input standard deviation in metres.

Residual:

$$
v_i=P_i-\hat P_i
$$

Weight:

$$
w_i=\frac{1}{\sigma_i^2}
$$

### 3.2 Linearization and numerical solve

At each Gauss-Newton iteration, the weighted design row is:

$$
\mathbf{a}_i=
\frac{1}{\sigma_i}
\begin{bmatrix}
(x_r-x_{s,i})/\rho_i &
(y_r-y_{s,i})/\rho_i &
(z_r-z_{s,i})/\rho_i &
1
\end{bmatrix}
$$

and the weighted right-hand side is $v_i/\sigma_i$.

The implementation solves the weighted least-squares system directly with Householder QR and column pivoting. It does not form normal equations. A one-sided Jacobi SVD of the small $R$ factor is used to estimate numerical rank and the 2-norm condition number. The numerical core exposes one receiver-clock state per raw constellation code. It does not perform GST/GPST/BDT conversion or signal-bias calibration; callers must supply already compatible range and satellite-state inputs.

Default numerical guards:
- minimum observations: `max(4, 3 + K)`;
- maximum iterations: 12;
- position/clock update convergence threshold: $10^{-4}$ m;
- maximum normalized residual: 8;
- maximum weighted design-matrix condition number: $10^{12}$.

For one constellation, four observations are needed for four unknowns. For multiple constellations, each independent clock adds one unknown and one required observation. Residual redundancy is only available when observation count exceeds the state dimension; the result exposes `stateDimension` and `residualRedundancyAvailable` accordingly.

### 3.3 Abstention and output limits

The solver rejects insufficient observations, invalid/non-finite values, duplicate satellite identities, singular geometry, excessive condition number, non-convergence and residual-gate failures. It does not reject multiple constellations merely because they differ; instead it allocates an independent clock state for each. This is a numerical model change, not validation of mixed-system time alignment.

`DiagnosticSppBridge` is an opt-in validation seam around the existing solver. It currently accepts a single constellation only and abstains on missing epochs, incompatible time scales, non-ECEF states, excessive state age, duplicate satellites, invalid uncertainty, or mixed state provenance. Its output is always `DIAGNOSTIC_UNVERIFIED`; it is not wired into session analysis.

A `SOLVED` result means the supplied mathematical inputs passed the implemented numerical gates. It does **not** mean:
- the supplied satellite states or corrections are physically correct;
- the result is an independently verified location;
- integrity or protection levels are available;
- the solver has covariance/DOP output;
- the solver has been validated against a live device or independent ground truth.

Galileo nominal I/NAV decoding, typed CED, diagnostic age screening and reference-epoch broadcast satellite clock/ECEF now exist in isolation. The GST week resolver disambiguates the broadcast week modulo 4096 only when supplied inclusive GST epoch bounds identify one era. A historical screening helper can associate CRC-qualified word 5 and word 6 fields by session, SVID, a 120-second monotonic window and equal TOW; it has synthetic tests but has not been validated against real captures. Neither component derives or validates the epoch bounds. Absolute GST anchoring, GST/GPST/UTC conversion and GGTO, receiver timing uncertainty, qualified ephemeris health, signal-transmission-time integration, Sagnac/Earth-rotation treatment, BGD, atmospheric models, multi-constellation clock states and full uncertainty propagation remain upstream requirements. These components are not wired into live WLS/PVT. See the [GST technical handoff](../HANDOFF_GST_WEEK_RESOLUTION_2026-12-13.md).

## 4. Fusion and robust observation diagnostics

**Implementation:** `FusionAnalysisEngine`, `SessionAnalysisEngine`.

Fusion is a deterministic diagnostic layer. It extracts an allowlist of numeric features, summarizes source freshness and performs event-time associations. It does not estimate a common position, velocity, attitude or physical state.

### 4.1 Event-time association

The default cross-source tolerance is 500,000,000 ns (500 ms). Associations are considered only for comparable Android elapsed-realtime timestamps, eligible evidence states and rows within the source-specific freshness limit. The returned association list is capped at 500; additional eligible pairs are counted as truncated rather than materialized without bound.

Default freshness limits are source-dependent: GNSS 10 s, sensors 5 s, Bluetooth/BLE 30 s, cellular 60 s, Wi-Fi 120 s, and 60 s for other sources.

### 4.2 Median absolute deviation screen

For each feature/unit group with at least five fresh eligible samples:

$$
m=\operatorname{median}(x_i)
$$

$$
MAD=\operatorname{median}(|x_i-m|)
$$

$$
z_{robust}=0.6744897501960817\cdot\frac{x_i-m}{MAD}
$$

The default review threshold is $|z_{robust}|\geq3.5$. Groups with non-finite or zero MAD do not produce an outlier score.

This is a robust statistical screen, not a calibrated probability, causal diagnosis, spoofing detector, NLOS classifier or integrity guarantee. Baseline contamination and non-stationarity can change its behavior.

## 5. Session-level descriptive metrics

`SessionAnalysisEngine` also reports descriptive statistics from stored observations:
- mean C/N0 in dB-Hz;
- AGC minimum/maximum/spread and whether values are unavailable, constant or varying;
- serving-cell RSRP in dBm when serving-cell rows exist, otherwise available cellular RSRP;
- average visible satellite count and distinct satellite keys from GNSS status;
- sensor vector magnitude $\sqrt{x^2+y^2+z^2}$ in the source unit;
- sequence gaps and source/ingestion timestamp regressions.

These values characterize the collected data stream. They do not establish receiver calibration or independent signal truth. Android-reported SBAS visibility/used-in-fix is not evidence that SBAS corrections were decoded and applied.

## 6. Orbital propagation and observer geometry

The orbital subsystem consumes catalog orbital elements and delegates propagation to the SGP4/SDP4 backend. SGP4 handles near-Earth regimes and SDP4 handles deep-space regimes according to the selected backend implementation and its model assumptions.

The propagated inertial state is transformed to Earth-fixed coordinates, then to the observer's local East-North-Up frame:

$$
\begin{bmatrix}E\\N\\U\end{bmatrix}
=R_{ENU\leftarrow ECEF}
(\mathbf r_{sat,ECEF}-\mathbf r_{obs,ECEF})
$$

Range:

$$
r=\sqrt{E^2+N^2+U^2}
$$

Elevation:

$$
el=\arcsin(U/r)
$$

Azimuth (normalized to $[0,2\pi)$):

$$
az=\operatorname{atan2}(E,N)
$$

The current topocentric implementation also computes a radial range-rate projection from relative position and satellite velocity. These are predicted geometry values, not measured GNSS ranges. Frame, epoch, time-scale, catalog age and identity mapping remain part of the validity contract.

## 7. Neural computation boundary

No neural network is executed by the public Neural Lab screen. The current CSV parser computes aggregate import statistics only. The `GnssMlPolicy` class is a guarded integration seam; it is not a model.

Private research has explored self-supervised feature reconstruction and future supervised satellite-wise models, but the private dataset and model artifacts are not included in this repository. See [Neural Lab and ML status](../neural-lab/README.md).

## 7a. Galileo broadcast propagation diagnostics

Kepler equation is solved using Newton iteration; second-harmonic corrections apply to argument of latitude, radius and inclination, with Earth rotation in the ascending node. Clock polynomial uses a separate toc reference and adds eccentricity relativity. Inputs use explicit seconds relative to reference GST week; outputs are GTRF/ECEF meters and clock seconds. The 7,200 s age bound is a diagnostic gate, not a broadcast validity guarantee. [External replay and limits](../GNSS_EXTERNAL_VALIDATION_CHECKPOINT_2026-12-09.md).

## 8. End-to-end positioning chain: missing components

A production-quality independent GNSS solution would still need a separately verified chain:

1. eligible, identity-preserving raw measurements and clock epochs;
2. constellation/time-system conversion and signal-specific code/bias policy;
3. supported navigation-message decoding into valid broadcast ephemerides;
4. satellite clock and ECEF state at signal transmission time;
5. Earth-rotation, relativistic, group-delay and atmospheric corrections;
6. defensible observation uncertainty and geometry screening;
7. multi-constellation state design where applicable;
8. independent replay against surveyed/qualified truth;
9. availability, error distribution, integrity, latency, power and device-generalization evaluation.

Do not infer completion of this chain from the presence of individual components or unit tests.
