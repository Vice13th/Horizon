# GNSS Signal Quality and Anomaly Detection

## Abstract

This review identifies which signal-quality and integrity indicators can be
derived from Android raw GNSS observations, which require a complete
navigation solution, and which require receiver-level RF data that Android
does not expose. The evidence supports an explainable, evidence-preserving
detector for measurement discontinuities and signal-quality changes. It does
not support classifying a phone as spoofed, jammed, multipath-affected, or
NLOS from C/N0 and satellite status alone.

Horizon already computes several bounded diagnostics, including C/N0 baseline
shifts, AGC indicators, ADR/range-rate consistency, and receiver-clock
continuity. The next step is to make those outputs an auditable, navigable
health view and to add only detectors not already covered. Navigation-message
decoding and independently validated satellite states are prerequisites for
range residual and geometry-based checks. Learned classification, PVT
protection levels, and security alarms remain gated on labelled, device-diverse
evidence and independent validation.

## Scope and evidence vocabulary

This is an implementation-oriented review of public papers and Android
platform contracts. It distinguishes:

- **Directly observed:** values or state flags delivered by Android callbacks.
- **Derived candidate:** a deterministic statistic from timestamped observations;
  it describes an inconsistency and is not a physical-cause diagnosis.
- **Pipeline-dependent:** requires ephemeris, satellite state, corrections, or
  an independently validated navigation solution.
- **Receiver-dependent:** requires RF or tracking-loop evidence not available
  through the general Android measurement API.

An anomaly candidate must retain its source observations, signal identity,
measurement units, event-time window, detector method, threshold version, and
reason. No candidate is ground truth or a calibrated probability unless
separately established by validation.

## Findings from the literature

### Android observations are not ready-made observables

Zangenehnejad, Jiang, and Gao explain that Android exposes raw clock and
measurement fields, while pseudorange, carrier phase, and Doppler observations
must be derived by the application. Their analysis identifies cross-observable
inconsistency and device/logger-dependent biases that can propagate into cycle
slip detection and positioning. Therefore, derived ranges and phase/Doppler
consistency checks need explicit signal/time-system handling and unit tests;
the application must not silently treat an Android field as a validated
RINEX-quality observable.

### Smartphone signal quality is device- and signal-dependent

Zhu et al. analyze C/N0, cycle slips, carrier-phase drift, and pseudorange
residuals for smartphone GPS, BeiDou, and GLONASS data. They report materially
different error behavior by constellation and C/N0, and describe cases where
carrier-phase drift and receiver-generated cycle-slip indications were not
sufficient by themselves. This supports per-signal baselines and an explicit
unknown/insufficient-evidence result rather than universal thresholds.

Hu, Yi, and Bisnath quantify smartphone range errors using reference receiver
data and varied driving environments. Wang et al.'s multipath/NLOS classifier
uses a combination of elevation, C/N0, pseudorange residual, and pseudorange
rate consistency, with RINEX observations and GNSS/INS positioning to validate
the signal labels. These studies support exposing multiple evidence features,
but do not justify promoting the classifier to Horizon before its live
multi-GNSS range and satellite-state inputs and independent truth data exist.
They also show why neither C/N0 nor elevation alone reliably identifies LOS,
multipath, or NLOS.

### Android AGC/C/N0 checks are useful screening evidence, not authentication

Wesson et al.'s Power-Distortion detector combines received-power and
correlation-profile-distortion measurements in a Bayesian decision rule.
Android's own [GNSS interference guidance](https://developer.android.com/develop/sensors-and-location/sensors/gnss-spoof-jam)
separately describes experimental screening checks using changes in C/N0,
automatic gain control (AGC), and (for one check) network time. It explicitly
warns that these checks do not catch all interference and will miss a
condition that is already present when observation begins. These Android
checks justify an explainable `potential interference indicators` panel, not
an authenticated spoofing/jamming verdict. A phone application without RF
correlation measurements, calibrated receiver behavior, and validated
labeled attacks must keep the distinction explicit.
AGC availability and granularity vary by Android version and device; the event
may contain no AGC records. On newer APIs, AGC records carry constellation and
carrier-frequency identity, not a satellite identity. Compare them only at
their reported granularity rather than joining them to individual satellites.
The documented network-time comparison also depends on an external time source
and inherits that source's trust limitations.

Radoš, Brkić, and Begušić's survey groups threat methods into signal-quality
and correlator monitoring, power/AGC/C/N0 monitoring, antenna arrays, data-bit
and time checks, pseudorange/PVT consistency, and learned classifiers. The
required inputs vary substantially; many methods require correlator outputs,
multiple antennas, trusted timing, a PVT solution, or labeled training data.
The category name alone is not evidence that a phone app can implement the
method.

### Constellation decoders are distinct signal-format implementations

Android's [`GnssNavigationMessage` contract](https://developer.android.com/reference/android/location/GnssNavigationMessage)
reports a navigation-message `type`, message/submessage IDs, status, and
packed bytes. The type identifies the format; SVID alone is not a safe decoder
dispatch key. Each decoder must preserve the original bytes and receiver
status, validate format-specific length/parity/CRC, handle padding and message
sequencing, and expose an explicit unsupported/invalid result. Do not treat
Android's generic `STATUS_UNKNOWN` as a parity success.

`STATUS_PARITY_PASSED` and `STATUS_PARITY_REBUILT` are receiver-reported
metadata, not a substitute for application-level frame assembly, message
identity checks, ephemeris consistency validation, or known-vector tests.

| Android message format | Important format distinction | Primary reference |
|---|---|---|
| GPS L1 C/A (`TYPE_GPS_L1CA`) | Ten 30-bit words per subframe, packed MSB-first in 40 bytes; skip the two non-data high bits in each word | Android `GnssNavigationMessage`; GPS IS |
| GPS L2-CNAV, L5-CNAV, and CNAV-2 | Separate modern GPS formats; do not route them through an L1 C/A word parser | Android `GnssNavigationMessage`; signal-specific GPS IS |
| Galileo F/NAV (`TYPE_GAL_F`) | 238 data bits per word (sync/tail excluded), packed in 30 bytes | Android `GnssNavigationMessage`; Galileo OS SIS ICD |
| Galileo I/NAV (`TYPE_GAL_I`) | Even/odd page parts form 228 data bits, packed in 29 bytes; embedded word type is important | Android `GnssNavigationMessage`; Galileo OS SIS ICD |
| GLONASS L1 C/A (`TYPE_GLO_L1CA`) | 85 information/error-control bits in MSB-first packed strings; assemble strings and frames and validate the ICD-specified check bits | GLONASS ICD v5.1, navigation message |
| BeiDou D1 / D2 | Separate legacy B1I formats and subframe assembly; do not share field layouts between D1 and D2 | BDS B1I ICD v3.0 |
| BeiDou CNAV1 / CNAV2 | Separate modern formats, different payload/message lengths and message IDs; not equivalent to D1/D2 | BDS B1C/B2a ICD |
| QZSS L1 C/A (`TYPE_QZS_L1CA`) | GPS-L1-C/A-like framing; Android's documented navigation type does not expose a distinct type for every QZSS signal | IS-QZSS-PNT-004 |
| NavIC L5 C/A, L5 SPS, and L1 SPS | Signal-specific frame/subframe identity and packing; L1 must not be routed through an L5 or GPS parser | NavIC L5 SPS ICD v1.1; ISRO L1 SPS ICD page |
| SBAS (`TYPE_SBS`) | 250-bit augmentation messages; parse as SBAS message types, not as ordinary core-constellation ephemeris | Android `GnssNavigationMessage`; FAA WAAS Performance Standard |

This list identifies the Android-exposed formats relevant to a staged decoder
roadmap; it is not a claim that Horizon currently decodes them. Decoder
acceptance requires spec-derived bit-layout fixtures and independent known
message vectors. BeiDou B2b/CNAV3 and other formats not represented by an
Android message type need a different source path and must not be assumed
available.

The Android contract specifies the byte/word packing and nominal IDs for
GPS L1 C/A and Galileo F/I NAV, but format field definitions, scaling, parity,
and ephemeris assembly still come from the respective constellation ICDs.
Open receiver implementations also illustrate that navigation decoding is a
format-specific synchronization, error-control, and assembly state machine,
not a per-callback field extraction. Use such projects to understand
verification stages only; do not copy source without an explicit license
review and dependency decision.

## Detector catalogue and current feasibility

| Candidate | Minimum evidence | Feasibility in Horizon | Safe result wording |
|---|---|---|---|
| Invalid or unsupported measurement | Android measurement fields, signal identity, state | Direct validation is feasible; unsupported fields must abstain | `INVALID_MEASUREMENT` / `UNSUPPORTED_SIGNAL` |
| Carrier lock loss or ADR reset | `AccumulatedDeltaRangeState` across epochs | Receiver ADR state and reset indicators are already surfaced by existing integrity diagnostics; a receiver flag is not an independent truth source | `CARRIER_STATE_CHANGE_CANDIDATE` |
| Carrier-phase discontinuity / cycle-slip candidate | Valid ADR history, signal frequency, event timestamps; optionally dual-frequency combinations | Existing integrity diagnostics compare ADR change with integrated pseudorange rate for valid intervals; do not reimplement or treat absent flags as no slip | `ADR_DISCONTINUITY_CANDIDATE` |
| Doppler versus time-differenced carrier-phase disagreement | Doppler, valid ADR, common signal key, exact event times and frequency | Existing range-rate/ADR consistency diagnostic covers this evidence; thresholds and smartphone biases still need validation | `PHASE_DOPPLER_INCONSISTENCY` |
| Pseudorange jump or clock discontinuity | Exact-event clock join, valid time system, derived pseudorange history | Existing diagnostics identify hardware clock discontinuities; the GPS L1 C/A range path is still limited and is not a complete multi-GNSS range history | `RANGE_OR_CLOCK_DISCONTINUITY_CANDIDATE` |
| C/N0 low level, step, or unusually variable trend | C/N0, signal key, event time; optional elevation and device context | Existing integrity diagnostics include baseline C/N0 shifts; extend their presentation and validation rather than duplicating the calculation | `SIGNAL_STRENGTH_CHANGE` |
| Satellite visibility / used-in-fix change | `GnssStatus` history and satellite identity | Directly observable, but affected by geometry, orientation, blockage, and receiver behavior | `TRACKING_COVERAGE_CHANGE` |
| Pseudorange residual outlier | Valid satellite ECEF state, satellite/receiver clocks, atmosphere and signal corrections, receiver estimate | Not currently end-to-end; requires the missing navigation pipeline and validated model | `RANGE_RESIDUAL_CANDIDATE` only after those gates |
| Navigation frame/page/parity/CRC or issue-of-data inconsistency | Raw navigation bits and a constellation/signal-specific decoder | Decoder-dependent; validate each ICD and retain raw bytes and decoder version | `NAV_MESSAGE_VALIDATION_FAILURE` |
| Multipath/NLOS likelihood | Geometry plus code/phase residuals and signal/environment features; ideally independent truth | Research candidate only; C/N0, elevation, or residuals alone are not a cause label | `OBSERVATION_QUALITY_DEGRADATION_CANDIDATE` |
| Ionospheric/scintillation-like variation | Time series, frequency diversity and suitable sampling; often external context | Not reliably separable from receiver/antenna/environment effects with current summaries | `UNCLASSIFIED_SIGNAL_VARIABILITY` |
| Broad interference/jamming-like degradation | Multi-satellite, multi-constellation time-coincident changes plus receiver RF evidence | Android documents experimental C/N0/AGC co-change checks; Horizon has AGC indicators but does not yet interpret their step direction. AGC can be absent or event-level. A co-change is only a potential interference condition, not a confirmed cause | `POTENTIAL_INTERFERENCE_INDICATOR` |
| Spoofing or signal authentication | Correlation distortion/power, authenticated navigation data, antenna geometry, or external reference | Not supported by current Android API evidence; do not emit a security alarm | No spoofing classification |

This catalogue is intentionally not an exhaustive taxonomy of every possible
RF fault. It lists the classes that can be responsibly represented by the
current app evidence or by clearly named future pipeline gates.

## Recommended implementation design

### 1. Normalize and preserve first

Keep raw callback payloads unchanged and add a versioned normalized
measurement view keyed by session, event timestamp, constellation, SVID,
carrier frequency/code type, and sequence. Reject or abstain on non-finite
values, invalid state bits, unsupported signal identity, timestamp-domain
mismatch, stale samples, gaps, receiver clock discontinuities, or duplicate
epochs. Do not interpolate a missing observation into raw evidence.

The existing integrity implementation already covers several of these
derived indicators. The next change should reuse those results through a
small, typed analysis interface instead of introducing a parallel detector
with different thresholds or event matching.

Android's documented screening example compares averages from the most recent
10 epochs against the preceding 50. It looks for a simultaneous decrease in
AGC and C/N0 as a potential jamming condition and an increase in C/N0 with a
decrease in AGC as a potential spoofing condition. These are experimental
checks; before adopting them, Horizon must define missing-sample, band,
constellation, startup, device-baseline, and sustained-duration behavior and
must display their results as indicators rather than verdicts.

### 2. Make detection a pure, replayable module

The detector should accept an ordered bounded window of normalized
observations and a detector configuration. Its result should be an immutable
set of candidates containing:

- stable detector and signal identifiers;
- observed versus derived evidence class;
- event-time start/end and contributing observation IDs;
- measured value, baseline, residual/score, units, and threshold version;
- method and human-readable reason;
- a confidence *class* or abstention reason, not an uncalibrated probability.

Detection rules must be deterministic and testable at this interface. Missing
or incompatible data produces an explicit abstention, never a success-shaped
default. A detector candidate is not an alert until a separate policy
combines evidence and freshness.

### 3. Add evidence gates before stronger claims

1. Validate direct measurement state, timestamp, and C/N0 trend candidates.
2. Derive and cross-check pseudorange, ADR, and Doppler only with exact-event
   clock context and signal-specific models.
3. Decode supported navigation messages by Android message type with
   ICD-backed frame validation and golden raw-message fixtures for each
   format; keep D1/D2/CNAV and NavIC signal formats separate.
4. Compute satellite states and corrected ranges only after ephemeris
   completeness, time-system conversions, and independent reference-vector
   tests exist.
5. Add residual/geometry monitors after the live SPP path is integrated and
   validated against an independent reference trajectory.
6. Consider probabilistic or learned classification only with labelled,
   device-diverse datasets, grouped evaluation, calibration, OOD behavior, and
   documented licensing.

### 4. Keep operational decisions auditable

An internal decision log should record the rule version, evidence IDs,
freshness, inputs, thresholds, decision, abstention/override reason, and
processing duration. Separate `informational`, `candidate`, and
`operator-action` states. Require independent indicators or persistence for
escalation, add hysteresis to prevent UI flapping, and retain a way to inspect
why a decision was made. Do not infer causation from a temporal association or
hide callback/persistence rejection counts.

### 5. Integrate with UI, Fusion, and the assistant without changing evidence

The main GNSS control surface and GNSS section should present receiver
availability, measurement freshness, constellation/signal coverage, delivery
loss, decoder coverage, and candidate counts with links to source evidence.
The sky dome is a presentation layer: animation speed, touch rotation, and
overdrive must never alter event time or analysis results.

Fusion should expose useful telemetry such as source freshness, epoch
coverage, unmatched-event counts, delivery rejection, cross-signal
consistency candidates, and solver residuals when available. It must remain
explicitly diagnostic until a state estimator and its covariance/uncertainty
model are independently validated.

An assistant may summarize persisted, provenance-tagged evidence and explain
the decision log. It must not turn a candidate into a diagnosis, fabricate a
position, or imply that unavailable RF evidence was examined.

## Horizon-specific gaps and acceptance gates

The current source captures Android GNSS measurements, status, navigation
messages, and antenna information. Its documented range diagnostic supports
GPS L1 C/A only; the SPP/WLS solver is isolated from live decoded ephemeris and
the main GNSS capture path. Fusion currently performs event-time association,
freshness tracking, and robust deviation screening; it is not a physical-state
filter or causal fault detector. These are explicit reasons to stage this
work.

A short live device acquisition on 2026-12-13 recorded C/N0 and raw callback
evidence across GPS, GLONASS, BeiDou, and Galileo, with exact GNSS callback to
persisted-row reconciliation for that capture. The same run observed substantial
sensor queue rejection and cross-stream source-time regressions; its C/N0
statistics and "no deviation flagged" display are descriptive diagnostics only.
They provide neither anomaly calibration nor evidence of physical GNSS accuracy.
See the [live device verification receipt](../verification/LIVE_GNSS_CAPTURE_2026-12-13.md)
for counts, provenance, archive verification, and the full limits.

Before calling a signal anomaly feature reliable:

- test missing, stale, reordered, duplicate, non-finite, and discontinuous
  observations;
- validate GPS, Galileo, GLONASS, BeiDou, QZSS, NavIC, and SBAS separately
  before claiming constellation coverage;
- replay device-diverse sessions with labelled benign and degraded periods;
- report false candidate rate, missed-event rate, detection delay, coverage,
  and abstention rate by device/signal/environment;
- verify that UI and assistant wording preserves the evidence class and
  confidence limitations.

## Sources

1. Farzaneh Zangenehnejad, Yang Jiang, and Yang Gao, “GNSS Observation
   Generation from Smartphone Android Location API: Performance of Existing
   Apps, Issues and Improvement,” *Sensors* 23(2), 777 (2023).
   [https://doi.org/10.3390/s23020777](https://doi.org/10.3390/s23020777)
2. Hongyu Zhu, Linyuan Xia, Dongjin Wu, Jingchao Xia, and Qianxia Li, “Study
   on Multi-GNSS Precise Point Positioning Performance with Adverse Effects of
   Satellite Signals on Android Smartphone,” *Sensors* 20(22), 6447 (2020).
   [https://doi.org/10.3390/s20226447](https://doi.org/10.3390/s20226447)
3. Kyle D. Wesson, Jason N. Gross, Todd E. Humphreys, and Brian L. Evans,
   “GNSS Signal Authentication via Power and Distortion Monitoring,” arXiv
   preprint arXiv:1702.06554 (2017).
   [https://arxiv.org/abs/1702.06554](https://arxiv.org/abs/1702.06554)
4. Jiahuan Hu, Ding Yi, and Sunil Bisnath, “A Comprehensive Analysis of
   Smartphone GNSS Range Errors in Realistic Environments,” *Sensors* 23(3),
   1631 (2023).
   [https://doi.org/10.3390/s23031631](https://doi.org/10.3390/s23031631)
5. Farzaneh Zangenehnejad and Yang Gao, “GNSS smartphones positioning:
   advances, challenges, opportunities, and future perspectives,” *Satellite
   Navigation* 2, 24 (2021).
   [https://doi.org/10.1186/s43020-021-00054-y](https://doi.org/10.1186/s43020-021-00054-y)
6. Hao Wang, Shuguo Pan, Wang Gao, Yan Xia, and Chun Ma, “Multipath/NLOS
   Detection Based on K-Means Clustering for GNSS/INS Tightly Coupled System in
   Urban Areas,” *Micromachines* 13(7), 1128 (2022).
   [https://doi.org/10.3390/mi13071128](https://doi.org/10.3390/mi13071128)
7. Katarina Radoš, Marta Brkić, and Dinko Begušić, “Recent Advances on
   Jamming and Spoofing Detection in GNSS,” *Sensors* 24(13), 4210 (2024).
   [https://doi.org/10.3390/s24134210](https://doi.org/10.3390/s24134210)
8. Android Developers, `GnssMeasurement` reference.
   [https://developer.android.com/reference/android/location/GnssMeasurement](https://developer.android.com/reference/android/location/GnssMeasurement)
9. Android Developers, `GnssClock` reference.
   [https://developer.android.com/reference/android/location/GnssClock](https://developer.android.com/reference/android/location/GnssClock)
10. Android Developers, `GnssStatus` reference.
   [https://developer.android.com/reference/android/location/GnssStatus](https://developer.android.com/reference/android/location/GnssStatus)
11. Android Developers, `GnssNavigationMessage` reference.
   [https://developer.android.com/reference/android/location/GnssNavigationMessage](https://developer.android.com/reference/android/location/GnssNavigationMessage)
12. Android Developers, `GnssMeasurementsEvent` reference.
    [https://developer.android.com/reference/android/location/GnssMeasurementsEvent](https://developer.android.com/reference/android/location/GnssMeasurementsEvent)
13. Android Developers, `GnssAutomaticGainControl` reference.
    [https://developer.android.com/reference/android/location/GnssAutomaticGainControl](https://developer.android.com/reference/android/location/GnssAutomaticGainControl)
14. European Union, *Galileo Open Service Signal-In-Space Interface Control
    Document*.
    [https://www.gsc-europa.eu/sites/default/files/sites/all/files/Galileo_OS_SIS_ICD_v2.1.pdf](https://www.gsc-europa.eu/sites/default/files/sites/all/files/Galileo_OS_SIS_ICD_v2.1.pdf)
15. GPS.gov, *Interface Control Documents (ICDs) & Interface Specifications
    (ISs)*; see current IS-GPS-200, IS-GPS-705, and IS-GPS-800 publications for
    L1/L2, L5, and L1C signal formats.
    [https://www.gps.gov/interface-control-documents-icds-interface-specifications-iss](https://www.gps.gov/interface-control-documents-icds-interface-specifications-iss)
16. Russian Space Systems, *GLONASS Interface Control Document, Navigational
    Radio Signal in Bands L1, L2, version 5.1*.
    [https://russianspacesystems.ru/wp-content/uploads/2016/08/ICD_GLONASS_eng_v5.1.pdf](https://russianspacesystems.ru/wp-content/uploads/2016/08/ICD_GLONASS_eng_v5.1.pdf)
    The official host could not be fetched during this review; an accessible
    copy identified as edition 5.1 is available at the University of New
    Brunswick mirror:
    [http://gauss.gge.unb.ca/GLONASS.ICD.pdf](http://gauss.gge.unb.ca/GLONASS.ICD.pdf).
    Verify the mirror against the official issue before implementing field
    extraction.
17. China Satellite Navigation Office, *BeiDou Navigation Satellite System
    Signal in Space Interface Control Document, Open Service Signal B1I,
    version 3.0*.
    [http://en.beidou.gov.cn/SYSTEMS/ICD/201902/P020190227702348791891.pdf](http://en.beidou.gov.cn/SYSTEMS/ICD/201902/P020190227702348791891.pdf)
18. China Satellite Navigation Office, *BeiDou Navigation Satellite System
    Signal in Space Interface Control Document, Open Service Signal B1C and
    B2a*.
    [http://en.beidou.gov.cn/SYSTEMS/ICD/201806/P020180608522414961797.pdf](http://en.beidou.gov.cn/SYSTEMS/ICD/201806/P020180608522414961797.pdf)
19. Cabinet Office, Government of Japan, *IS-QZSS-PNT-004*.
    [https://qzss.go.jp/en/technical/download/pdf/ps-is-qzss/is-qzss-pnt-004.pdf](https://qzss.go.jp/en/technical/download/pdf/ps-is-qzss/is-qzss-pnt-004.pdf)
20. Indian Space Research Organisation, *IRNSS Signal-in-Space Interface
    Control Document for Standard Positioning Service, L5, version 1.1*.
    [https://www.isro.gov.in/media_isro/pdf/SateliteNavigation/irnss_sps_icd_version1.1-2017.pdf](https://www.isro.gov.in/media_isro/pdf/SateliteNavigation/irnss_sps_icd_version1.1-2017.pdf)
21. Indian Space Research Organisation, NavIC L1 SPS ICD information.
    [https://www.isro.gov.in/IRNSSSignal.html](https://www.isro.gov.in/IRNSSSignal.html)
22. Federal Aviation Administration, *Wide Area Augmentation System
    Performance Standard*.
    [https://www.gps.gov/sites/default/files/2025-07/2008-WAAS-performance-standard.pdf](https://www.gps.gov/sites/default/files/2025-07/2008-WAAS-performance-standard.pdf)
23. Android Developers, “Detecting GNSS jamming and spoofing on Android
    devices.”
    [https://developer.android.com/develop/sensors-and-location/sensors/gnss-spoof-jam](https://developer.android.com/develop/sensors-and-location/sensors/gnss-spoof-jam)
24. GNSS-SDR, telemetry decoder documentation and source repository (GPL-3.0).
    [https://gnss-sdr.org/docs/sp-blocks/telemetry-decoder/](https://gnss-sdr.org/docs/sp-blocks/telemetry-decoder/)
    and [https://github.com/gnss-sdr/gnss-sdr](https://github.com/gnss-sdr/gnss-sdr)
25. Tomoji Takasu, Pocket SDR algorithm description, navigation-message
    synchronization and error-control notes.
    [https://github.com/tomojitakasu/pocketsdr/blob/23c91c732365a3668d303656de95a36e7604b58a/doc/algo_desc.md](https://github.com/tomojitakasu/pocketsdr/blob/23c91c732365a3668d303656de95a36e7604b58a/doc/algo_desc.md)

## Rerun inputs

- workflow: `firecrawl-research-papers` plus official Android API contract review
- topic: Android smartphone GNSS observable integrity, signal anomaly
  detection, and the evidence required for spoofing/jamming claims
- target_count: 7 peer-reviewed/technical papers plus primary API and ICD references
- output: implementation-oriented research brief
