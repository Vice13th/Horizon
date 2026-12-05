# Neural GNSS research register — evidence, datasets and promotion gates

**Purpose:** preserve a reproducible distinction between the public product implementation, private experiments, published research and future model candidates. This is a research register, not a claim that any listed paper/model is deployed in Horizon.

## 1. Current product state

| Component | Current state | Boundary |
|---|---|---|
| neural-lab | Implemented local GNSSLogger Raw CSV intake and aggregate summary | No model training/inference, no NLOS classification, no PVT and no Fusion write-back |
| neural-lab-contracts | Immutable import result and constellation/SVID DTOs | Import schema only |
| GnssMlPolicy | App-side fail-closed policy seam with OFF/SHADOW/ACTIVE modes | No production inference backend, model asset or runtime call site found in this source |
| Private feature autoencoder | Offline research record only | No public training code, data, checkpoint or weight |
| Future satellite ML models | Research candidates | Not approved for app runtime |

The app has an interface GnssMlInferencePort, a feature-spec hash, model SHA-256, expected input size and correction/uncertainty/confidence guardrails. The interface is not an implementation. The default policy mode is OFF. The source search found the class declaration but no production constructor or call site. Fusion has no Neural Lab dependency and does not import Neural Lab types.

## 2. Do not collapse distinct learning objectives

A GNSS neural network is not one task. The label, output, input features, failure modes and validation design differ.

| Task | Input | Target/output | Valid interpretation | Main risk |
|---|---|---|---|---|
| Feature autoencoding | Fixed feature vector | Reconstructed feature vector | Representation/reconstruction error | Residual is not NLOS probability or positioning error |
| Satellite-wise pseudorange correction | Per-satellite features plus receiver/context | Correction in metres | Model-estimated range adjustment | Target may absorb receiver clock and geometry errors |
| Observation weighting/uncertainty | Signal, geometry, residual and context features | Variance/weight or log-uncertainty | Learned stochastic model | Miscalibration can over-weight bad signals |
| NLOS/multipath classification | Satellite/receiver/context evidence with labels | Class/probability | Signal reception-state estimate | Labels are environment/device dependent; receiver indicators are not independent truth |
| Position/trajectory correction | Epoch/sequence-level features and baseline solution | Position delta or trajectory state | Task-level position correction | May hide systematic bias and fail under domain shift |
| End-to-end differentiable PVT | Set of observations and state context | Receiver position/state loss | End-to-end positioning optimization | Does not necessarily identify the true physical error of each satellite |

Keep correction, uncertainty/weighting, reception-state classification and position correction as separately typed outputs. Never reuse one target as another without a documented identifiability argument.

## 3. Private feature autoencoder record

The private v1 research record describes an encoder/decoder width sequence:

~~~text
37 → 24 → 12 → 24 → 37
~~~

The 12-dimensional bottleneck is a compressed representation of a 37-dimensional feature vector. The intended task is offline feature reconstruction. It does not directly output pseudorange correction, receiver coordinates, NLOS labels or calibrated uncertainty.

No training dataset, source traces, processed arrays, checkpoints, weights, derived metrics or private training manifest are included in this repository. The local research record states that dataset licensing metadata and authority to redistribute derived weights were not resolved. Keep these artifacts private until both source-data and derived-artifact rights are established.

## 4. Published research — what can and cannot be transferred

### PrNet — satellite-wise pseudorange correction

Weng, Ling and Liu, “PrNet: A Neural Network for Correcting Pseudoranges to Improve Positioning With Android Raw GNSS Measurements,” IEEE Internet of Things Journal (2024), DOI: [10.1109/JIOT.2024.3392302](https://doi.org/10.1109/JIOT.2024.3392302).

The paper describes a satellite-wise MLP using six satellite/receiver/context feature groups. Training targets are derived using smartphone location truth and smoothing; the loss also accounts for receiver-clock estimation residuals. The corrected ranges are then passed to a model-based positioning engine.

Horizon implications:
- this is a supervised correction problem, not an autoencoder;
- target construction depends on reliable location truth and clock treatment;
- a paper's GPS/GSDC feature schema is not automatically equivalent to Horizon's GPS L1 C/A diagnostic schema;
- reported results are not a performance prediction for Horizon;
- reproduction requires exact feature, target, split and preprocessing parity.

### End-to-end PrNet / differentiable positioning

Weng et al., “Towards End-to-End GPS Localization with Neural Pseudorange Correction,” FUSION 2024, DOI: [10.23919/FUSION59988.2024.10706359](https://doi.org/10.23919/FUSION59988.2024.10706359).

The work differentiates through a nonlinear least-squares positioning stage and trains with final receiver-state loss. This is a different target from supervised physical per-satellite bias labels. A learned correction that improves a position loss must not automatically be interpreted as the true physical bias of each satellite.

### Survey of GNSS machine learning

Mohanty and Gao, “A survey of machine learning techniques for improving Global Navigation Satellite Systems,” EURASIP Journal on Advances in Signal Processing (2024), DOI: [10.1186/s13634-024-01167-7](https://doi.org/10.1186/s13634-024-01167-7).

The survey covers supervised, unsupervised, deep and hybrid learning across signal analysis, anomaly detection, sensor integration, prediction and positioning. It supports treating GNSS ML as multiple task families rather than a single monolithic network.

### Residual-guided hybrid stochastic modelling

Yin et al., “Residual-Guided Hybrid Stochastic Modeling: A Two-Stage Learning Framework for Urban GNSS Positioning Enhancement,” Sensors (2026), DOI: [10.3390/s26175622](https://doi.org/10.3390/s26175622).

This research combines a correction-estimation stage with adaptive observation weighting. Its discussion reports that training in a light urban environment does not guarantee transfer to more severe urban environments. The authors also distinguish task-level positioning loss from the true physical pseudorange error of an individual satellite. Treat it as a design candidate, not a ready-made Horizon model.

### Physics-guided smartphone multipath detection — abstract-level watch item

Agarwal et al., “Physics-guided machine learning framework for smartphone GNSS multipath detection under real-world class imbalance conditions,” Results in Engineering (2026), DOI: [10.1016/j.rineng.2026.112194](https://doi.org/10.1016/j.rineng.2026.112194).

The connected scholarly source returned the abstract but not an open full text. It is therefore a watch-list item only; do not reproduce its reported metrics or make detailed method claims from the abstract alone.

## 5. Dataset register and legal gates

The following status was captured in the Notion research audit dated 2026-11-07. It is a historical research inventory, not a fresh download or license opinion. No dataset was downloaded by this documentation update.

| Dataset/source | Potential use | Audit notes / blockers | Public-project disposition |
|---|---|---|---|
| [GNSSPOS](https://huggingface.co/datasets/Emulated-Inc/gnsspos) | Android raw GNSS with trajectory reference; supervised evaluation only after label qualification | Audit pinned revision 8d13fc0b3ac8833e913e5fa2418940cc00564fb7; 108 trips / 183,995 epochs; 68 trips have altitude, 40 do not; altitude present in 110,962 epochs and absent in 73,033. Hub metadata was other; upstream Google terms must be reviewed | Do not assume every epoch supports a valid 3D/per-satellite label |
| [Mimir 2023](https://zenodo.org/records/8340005) | Self-supervised pretraining and possible supervised evaluation | Audit records CC BY 4.0; reference alignment, device/route split and survey notes still need review | Candidate after manifest and alignment audit |
| [Mimir / Nantes 2024](https://zenodo.org/records/12566912) | Multisensor/context diversity | Audit records CC BY 4.0; large archive and per-survey synchronization need review | Candidate after manifest and alignment audit |
| [454-device Android raw GNSS](https://doi.org/10.5281/zenodo.20092798) | Hardware diversity and OOD/generalization analysis | Audit records 454 captures, 285 device models, 53 hardware platforms, CC BY 4.0; static short captures without independent truth | Suitable for hardware diversity study, not supervised absolute accuracy by itself |
| [WHU-Smartphone](https://github.com/CJQP/WHU-Smartphone-Dataset) | Cross-device/region evaluation | Dataset license was unclear in the audit; base-station observations require separate access | Hold until rights are confirmed |
| [PedROAM](https://github.com/IPNL-POLYU/PedROAM-Dataset) | Pedestrian multisensor external evaluation | Dataset license unclear in audit; lever-arm/reference alignment must be resolved | Hold until rights and alignment are confirmed |
| [KLT dataset](https://github.com/ebhrz/KLTDataset) | Auxiliary NLOS research | Code license and data license are distinct; audit found data license unclear, receiver is not Android and label coverage is limited | Hold until data rights and receiver-domain transfer are assessed |
| [Jammertest 2025](https://huggingface.co/datasets/SimulaMet/gnss-nmea-jammertest25) | Separate interference/jamming anomaly task | NMEA/GSV rather than Android raw pseudorange; audit records CC BY 4.0 | Do not use as a pseudorange-correction dataset |

### GNSSPOS label-qualification warning

The 2026-11-07 audit counted 73,033 epochs without altitude. Horizontal AccuracyMeters does not provide vertical truth uncertainty. MultipathIndicator is a receiver-provided indicator, not independent per-satellite LOS/NLOS ground truth. The audit also flagged possible shared-drive overlap and device/region imbalance.

Before deriving per-satellite correction labels, resolve:
- receiver clock bias and inter-system clock terms;
- event-time/TimeOffset alignment;
- altitude and antenna-reference uncertainty;
- shared drive/session grouping;
- whether the target is identifiable from the available reference;
- whether any train/validation/test leakage exists.

Do not randomly split individual epochs and call the result cross-device generalization.

## 6. Candidate model architecture — research roadmap only

A defensible progression is:

1. **Contract and deterministic baseline:** define immutable per-epoch/per-satellite DTOs, units, missing masks and feature-schema hash; reproduce a conventional WLS baseline.
2. **Self-supervised feature learning:** evaluate masked-feature or masked-satellite reconstruction on legally usable training folds. Keep the autoencoder output as a representation/reconstruction task.
3. **Satellite-wise MLP baseline:** start with a compact per-satellite model for correction or uncertainty; keep correction and uncertainty heads distinct.
4. **Set model comparison:** evaluate DeepSets or a small Set Transformer only if permutation-invariant context across a variable satellite set improves held-out performance over the MLP.
5. **Temporal model:** add GRU/LSTM/attention only if grouped sequential validation shows a gain that justifies latency and memory.
6. **Independent NLOS task:** use independently qualified labels; do not treat Android MultipathIndicator as truth.
7. **Solver integration experiment:** keep the deterministic solver separate and evaluate any learned correction/weighting through a reviewed adapter, never by silently replacing the baseline.

## 7. Mandatory model promotion gates

No model may move from research to product runtime until all applicable gates pass:

- **Data rights:** source dataset, labels, derived features and redistributed weights have documented licenses/permissions.
- **Label validity:** clock, time, altitude, reference frame, antenna lever arm and inter-system terms are resolved.
- **Split integrity:** grouped by drive/session/route/device/region as appropriate; no leakage from adjacent epochs or duplicated traces.
- **Baseline:** deterministic WLS/robust-WLS and non-neural alternatives reported on identical splits.
- **Feature parity:** exact schema, units, normalization, missing mask and ordering match between training and Android inference.
- **Calibration:** uncertainty coverage/reliability and error distributions reported, not just mean error.
- **OOD:** unseen device, region, environment and signal conditions tested; fail-closed abstention behavior demonstrated.
- **Runtime:** model SHA-256, feature-spec SHA-256, input shape and version validated; latency, peak memory, battery and thermal impact measured on supported phones.
- **Isolation:** OFF/SHADOW behavior leaves legacy output unchanged; no hidden Fusion write-back or source switch.
- **Reproducibility:** training config, seeds, dataset revisions, code revision, environment and evaluation artifacts recorded.

Training should remain offline on a controlled workstation. If mobile inference is eventually selected, evaluate a pinned LiteRT CPU runtime only after dependency, operator, parity and device-performance checks.

## 8. Tool and evidence provenance

Research references in this register were cross-checked against connected scholarly search/fetch results (CoChat) and SciSpace search metadata. Full text was available for PrNet, the 2024 GNSS ML survey and the 2026 residual-guided study; the 2026 physics-guided multipath paper was available only as an abstract in the connected source.

Dataset counts, licensing notes and private autoencoder shape originate from Notion research records:
- Neural Lab — Independent Section Architecture Research — 2026-11-07;
- Horizon Neural Engine — Base-training research — 2026-11-07.

No training, inference, dataset download, checkpoint export or model deployment occurred during this documentation work.
