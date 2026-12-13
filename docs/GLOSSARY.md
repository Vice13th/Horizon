# Horizon glossary

| Term | Meaning in this repository |
|---|---|
| AGC | Automatic Gain Control; receiver-reported signal-level context. It is not a direct calibrated measurement of multipath or interference by itself. |
| Android Raw GNSS | Per-satellite measurements and receiver clock fields exposed by Android's GNSS measurement API. |
| C/N0 | Carrier-to-noise density ratio, commonly reported in dB-Hz. |
| COBS | Consistent Overhead Byte Stuffing; encodes a byte stream so zero can delimit frames. |
| Capability state | Whether a feature/source is supported or currently available; not proof of received measurement data. |
| CRC-16/CCITT-FALSE | 16-bit frame-integrity check using initial value 0xFFFF and polynomial 0x1021. |
| Derived evidence | A deterministic result computed from observed evidence and an explicit method. |
| Decision tensor | A versioned fixed-order vector derived from one committed Fusion window. It carries a feature-spec identity and a missing-channel mask; it is not itself a model prediction. |
| ECEF | Earth-Centered, Earth-Fixed Cartesian coordinate frame. |
| ECI | Earth-Centered Inertial coordinate frame. |
| ENU | East-North-Up local tangent coordinate frame. |
| Evidence status | Quality/state label such as OBSERVED, DERIVED, STALE, MISSING, FAILED or UNVERIFIED. |
| Event time | Time associated with the source measurement/callback, not when Horizon later persisted it. |
| FullBiasNanos | Android receiver clock field used in GNSS time conversion. |
| FullInterSignalBiasNanos (FISB) | Android-reported inter-signal bias term; its application and uncertainty must be tracked explicitly. |
| Fusion | Horizon's bounded temporal association, freshness and robust statistical diagnostics; not a shared-state ESKF/factor graph. |
| Fusion advisory | A bounded, rule-based review outcome over a committed Fusion window. `NO_RULE_TRIGGERED` is not a finding of normality, and the advisory does not alter navigation outputs. |
| GPS L1 C/A | GPS legacy civilian code on L1; current pseudorange derivation path is restricted to this signal identity. |
| GNSS | Global Navigation Satellite System. |
| Ingress time | Monotonic time assigned by Horizon when a source observation enters the serialized service pipeline. |
| MAD | Median Absolute Deviation; a robust dispersion statistic used in Fusion's outlier-candidate score. |
| Model-generated | An output from a learned model; it is not raw receiver evidence. |
| Model accuracy / calibration | Measured performance on independent labeled evaluation data. Neither is available for Horizon's current Fusion advisory because no validated neural model/runtime/evaluation receipt is shipped. |
| Missing-channel mask | Bit mask identifying absent decision-tensor channels. A zero placeholder is missing only when its bit is set. |
| Monotonic timestamp | Timestamp that advances monotonically within its clock domain and is suitable for elapsed-time comparisons when domains match. |
| NLOS | Non-Line-Of-Sight reception; the receiver obtains a reflected/indirect signal rather than the direct path. |
| OMM | Orbit Mean-Elements Message; catalog record format preserving orbital elements and source epoch/provenance. |
| OOD | Out-of-distribution input; a device/environment/feature pattern outside validated training coverage. |
| PVT | Position, Velocity and Time solution. |
| Pseudorange | Code-based apparent range derived from signal travel time; it includes clock and propagation biases and is not simply geometric distance. |
| SGP4 / SDP4 | Simplified General Perturbations near-Earth / deep-space analytical orbit propagation models. |
| SPP | Single Point Positioning; receiver position solved from pseudorange observations and satellite states. |
| SPP/WLS | Single-epoch weighted least-squares numerical core. The state is three receiver-position components plus one receiver-clock bias per represented constellation (`3 + K`); currently isolated from live GNSS acquisition. |
| TOW | Time Of Week, a time coordinate within a GNSS week. |
| TEME | True Equator, Mean Equinox frame used by SGP4/SDP4 output. |
| TimeOffsetNanos | Android per-measurement timing offset; preserve its sign and units during pseudorange conversion. |
| UTC | Coordinated Universal Time; wall-clock timestamps are not interchangeable with Android elapsed realtime. |
| WLS | Weighted Least Squares; estimates a state while weighting observations by their uncertainty model. |
| Sequence number | Per-session monotonic record order; not a timestamp. |
| SHADOW mode | Model inference may be evaluated but does not replace the legacy selected value. |
| SoftAP | ESP32-hosted Wi-Fi access point; disabled unless a valid local password is supplied. |
| CED | Galileo Clock and Ephemeris Data; nominal I/NAV words 1-4. |
| IODnav | Galileo issue of navigation data; full 10-bit identifier, not absolute freshness. |
| CRC-24Q | 24-bit cyclic redundancy check; matching CRC is not authentication. |
| GST | Galileo System Time; modulo-week resolution is implemented only with caller-supplied epoch bounds, while an independently established absolute epoch and time-system conversion remain open gates. |
| GTRF | Galileo Terrestrial Reference Frame. |
| BGD | Broadcast Group Delay; signal-specific correction, excluded from current diagnostic clock. |
| SP3 | Precise satellite orbit and clock exchange format. |
| APC / CoM | Antenna phase center / center of mass; reference-point alignment is required for precise comparison. |
| SISRE | Signal-in-space range error; current raw SP3 comparisons are not fully aligned SISRE. |
| Diagnostic SPP bridge | Isolated fail-closed validator for a single-constellation SPP input set; it does not convert time systems or feed live positioning. |
| Diagnostic-only | Output is descriptive or experimental and is not an authoritative fix, authenticated navigation result, integrity claim or operational decision. |
| `K` (WLS state) | Number of distinct raw constellation codes represented in a solve; one receiver-clock parameter is modeled per code. |
