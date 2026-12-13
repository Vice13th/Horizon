# Neural Lab — implementation, research and model roadmap

**Public source status:** CSV intake and aggregate summaries are implemented inside the unified Fusion observatory. A versioned decision tensor and separately labeled advisory panels are connected to the same committed Fusion window. Neural inference and training are not shipped in this repository.

## 1. What is implemented now

The public `:neural-lab` Gradle module contains:
- `GnssLoggerRawCsvParser`: a bounded streaming parser for a user-selected GNSSLogger Raw CSV;
- `NeuralLabImportPanel`: a reusable Compose intake panel embedded in Fusion;
- `:neural-lab-contracts`: immutable import result models and Android constellation/SVID validation.

The parser requires a GNSSLogger `Raw` header and the required columns `Svid`, `Cn0DbHz` and `ConstellationType`. It validates constellation values and documented SVID ranges, finite C/N0 values and CSV quoting. It rejects malformed/unsupported rows and reports a bounded sample of issues.

Current resource limits:
- maximum file size: 10 MiB;
- maximum Raw rows: 200,000;
- maximum physical line: 64 KiB;
- maximum displayed issue samples: 20.

The result contains byte/row counts, valid/rejected counts, unique satellites, per-constellation row/satellite counts and minimum/mean/maximum C/N0. It is aggregate-only: the parser does not retain the original URI or raw measurement rows. The selected file is not written into Room or the live Fusion tensor. The former standalone route is now a compatibility alias to the integrated Fusion workspace.

### What the current Neural Lab screen does not do

It does not:
- train, load or execute a neural network;
- package model weights or a LiteRT/TFLite runtime;
- classify LOS/NLOS or multipath;
- calculate pseudorange, satellite position or PVT;
- calculate positioning error or a calibrated confidence score;
- persist the original CSV or mix imported aggregates into the live Fusion decision window;
- download a model or dataset.

This is deliberate and should not be described as a deployed neural navigation engine.

## 2. Shared Fusion decision input and GNSS ML policy seam

`FusionDecisionTensor` builds a fixed, versioned, bounded feature vector from the current immutable Fusion snapshot. It carries the window identity, missing-channel bitmask and feature-spec SHA-256. Only fresh features with trusted evidence states participate. Imported CSV summaries are kept separate from this live input.

The Fusion screen exposes distinct decision, model-accuracy/calibration, and possible-error panels. The decision is currently an evidence-gated rule advisory (`ABSTAINED`, `REVIEW_REQUIRED`, or `NO_RULE_TRIGGERED`), not a neural prediction. It never labels a clear window as normal and never changes acquisition or navigation values.

The app contains `analysis/ml/GnssMlPolicy.kt`, which defines:
- `GnssMlInput`: feature values, missing-feature mask and feature-spec SHA-256;
- `GnssMlPrediction`: NLOS probability, pseudorange correction in metres and correction standard deviation in metres;
- `GnssMlModelIdentity`: model hash, feature schema hash and expected input size;
- `GnssMlGuardrails`: maximum correction, maximum correction uncertainty and minimum confidence;
- `GnssMlInferencePort`: an interface through which an inference backend could be supplied.

Modes:
- **OFF (default):** returns the legacy value without calling a model.
- **SHADOW:** validates a model prediction but always preserves the legacy selected value.
- **ACTIVE:** can select a bounded correction only after identity, feature schema, shape, finite-value, uncertainty and confidence checks pass.

Important: the tensor builder and policy have unit tests, but no production inference backend, model asset, labeled holdout set or app runtime call site is wired in this source snapshot. Model inference is not performed; accuracy, calibration, false-alarm rate and numeric error bounds remain unavailable. ACTIVE is a guarded branch in a policy class, not an enabled product feature.

## 3. Research tasks are different model problems

The Neural Lab research track distinguishes at least four different learning objectives. They must not be collapsed into one generic “GNSS neural network”.

### A. Feature autoencoder — self-supervised reconstruction

An autoencoder learns to reconstruct a feature vector:

$$
x\in\mathbb R^d
\xrightarrow{encoder}
z\in\mathbb R^k
\xrightarrow{decoder}
\hat x\in\mathbb R^d
$$

A reconstruction loss measures the difference between observed and reconstructed features. It can reveal feature combinations the model reconstructs poorly, but a large residual is not automatically an invalid measurement, NLOS label, spoofing event or position error.

A private offline feature-autoencoder experiment is recorded in the local research archive. Its dataset, processed arrays, checkpoints, weights and detailed data-derived metrics are not part of this public repository. Dataset license metadata and authority to redistribute derived weights remain unresolved. Do not copy those artifacts into GitHub or infer deployment readiness from the experiment.

The private v1 experiment record identifies a compact **37 → 24 → 12 → 24 → 37** encoder/decoder shape with a 12-dimensional bottleneck. This is an offline feature-reconstruction model: its output is a reconstructed feature vector, not a position, pseudorange correction, NLOS label or confidence estimate. The layer-width record is included to explain the research direction; the model implementation, training code, data, checkpoints and weights are not part of this repository.
~~~mermaid
flowchart LR
    X["37-dimensional input"] --> E["Encoder: 24"]
    E --> Z["Latent representation: 12"]
    Z --> D["Decoder: 24"]
    D --> R["37-dimensional reconstruction"]
    X -. compare .-> LOSS["Feature reconstruction residual"]
    R --> LOSS
~~~

### B. Satellite-wise correction model — supervised regression

A future per-satellite model could consume a typed satellite feature vector and estimate a pseudorange correction:

$$
\Delta P_i=f_\theta(\phi_i, context)
$$

This task requires trustworthy target labels, valid receiver-clock and signal-bias handling, satellite state/geometry and independent reference truth. Without those, a regression target can encode label error rather than physical range bias.

### C. Quality/uncertainty estimation — weighting support

A separate head could estimate a measurement-quality score or log uncertainty:

$$
\hat\sigma_i=\exp(g_\theta(\phi_i,context))
$$

This output would only be useful after calibration and cross-device validation. It should influence a reviewed estimator weighting policy—not be interpreted as truth or certainty merely because it is a neural output.

### D. LOS/NLOS or multipath classification

A classifier estimates a probability for a precisely defined label:

$$
p_i=P(y_i=\text{NLOS}\mid\phi_i)
$$

This is a different target from pseudorange correction and feature reconstruction. Android `MultipathIndicator` is receiver-provided metadata, not independent physical LOS/NLOS ground truth. Proxy labels must be named as proxies and their dependency on input features audited.

## 4. Candidate model families (research only)

The architecture research recommends starting with small, interpretable baselines and increasing complexity only when held-out evidence justifies it.

| Candidate | Appropriate role | Important constraint |
|---|---|---|
| Linear/PCA baseline | Transparent dimensionality/reconstruction baseline | Must be rank-matched and fitted on training data only |
| Small MLP | Per-satellite regression/classification baseline | Requires a frozen feature schema and device-aware normalization |
| DeepSets | Permutation-invariant processing of a variable-size satellite set | Must preserve satellite identity/masks and avoid leaking labels |
| Small attention/Set Transformer | Context across satellites | Added latency/complexity must beat simpler baselines in ablation |
| JEPA/masked-sector pretraining | Candidate self-supervised representation learning | Must use legal data and group-disjoint splits; not a current app component |
| Temporal model (e.g. GRU/Mamba) | Sequence context | Requires event-time correctness and causal replay rules |

A proposed future hybrid flow is:

~~~mermaid
flowchart LR
    RAW[Eligible per-satellite observations] --> FEAT[Versioned feature builder]
    FEAT --> ENC[MLP / DeepSets encoder]
    ENC --> HEADS[Separate correction, uncertainty and quality heads]
    HEADS --> POLICY[Hash, OOD, calibration and fail-closed policy]
    POLICY --> WLS[Classical WLS / robust-WLS solver]
    WLS --> OUT[Position result with explicit status]
    POLICY -. independent task .-> NLOS[LOS/NLOS research classifier]
~~~

This is a research architecture, not current product wiring. A neural model must not bypass the deterministic solver, evidence checks or abstention policy.

## 5. Required data and scientific gates

Before supervised training or model promotion:

1. **Legal provenance:** record dataset owner, uploader/mirror authority, license, permitted use, redistribution and derived-weight rights.
2. **Immutable intake:** checksum raw files; preserve original values; record parser/schema versions.
3. **Clock and signal contract:** verify event-time joins, TimeOffsetNanos sign, FullBias/Bias treatment, signal identity, code type, inter-signal/inter-system bias and discontinuity handling.
4. **Reference truth:** qualify time alignment, antenna/phone lever arm, reference frame, altitude uncertainty and receiver clock nuisance states.
5. **Leakage-resistant split:** group by shared drive/session/trip/device/region as appropriate; fit normalization only on training groups; keep official test data sealed.
6. **Classical baselines:** establish SPP/WLS and robust-WLS where the upstream physical chain is valid; compare against rank-matched PCA/linear baselines for reconstruction tasks.
7. **Task-specific metrics:** distinguish reconstruction residual, correction error, position error, classifier precision/recall, calibration and availability.
8. **Tail/OOD analysis:** investigate rare feature ranges and feature-wise regressions; do not set a universal threshold from an aggregate residual.
9. **Runtime parity:** compare offline model output with the target Android implementation; verify model hash, feature hash, quantization and missing-value behavior.
10. **Device qualification:** benchmark latency, memory, thermal behavior, power and cross-device generalization on independent devices/routes.

The private GNSSPOS research archive records unresolved dataset license/derived-weight rights and known feature-wise/tail limitations. Public documentation intentionally does not publish private data identifiers, split manifests, weights or data-derived performance metrics.

## 6. Promotion policy

Recommended state progression:

- **Research:** offline experiments only; no product behavior.
- **SHADOW:** inference may be evaluated without changing the legacy value, after model/data/runtime gates are approved.
- **ACTIVE:** only after independent scientific validation, calibrated uncertainty, OOD/abstention, device acceptance and explicit release approval.

The public code currently provides the OFF/SHADOW/guardrail policy seam and a versioned Fusion decision-tensor/advisory workflow, but no neural model runtime is connected. The integrated workspace offers CSV inspection and explicitly rule-based observatory cards; it does not produce a neural prediction.

## Research references and dataset register

The public/private boundary, research-paper notes, dataset provenance/licensing audit and model promotion gates are maintained separately in the [Neural/GNSS research register](../research/NEURAL_GNSS_RESEARCH_REGISTER.md). The register distinguishes published methods from Horizon experiments and does not imply deployment.
