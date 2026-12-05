# Fusion Lab Research Source Register

**Research date:** 2026-10-25
**Purpose:** Evidence inventory for Horizon Observatory 2's independent Fusion Lab.
**Scope warning:** This register is not a claim that any cited model has been validated on Horizon's handset. It records the transfer limits and the tests still required.

## 1. Research method and tool audit

| Tool / source | What was done | Result / limitation |
|---|---|---|
| Exa | Searched current Android platform docs, papers and datasets; fetched official Wi-Fi/Bluetooth documentation and dataset pages | Useful source discovery and page extraction; claims in this register link to the source pages |
| Firecrawl | Searched paper indices and read selected passages for OCI and MINS | Useful for method/assumption passages; some paper reads returned empty passages or HTTP 404, so not treated as evidence |
| Consensus | Searched papers and retrieved metadata/abstract for the 2025 IIoT fault-tolerant fusion paper | Search results include adjacent work; only exact title/DOI records are cited |
| SciSpace | Searched literature on asynchronous sensor fusion, missing modalities, robustness and calibration | Search results are discovery aids, not proof of Horizon suitability |
| Sider Scholar/OpenAlex | Searched open-access papers and requested extracted text for 23 document IDs from a prior research batch | Several IDs returned web security checkpoints or irrelevant articles. Those records are not counted as evidence |
| Context7 | Queried official Android docs and Kotlin coroutine test documentation | Useful implementation reference; a query returned unrelated TelephonyScanManager material and was excluded |
| Wolfram | Calculated combined timing uncertainty and the example robust median/MAD score | Numerical outputs below are recorded; they do not establish universal thresholds |
| Readwise | Searched Reader and highlights | Reader search returned unrelated onboarding/help content; no substantive fusion evidence used |
| Elicit | Attempted paper/session access | Connected API returned `api_access_denied`; no Elicit result is claimed |
| Hugging Face | Attempted paper search | Tool not found/unavailable in this execution; no Hugging Face model was selected |
| Notion | Created a research/execution ledger as a private draft | Index: https://app.notion.com/p/4049ccb5738f8131a333c692a7f4e86e?pvs=204 |

## 2. Primary Android implementation references

### A1. Wi-Fi scanning lifecycle, freshness and throttling
URL: https://developer.android.com/develop/connectivity/wifi/wifi-scan

The official guide states:
- On Android 10/API 29+, scan-result broadcasts may be emitted for full scans initiated by the platform or other apps, not only the caller.
- `WifiManager.startScan()` can fail due to throttling, device idle state or hardware failure; its return value must be checked.
- `getScanResults()` may return results from an earlier scan if the current scan did not complete or succeed.
- The current guide documents foreground/background scan restrictions and battery implications; exact device behavior still requires testing.

**Implementation rule:** preserve request acceptance, broadcast completion status, result timestamp/age, cached/stale status and attribution uncertainty as separate fields. Do not state “our scan succeeded” merely because a broadcast was received.

### A2. Wi-Fi permission matrix
URL: https://developer.android.com/develop/connectivity/wifi/wifi-permissions

For the implemented read-only scan use case, keep `ACCESS_FINE_LOCATION` and Wi-Fi state/change permissions consistent with the specific APIs used. `NEARBY_WIFI_DEVICES` is relevant to apps that manage Wi-Fi connections on Android 13+, but it is not a blanket replacement for fine location for all scan-result APIs. No `neverForLocation` assertion is made for BLE because the app correlates radio observations with location-bearing observations.

### A3. Bluetooth runtime permissions
URL: https://developer.android.com/guide/topics/connectivity/bluetooth/permissions

For API 31+, BLE discovery uses `BLUETOOTH_SCAN`; `BluetoothManager.getAdapter()` also requires `BLUETOOTH_CONNECT` for target API 31+, so both runtime permissions are checked before adapter access. Legacy Bluetooth permissions are capped at API 30. The first implementation intentionally does not read BLE device names/addresses or persist raw manufacturer bytes, reducing the collected data surface.

### A4. BLE discovery and background behavior
- https://developer.android.com/develop/connectivity/bluetooth/ble/find-ble-devices
- https://developer.android.com/develop/connectivity/bluetooth/ble/background

The official guide describes BLE discovery via `BluetoothLeScanner`, and notes that periodic background scans are discouraged because they wake the process regardless of whether a device is in range. The Fusion collector uses a low-power 10-second bounded window and no scheduled/background loop. The actual battery and callback behavior must be measured on the target handset.

### A5. Coroutine testing
URL: https://kotlinlang.org/api/kotlinx.coroutines/kotlinx-coroutines-test/index.html

Use deterministic virtual-time tests for delayed/callback-driven source state machines where possible. Platform receiver/permission behavior still requires a safe physical-device validation session; JVM tests cannot validate OEM radio behavior.

## 3. Peer-reviewed / research papers

### R1. Asynchronous, missing and correlated state estimates
Guo, T., Wang, M., Zhou, S., & Song, W. (2024). “Distributed asynchronous measurement system fusion estimation based on inverse covariance intersection algorithm.” *Scientific Reports*, 14, 3979. DOI: https://doi.org/10.1038/s41598-024-54761-y

- Relevance: distributed state-estimate fusion with asynchronous/missing measurements and unknown cross-correlation.
- Transfer: motivates explicit time and correlation assumptions and conservative state fusion.
- Limitation: inverse covariance intersection is not a generic operation for arbitrary features. It requires compatible state semantics/covariances.

### R2. Continuous-time asynchronous navigation fusion
Lee, W., Geneva, P., Chen, C., & Huang, G. (2023). “MINS: Efficient and Robust Multisensor-aided Inertial Navigation System.” https://arxiv.org/abs/2309.15390

- Method: continuous-time representation, high-order interpolation for asynchronous/delayed sensors, interpolation-error modelling, dynamic state cloning and online spatiotemporal calibration.
- Transfer: timing/calibration errors must be modelled rather than hidden; computation and ablation need evaluation.
- Limitation: its state is a defined navigation state with IMU/camera/LiDAR/GNSS/wheel models. It does not validate arbitrary GNSS/Wi-Fi/BLE feature mixing.

### R3. Partial structural knowledge of correlation
Pedroso, L., Batista, P., & Heemels, W.P.M.H. (2026, revised 2026-10-01). “Overlapping Covariance Intersection: Fusion with Partial Structural Knowledge of Correlation from Multiple Sources.” https://arxiv.org/abs/2603.16768

- Contribution: OCI generalizes covariance intersection for a structured partial-knowledge model of correlations and formulates feasibility/optimization conditions.
- Transfer: document correlation assumptions and do not treat repeated/correlated observations as independent evidence.
- Limitation: preprint; compatible distributed estimates are assumed. Not a solution for combining RSSI and latitude as if they were the same state.

### R4. Fault-tolerant industrial sensor fusion
Desikan, J., Singh, S.K., Jayanthiladevi, A., Bhushan, S., Rishiwal, V., & Kumar, M. (2025). “Hybrid Machine Learning-Based Fault-Tolerant Sensor Data Fusion and Anomaly Detection for Fire Risk Mitigation in IIoT Environment.” *Sensors*, 25(7), 2146. DOI: https://doi.org/10.3390/s25072146

- Abstract/method summary: multi-sensor preprocessing; dynamic thresholds; model adjustment based on sensor reliability; belief mass assignment and dynamic trust updates; uncertainty measures including Hellinger and Deng entropy and Dempster–Shafer evidence theory.
- Transfer: reliability and missingness should affect a clearly defined task; conflict/uncertainty should remain visible.
- Limitation: oil/gas fire-risk IIoT is a different domain. Its abstract alone does not prove any numerical gain for Horizon, and evidence masses should not be used as a generic trust blender.

### R5. Interpretable sensor change detection
Wang et al. (2026). “Interpretable Sensor Change Detection via Conditional Cauchy–Schwarz Divergence.” https://doi.org/10.3390/s26061791

- Research direction: identify changes in conditional relationships between sensors, not only global per-feature deviations.
- Transfer: possible later detector for dependency shifts after baseline and false-alarm protocols exist.
- Limitation: distribution-level change does not prove causality; needs enough samples, dependence handling, drift tests and independent validation. Keep out of the initial release.

### R6. Uncertainty-calibrated multimodal feature fusion
Stutts, A.C., Erricolo, D., Ravi, S., Tulabandhula, T., & Trivedi, A.R. (2023). “Mutual Information-calibrated Conformal Feature Fusion for Uncertainty-Aware Multimodal 3D Object Detection at the Edge.” https://arxiv.org/abs/2309.09593

- Transfer: calibration and uncertainty should be evaluated, not inferred from raw model confidence.
- Limitation: camera/LiDAR 3D object detection is not direct validation of sparse, irregular Android radio scans. Conformal guarantees depend on assumptions such as exchangeability and can degrade under drift.

### R7. Sensor traceability
Eichstädt et al. (2021). “Toward Smart Traceability for Digital Sensors and the Industrial Internet of Things.” https://pmc.ncbi.nlm.nih.gov/articles/PMC7998976/

- Transfer: store measurement context, transformations, versions and provenance alongside results.
- Limitation: conceptual/metrology traceability principles do not determine the exact Horizon schema; repository contracts must be audited and tested.

### R8. Visual analytics for spatiotemporal observations
Sibolla, B., Coetzee, S., & Van Zyl, T. (2018). “A Framework for Visual Analytics of Spatio-Temporal Sensor Observations from Data Streams.” https://www.mdpi.com/2220-9964/7/12/475

- Transfer: connect a visual finding to its temporal context and source observations.
- Limitation: visualization framework research is not evidence that any one dashboard predicts or diagnoses a physical cause.

### R9. Multisensor fusion review
“A Review of Multisensor Data Fusion Solutions in Smart Manufacturing: Systems and Trends” (2022). https://pmc.ncbi.nlm.nih.gov/articles/PMC8914726/

- Transfer: fusion methods are task-dependent; sensor integration, data quality and application constraints matter.
- Limitation: broad review; not a mobile-device benchmark.

### R10. Deep time-series anomaly detection survey
Darban, Z.Z., et al. “Deep Learning for Time Series Anomaly Detection: A Survey.” https://doi.org/10.1145/3691338

- Transfer: ML candidates require a defined task, baselines, evaluation protocol and data-leakage controls.
- Limitation: a survey is not validation of a selected model on Horizon; initial implementation uses interpretable robust statistics.

## 4. Dataset candidates and transfer limits

### D1. HYMN — multi-technology positioning
Ammad, M., Michler, A., Schwarzbach, P., Ninnemann, J., Ußler, H., & Michler, O. (2026). “Descriptor: A Hybrid Indoor and Indoor–Outdoor Positioning Multitechnology Dataset (HYMN).” https://doi.org/10.1109/ieeedata.2026.3691044 ; data DOI in paper: https://doi.org/10.5281/zenodo.17979434

- Modalities: GNSS, Wi-Fi, BLE, 5G and UWB; ground-truth survey; indoor/outdoor transition in an industrial hall.
- Best use: study synchronized cross-technology localization and test event-time joins if license/data availability permit.
- Limit: not a phone's Android scan API dataset; the available descriptor says the experiment has specific infrastructure and reference-point sampling. Do not assume it represents mobile background scan behavior or general anomaly labels.

### D2. OutFin — multimodal outdoor fingerprints
Alhomayani, F.M., & Mahoor, M.H. (2022). “OutFin, a multi-device and multi-modal dataset for outdoor localization based on the fingerprinting approach.” https://arxiv.org/abs/2205.14921

- Modalities: Wi-Fi, Bluetooth and cellular signal strengths, magnetometer, accelerometer, gyroscope, barometer and light; two smartphones, four sites, 122 reference points.
- Best use: schema coverage and offline fingerprinting / cross-modality exploration.
- Limit: small device/site diversity and a fingerprinting/localization task, not an RF interference/spoofing ground-truth dataset.

### D3. Indoor localization competition dataset
“The Wisdom of 1,170 Teams: Lessons and Experiences from a Large Indoor Localization Competition” (2023). https://doi.org/10.1145/3570361.3592507

- Best use: potential offline comparison for Wi-Fi/BLE/IMU localization algorithms after license and fields are checked.
- Limit: different task/collection process; no accuracy transfers automatically.

### D4. Horizon synthetic fault corpus
Generate versioned fixtures with known labels for out-of-order callbacks, clock mismatch, cached Wi-Fi result, failed scan, BLE permission denial, empty valid scan, source restarts, missing values, MAD=0, outliers, queue pressure and export redaction. Record generator version and seed. Synthetic labels test logic but do not replace independent field evaluation.

## 5. Mathematical calculations recorded with Wolfram

### Timing uncertainty combination
For independent timing uncertainties (sigma_1=20) ms and (sigma_2=3) ms:
[
sigma_Delta=sqrt{sigma_1^2+sigma_2^2}
=sqrt{20^2+3^2}=20.223748416156684	ext{ ms}
]

This is only the combined standard uncertainty under the independence assumption. It does **not** justify a universal 20 ms or 50 ms association window.

### Robust median/MAD example
For samples ([30,31,30.5,29.5,31,80]):
- Median = 30.75
- MAD = 0.5
- For the value 80, robust z = (0.6744897501960817(80-30.75)/0.5 = 66.43724039431405)

This validates the arithmetic in the unit-test example. The threshold 3.5 is a configurable statistical screen, not a calibrated probability and not evidence of a physical cause.

## 6. Design conclusions derived from evidence

1. Start with typed feature extraction, explicit units, source/time semantics and missingness; do not merge incompatible quantities.
2. Use event-time association only when monotonic domains are compatible; preserve unknown time as an explicit abstention.
3. Use median/MAD as a transparent baseline with minimum-sample and MAD=0 gates; treat output as candidate deviation only.
4. Use covariance intersection only in a later state-estimation module with a defined common state and covariance assumptions.
5. Keep Wi-Fi/BLE scanning explicit, bounded, privacy-minimizing and non-periodic by default.
6. Keep raw observations authoritative and version every derived output; add Room schema only when a proven requirement and migration test justify it.
7. Add ML only after a specific task and held-out evaluation dataset exist; compare against robust statistical baselines and report false alarms, detection delay, calibration, latency, memory and battery.
8. Separate the new Fusion Lab panels from earlier predicted-panel proposals.

## 7. Open validation items
- Confirm actual Wi-Fi/BLE callback, permission and result-age behavior on the target Samsung handset in a separately authorized safe session.
- Verify export behavior for new observation types, including raw payload redaction and row counts.
- Add source state-machine tests for cached results, permission denial, scan rejection, empty successful scan, timeout and stop.
- Build a dataset/license manifest before external benchmark use.
- No claim of on-device scan performance, RF interference detection or physical-state fusion is valid until these gates pass.
