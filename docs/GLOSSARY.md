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
| ECEF | Earth-Centered, Earth-Fixed Cartesian coordinate frame. |
| ECI | Earth-Centered Inertial coordinate frame. |
| ENU | East-North-Up local tangent coordinate frame. |
| Evidence status | Quality/state label such as OBSERVED, DERIVED, STALE, MISSING, FAILED or UNVERIFIED. |
| Event time | Time associated with the source measurement/callback, not when Horizon later persisted it. |
| CNAV | Civil Navigation message family used by modernized GPS signals; Horizon currently extracts selected header fields only for L2/L5 CNAV. |
| F/NAV | Galileo E5a navigation message; Horizon currently extracts the six-bit page-type field only. |
| HOW | GPS/QZSS LNAV Handover Word; Horizon extracts selected subframe/TOW fields and performs only a partial local HOW parity check. |
| I/NAV | Galileo E1 navigation message; Horizon extracts word type and selected type-5 WN/TOW header fields without assembling page pairs. |
| LNAV | Legacy GPS/QZSS navigation message; Horizon's current path is limited to TLM/HOW checks and selected header fields. |
| TLM | GPS/QZSS LNAV Telemetry Word; its preamble is checked by the partial Horizon parser. |
| TOWC | NavIC count of time-of-week in 12-second units in the legacy L5 C/A header path. |
| WN | Week Number field; a message-field extraction is not by itself a resolved full GNSS time. |
| FullBiasNanos | Android receiver clock field used in GNSS time conversion. |
| FullInterSignalBiasNanos (FISB) | Android-reported inter-signal bias term; its application and uncertainty must be tracked explicitly. |
| Fusion | Horizon's bounded temporal association, freshness and robust statistical diagnostics; not a shared-state ESKF/factor graph. |
| GPS L1 C/A | GPS legacy civilian code on L1; current pseudorange derivation path is restricted to this signal identity. |
| GNSS | Global Navigation Satellite System. |
| Ingress time | Monotonic time assigned by Horizon when a source observation enters the serialized service pipeline. |
| MAD | Median Absolute Deviation; a robust dispersion statistic used in Fusion's outlier-candidate score. |
| Model-generated | An output from a learned model; it is not raw receiver evidence. |
| Monotonic timestamp | Timestamp that advances monotonically within its clock domain and is suitable for elapsed-time comparisons when domains match. |
| NLOS | Non-Line-Of-Sight reception; the receiver obtains a reflected/indirect signal rather than the direct path. |
| OMM | Orbit Mean-Elements Message; catalog record format preserving orbital elements and source epoch/provenance. |
| OOD | Out-of-distribution input; a device/environment/feature pattern outside validated training coverage. |
| PVT | Position, Velocity and Time solution. |
| PDR | Pedestrian Dead Reckoning; here, a service-owned relative step/heading displacement tracker that does not publish a location fix. |
| Receiver parity status | Android GNSS navigation callback metadata (`PASSED`, `REBUILT` or `UNKNOWN`); not independent Horizon parity validation. |
| Local decoder validation | Horizon's message-specific partial parse/check status; it is not interchangeable with receiver-reported parity. |
| Callback receipt time | The UTC wall-clock time Horizon records when an Android callback arrives; not the satellite navigation-message epoch. |
| Emergency continuity | Explicitly enabled GNSS-loss foreground mode; its step component reports relative displacement only. |
| Pseudorange | Code-based apparent range derived from signal travel time; it includes clock and propagation biases and is not simply geometric distance. |
| SGP4 / SDP4 | Simplified General Perturbations near-Earth / deep-space analytical orbit propagation models. |
| SPP | Single Point Positioning; receiver position solved from pseudorange observations and satellite states. |
| SPP/WLS | Single-epoch four-state weighted least-squares numerical core in this repository; currently isolated from live GNSS acquisition. |
| TOW | Time Of Week, a time coordinate within a GNSS week. |
| TEME | True Equator, Mean Equinox frame used by SGP4/SDP4 output. |
| TimeOffsetNanos | Android per-measurement timing offset; preserve its sign and units during pseudorange conversion. |
| UTC | Coordinated Universal Time; wall-clock timestamps are not interchangeable with Android elapsed realtime. |
| WLS | Weighted Least Squares; estimates a state while weighting observations by their uncertainty model. |
| Sequence number | Per-session monotonic record order; not a timestamp. |
| SHADOW mode | Model inference may be evaluated but does not replace the legacy selected value. |
| SoftAP | ESP32-hosted Wi-Fi access point; disabled unless a valid local password is supplied. |
