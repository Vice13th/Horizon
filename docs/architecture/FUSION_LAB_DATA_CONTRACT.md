# Fusion Lab Data Contract v1

**Status:** implementation contract for review; schema version 1 of the derived analysis model. Raw Room observation schema remains unchanged.

## 1. Invariants

1. Raw `ObservationEntity` rows are authoritative; Fusion does not rewrite or delete them.
2. All feature values have a semantic feature ID, unit, source label, raw observation ID, sequence, event timestamp domain and evidence status.
3. A callback/ingestion timestamp is not substituted for a sensor measurement timestamp when the platform provides a source timestamp.
4. A timestamp with unknown or incomparable clock domain is not eligible for temporal association.
5. Stale, failed, permission-denied or unverified evidence may be displayed with its state, but must not silently become fresh input to a statistical detector.
6. Temporal association means temporal proximity only. It is not correlation, causation, identity or a physical state estimate.
7. Radio acquisition is opt-in, bounded and only persisted into an already-recording session.
8. New radio payloads omit SSID/BSSID, BLE address/name and raw manufacturer bytes.

## 2. Observation types

| Type | Technology | Payload fields | Event-time semantics |
|---|---|---|---|
| `WIFI_SCAN_EVENT` | WIFI | `event`, `scanState`, `scanRequestId`, `requestStartNs`, `requestAttribution`, optional result count/error type | The event's monotonic timestamp is the local event time |
| `WIFI_SCAN_RESULT` | WIFI | `scanRequestId`, `scanState`, `requestAttribution`, `resultTimestampNs`, `resultAgeMs`, `rssiDbm`, `frequencyMhz` | `ScanResult.timestamp` converted from microseconds since boot to nanoseconds when available; otherwise domain UNKNOWN |
| `BLE_SCAN_EVENT` | BLE | `event`, `scanRequestId`, `scanState`, `scanStartNs`, `scanWindowMs`, optional result count/error code | Local event monotonic timestamp |
| `BLE_SCAN_RESULT` | BLE | `scanRequestId`, `scanState`, `callbackType`, `resultTimestampNs`, `rssiDbm`, `advertisementDataLength`, `identityFieldsCollected=false` | `ScanResult.timestampNanos` when available; otherwise domain UNKNOWN |

The service assigns `ingestionMonotonicTimestampNs` at serialized ingress. That timestamp is for ingestion order/latency and must not overwrite source measurement time.

## 3. Wi-Fi result-state vocabulary

- `SCAN_REQUEST_ACCEPTED`: `startScan()` returned true. This is not proof of completion.
- `REQUEST_REJECTED_OR_THROTTLED`: `startScan()` returned false.
- `SCAN_RESULTS_NOT_UPDATED`: broadcast says results were not updated; prior cached results are not a current scan result.
- `STALE_OR_CACHED`: result timestamp is older than the local request start.
- `RESULTS_AFTER_REQUEST_UNATTRIBUTED`: result timestamp is after the request start, but Android's broadcast is device-wide on API 29+ and attribution remains unverified.
- `EMPTY_RESULTS_UNATTRIBUTED`: broadcast indicates updated results but no entries were returned; this cannot prove that Horizon's request itself returned an empty set.
- `PERMISSION_DENIED`, `SOURCE_DISABLED`, `FAILED`, `UNAVAILABLE`: acquisition-state outcomes, not measurements of an empty RF environment.

## 4. BLE result-state vocabulary

- `SCAN_REQUESTED`: low-power scan started.
- `WITHIN_SCAN_WINDOW`: callback timestamp is at or after the local scan start.
- `TIMESTAMP_BEFORE_SCAN_START_OR_UNKNOWN`: source timestamp cannot be confidently placed within the scan window.
- `SCAN_COMPLETED`: bounded window ended; a zero result count is a valid empty result for this callback-owned scan window.
- `PERMISSION_DENIED`, `SOURCE_DISABLED`, `FAILED`, `UNAVAILABLE`: acquisition-state outcomes.

## 5. Feature registry v1

| Feature ID | Source type | Unit | Extraction key | Use restrictions |
|---|---|---|---|---|
| `gnss.cn0_db_hz` | GNSS_RAW_MEASUREMENT | dB-Hz | `cn0DbHz` | A C/N0 deviation is not proof of jamming/spoofing |
| `gnss.agc_db` | GNSS_RAW_MEASUREMENT | dB | `automaticGainControlLevelDb` | Device/API-specific availability; do not compare across incompatible implementations without calibration |
| `gnss.pseudorange_rate_mps` | GNSS_RAW_MEASUREMENT | m/s | `pseudorangeRateMetersPerSecond` | Android framework serialization key; preserve receiver's sign/convention |
| `gnss.carrier_frequency_hz` | GNSS_RAW_MEASUREMENT | Hz | `carrierFrequencyHz` | Preserve exact value; do not infer signal identity from this alone |
| `gnss.fix_accuracy_m` | GNSS_FIX | m | `accuracy` | Receiver-reported accuracy estimate, not ground truth |
| `gnss.speed_mps` | GNSS_FIX | m/s | `speed` | Receiver-reported |
| `gnss.altitude_m` | GNSS_FIX | m | `altitude` | Preserve altitude reference limitations |
| `cellular.rsrp_dbm` | CELLULAR_INFO | dBm | `rsrp` | May be absent based on RAT/API/permission |
| `cellular.rsrq_db` | CELLULAR_INFO | dB | `rsrq` | Do not normalize into RSSI without a defined model |
| `cellular.rssnr_db` | CELLULAR_INFO | dB | `rssnr` | Source availability varies |
| `cellular.cqi` | CELLULAR_INFO | index | `cqi` | Treat as discrete index, not continuous physical unit |
| `wifi.rssi_dbm` | WIFI_SCAN_RESULT | dBm | `rssiDbm` | Result may be stale/unattributed; retain freshness/evidence state |
| `wifi.frequency_mhz` | WIFI_SCAN_RESULT | MHz | `frequencyMhz` | Channel/band semantics are device/regulatory dependent |
| `wifi.result_age_ms` | WIFI_SCAN_RESULT | ms | `resultAgeMs` | Derived from platform monotonic result timestamp |
| `ble.rssi_dbm` | BLE_SCAN_RESULT | dBm | `rssiDbm` | Not a distance or identity measure |
| `ble.advertisement_data_length_bytes` | BLE_SCAN_RESULT | bytes | `advertisementDataLength` | Payload bytes themselves are not stored |
| `sensor.<type>.axis<n>` | SENSOR_* | sensor-specific | `values[n]` | Units depend on type; unknown types must not be mixed with known physical units |

Unsupported fields, JSON null, NaN and infinity are omitted rather than coerced to zero.

## 6. Freshness and statistical eligibility

- GNSS freshness policy: 10 s.
- Cellular: 60 s.
- Wi-Fi: 120 s.
- BLE: 30 s.
- Motion/environment sensors: 5 s.
- Other/system: 60 s.

These are **initial configurable UI policies**, not platform guarantees, calibration claims or physical validity limits. They must be tuned with real session data.

The robust screen uses:
[
z_{robust}=0.6744897501960817rac{x-operatorname{median}(x)}{operatorname{MAD}(x)}
]
with default minimum (n=5), threshold (|z_{robust}|ge3.5), and no score if MAD is zero or invalid. The current detector uses only FRESH features with evidence status VERIFIED/OBSERVED/MEASURED/SUPPORTED. The threshold is not a probability.

## 7. Temporal association

- Default tolerance: 500 ms, configurable and not a universal sensor synchronization tolerance.
- Only measurement types are considered: GNSS fix/raw, cellular info, Wi-Fi scan result, BLE scan result and sensor samples.
- Both timestamps must be present, in `ANDROID_ELAPSED_REALTIME_NANOS`, and evidence must be usable.
- Stale samples are excluded from the association set.
- Results are capped at 500 edges per analysis snapshot to protect UI memory; the omitted count is surfaced.
- No claim of causal relationship or shared physical state is inferred.

## 8. Versioning and export

Every derived analysis snapshot records `algorithmVersion=fusion-core/1`. The current ZIP schema is `fusion-bundle/3`; the Room observation schema remains unchanged. The `FusionAnalysisBundleExporter` writes:
- `manifest.json`: schema/algorithm version, session, generated time, input count, row counts and redaction policy.
- `features.csv`: typed features, units, source, raw observation ID, sequence, event time domain, evidence status and freshness.
- `associations.csv`: pair IDs, source labels, time delta/tolerance, association kind and non-causal description.
- `outliers.csv`: robust statistic, support count and method.
- `sources.json` and `findings.json`: source state, evidence IDs, severity and limitations.
- `integrity.json`: SHA-256 hashes for the other bundle entries and snapshot row counts.

The exporter never includes raw observations or radio identity fields; the UI then uses the existing folder-picker workflow to save the ZIP. It refuses to overwrite an existing bundle path. The hash inventory covers entries before `integrity.json`; the integrity file does not hash itself.

A future persistent feature cache must include feature definition version, algorithm version, input observation IDs, parameters, session/window, redaction state and integrity hash. Any Room migration requires schema export, migration tests and old-session compatibility checks.

## 9. Integrated decision observatory

The app's Fusion screen contains separate observatory cards for the decision advisory, model accuracy/calibration status, possible error sources, and optional local Neural Lab CSV intake. These are visually distinct from the main Fusion diagnostic panels.

`FusionDecisionTensor` uses feature spec `horizon-fusion-decision/1`, a fixed 8-channel vector, per-channel clipping/scaling, a missing-feature bitmask, and the immutable Fusion window token. Only `FRESH` features in `VERIFIED`, `OBSERVED`, `MEASURED`, or `SUPPORTED` states are eligible. Missing channels are zero-filled only with the corresponding missing bit set. CSV import summaries are not part of this tensor.

`FusionDecisionPolicy` is deterministic and advisory-only. It can abstain for insufficient evidence, request review when current warning/outlier evidence exists, or report that no implemented rule triggered. It never asserts normality, diagnoses cause, or changes receiver/navigation outputs. No validated neural backend is connected; accuracy, calibration and numeric error are reported as unavailable. The tensor is not currently included in the exported ZIP.

## 10. Required tests before release

- Wi-Fi request accepted/rejected; updated/not-updated broadcast; empty/unattributed result; result timestamp before/after request; permission revoked mid-scan; timeout and stop.
- BLE unavailable/disabled/permission denied; callback timestamp missing/old/current; empty scan; callback error; cancellation.
- Event-time joins: within/outside tolerance, unknown domain, stale rows, repeated timestamp, source pairs and output cap.
- Statistics: minimum sample count, MAD=0, non-finite/missing values, outlier, stale/unverified rows excluded.
- Persistence: no auto-start during normal session startup; explicit start only for RECORDING; stop drains queued observations.
- Export: new types round-trip, no identifiers/raw advertising bytes, counts and hashes consistent.
