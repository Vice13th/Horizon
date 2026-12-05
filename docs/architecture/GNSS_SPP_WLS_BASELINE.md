# GNSS-only SPP/WLS baseline — contract and validation gates

**Status:** Experimental pure-Kotlin numeric core, local-only. Not connected to Android raw GNSS acquisition or the Fusion UI. Synthetic tests only; no real-world positioning accuracy is claimed.

## 1. Scope

SppWlsBaseline solves a single measurement epoch using one constellation and four unknowns:

- Receiver ECEF position [x_r, y_r, z_r] in metres.
- One receiver clock bias b_r in metres relative to that epoch's constellation time.

It receives already-derived pseudoranges, satellite ECEF coordinates, per-observation standard deviations, and explicit corrections. It does not parse Android GnssMeasurement callbacks, decode navigation messages, create satellite ephemerides, or derive pseudorange from Android clock fields.

## 2. Observation and model contract

For a single, internally consistent constellation/time system, the modeled code pseudorange is:

P̂ᵢ = ρᵢ(x_r, x_s,ᵢ) + b_r − b_s,ᵢ + dᵢ

where:

- ρᵢ is Euclidean geometric range from the receiver trial state to the supplied satellite ECEF coordinates. Satellite coordinates must already be expressed in a consistent ECEF frame, with transmit-time state and Earth-rotation/Sagnac treatment completed by the upstream provider where required.
- b_r is receiver clock bias in metres.
- b_s,ᵢ = c·δt_s,ᵢ is the satellite clock bias in metres and is subtracted by this model.
- dᵢ is a signed additive pseudorange model correction in metres (for example, modeled ionospheric and tropospheric terms, plus any other explicitly defined signal corrections). Its sign and time/signal convention must be documented by the producer.
- σᵢ > 0 is the standard deviation in metres used for weighting; it must account for the actual upstream observation quality model, not just a convenient constant.

The core minimizes weighted squared residuals using weights wᵢ = 1/σᵢ² and a Gauss–Newton update to the 4-state vector. It reports residuals, weighted RMS, maximum absolute normalized residual, iteration count, and a Gaussian-elimination pivot-ratio stability proxy. That proxy is not a formal matrix condition number. The implementation currently does not emit the full covariance matrix.

## 3. Deliberate abstention rules

The core returns a non-solution status rather than a position when:
- Fewer than four valid observations are supplied.
- Any required numeric input or correction is invalid/non-finite, or the uncertainty is non-positive.
- The same constellation/SVID identity appears more than once in an epoch.
- More than one constellation is mixed into the four-state model. There are no inter-system clock-bias states; adding a second constellation requires explicit extra state(s) and enough observations/independent geometry.
- The normal-equation solve is singular/unstable, iteration does not converge, or the maximum normalized residual exceeds the configured gate.

SppWlsResult.outcomeVerified remains false. SOLVED means only that the provided model and inputs passed the mathematical gates; it is not a certified user location, integrity guarantee, device-validation result, or evidence of improved accuracy.

## 4. Required upstream GNSS pipeline (not implemented)

Before this core may be wired to Android measurements, separate typed components must implement and test the following:

1. **Measurement/time eligibility:** preserve constellation and signal identity, measurement state flags, receive-time uncertainty, satellite-time uncertainty, code-lock state, frequency, C/N0, and loss-of-lock/validity context. Do not replace unavailable Android fields with zero.
2. **Pseudorange derivation:** use the Android GNSS clock contract (TimeNanos, FullBiasNanos, optional BiasNanos, hardware time offsets and time uncertainties) and satellite's received time-of-week, correctly resolving week/TOW rollover and supported tracking states. Reject unsupported states and ambiguous time conversion instead of fabricating a range.
3. **Constellation time systems:** apply explicit GPS/Galileo/BeiDou/GLONASS/QZSS time relationships and signal-dependent delays as appropriate. A single clock state cannot silently absorb an unknown inter-system bias.
4. **Navigation-message decoder:** decode supported broadcast ephemeris and clock parameters from received navigation data (or consume a separately verified navigation-data provider); raw message storage alone is not decoded ephemeris.
5. **Satellite state at transmission epoch:** compute satellite state from the correct broadcast ephemeris, satellite clock, relativistic term and signal group delay; iterate signal transmission time as necessary; consistently account for Earth rotation between transmission and reception frames.
6. **Corrections and uncertainty:** document ionosphere/troposphere model and sign, signal-specific code bias, multipath/NLOS screening, elevation/C/N0-based weighting, known hardware delays, and uncertainty propagation. A correction of unknown sign, epoch, or provenance must not be passed as a valid number.
7. **Epoch policy and integrity:** require enough satellites with independent geometry, check geometric diversity, normalized residuals and the covariance/position uncertainty, and keep exclusion decisions traceable. Residuals alone do not guarantee integrity or detect coherent faults.

Android raw GNSS guide: https://developer.android.com/develop/sensors-and-location/sensors/gnss
Android raw measurement guide: https://developer.android.com/static/develop/sensors-and-location/sensors/gnss/downloads/using_gnss_raw_measurements_on_android_devices.pdf
GnssMeasurement API: https://developer.android.com/reference/android/location/GnssMeasurement
GnssClock API: https://developer.android.com/reference/android/location/GnssClock

## 5. Validation plan before user-facing integration

- Unit tests for each clock/time conversion and each supported constellation/signal, including week boundary, rollover, missing optional fields, uncertainty thresholds, invalid tracking states, clock discontinuities and non-finite input.
- Synthetic geometry with known state for solver correctness, singular/poor geometry, bad measurement outliers, uncertainty weighting, non-convergence and residual rejection.
- Replay a public Smartphone Decimeter Challenge sequence with its epoch-matched ground truth; separately evaluate on a distinct dataset/field route to avoid tuning and reporting on the same sequence.
- Compare against relevant available phone fused-location output and a documented reference implementation; report horizontal error median, 68th/95th percentile, outlier rate, availability, continuity, latency and time-to-first-fix.
- Keep ablation and data provenance explicit. Do not transfer a published paper's accuracy improvement to Horizon.
- Only after offline replay passes, integrate via an explicit capability gate. Device testing should use a user-authorized safe session and should record device/OEM, chipset and OS version.

Candidate reference literature/data:
- Google Android raw GNSS documentation and Smartphone Decimeter Challenge: https://developer.android.com/develop/sensors-and-location/sensors/gnss
- Weng & Ling (2023), Localization with Noisy Android Raw GNSS Measurements: https://arxiv.org/abs/2309.08936; reference research implementation (MATLAB): https://github.com/AILocAR/androidGnss
- Park et al. (2023), Precise Position Estimation Using Smartphone Raw GNSS Data Based on Two-Step Optimization: https://doi.org/10.3390/s23031205
- UrbanNav multi-sensor GNSS dataset paper: https://navi.ion.org/content/70/4/navi.602

## 6. Present evidence

- **VERIFIED (synthetic test):** six constructed observations can recover the designed four-state solution with the test's tolerance under the implemented single-constellation model.
- **VERIFIED (guardrail tests):** insufficient-observation, duplicate-satellite, non-finite input and mixed-constellation cases abstain rather than returning a fix.
- **NOT IMPLEMENTED:** Android callback → pseudorange → decoded ephemeris → satellite ECEF/clock → WLS end-to-end path; GNSS DOP; covariance output; replay/ground-truth evaluation; Fusion UI/service integration.
- **UNVERIFIED:** any real-world error, integrity, availability, power or time-to-fix performance.
- **Build/test receipt:** the latest recorded serialized gate is in `docs/verification/FUSION_LAB_EXECUTION_AUDIT_2026-10-25.md` and `docs/verification/HORIZON_DOCUMENTATION_AND_ARTIFACT_REFRESH_2026-10-25.md`: 88 Gradle tasks; 426 app tests, zero failures/errors, three skipped; Bridge passed; propagation-contract `NO-SOURCE`. This is software verification only and does not close the GNSS pipeline or ground-truth gates.
