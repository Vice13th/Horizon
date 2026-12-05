# Horizon Observatory 2 — Fusion Lab: Deep Research & Dedicated System Design

**Date:** 2026-10-25
**Status:** Research baseline for the implemented first increment. Implementation and validation receipt: `docs/verification/FUSION_LAB_IMPLEMENTATION_RECEIPT_2026-10-25.md`. Hardware-specific radio validation, ML evaluation, and later state-estimation modules remain open.
**Workspace / branch:** `C:\\Horizon2-fusion-lab` / `feat/fusion-lab-2026-10-25`
**Scope:** Independent Fusion subsystem, not a merger or re-labeling of previous panel proposals.

## 1. Explicit design boundary

Fusion Lab is a **new analytical subsystem with its own panels, domain objects, algorithms, state, and export provenance**. It is not the previous “Signal & Environment Matrix” plus “Observation Integrity & Cross-Source Timeline,” and those concepts must not be blended into this design. They may remain separate system-level surfaces. Fusion Lab answers a different question:

> Given heterogeneous observations that were sampled at different times, with different units, uncertainty, missingness, and reliability, which cross-source relationships or state estimates are actually supported by the evidence, how sensitive are they to assumptions, and can another run reproduce the result?

Fusion Lab must not imply that every source estimates the same physical variable. GNSS position, GNSS signal observables, cellular radio quality, Wi-Fi scan results, BLE advertisement RSSI, inertial vectors, and environmental readings are not interchangeable evidence. No one-dimensional “environment score” is appropriate as the default output.

### Out of scope

- Reusing or merging the two earlier panel concepts under a Fusion label.
- Claiming a physical position from Wi-Fi/BLE observations without a separately specified and validated positioning model.
- Treating RSSI as distance, a radio address as a stable identity, co-occurrence as causation, or an anomaly flag as proof of jamming/spoofing/interference.
- Hidden or indefinite scanning, person/device identity resolution, active probing, RF injection, deauthentication, or network association.
- Shipping a learned model without a dataset protocol, held-out validation, calibration assessment, drift handling, and a model card.
- Any assertion that Fusion Lab already improves accuracy. The research informs architecture; Horizon-specific benefit remains unverified.

## 2. Research method and evidence confidence

This design synthesizes official Android documentation, current library documentation, research-paper indices and abstracts/full-text passages where available, and the repository architecture report previously created. It distinguishes **platform facts**, **paper-specific results**, and **engineering proposals**.

Tool coverage in this pass:
- **Used:** Exa (search and full-page extraction), Firecrawl (paper index, paper passages and a multi-source research run), SciSpace (paper search), Sider Scholar/OpenAlex (paper discovery), Consensus research tools attempted, Acumen/Talarion (current-state brief), Context7 (official Android and Kotlin coroutine docs), Wolfram (numerical calculation), and Readwise Reader/highlights search.
- **Unavailable or incomplete:** Elicit API explicitly returned `api_access_denied` for the connected account; Hugging Face paper search returned “tool not found” despite being listed in the initial catalogue; the Readwise highlight search failed and its successful Reader search was unrelated to fusion; some Wolfram semantic lookups returned no results; some scholarly search results were noisy and were not treated as evidence without follow-up. A running Firecrawl research agent is not counted as a completed source until its result is retrieved.
- **Important limitation:** Search results and abstracts are not proof of algorithm suitability. Navigation-focused studies often assume a well-defined latent state and sensor measurement models; that assumption does not hold for every pair of heterogeneous radio/environment features in Horizon.

## 3. Repository baseline (from read-only inspection)

The repository already has a useful acquisition contract and evidence envelope:
- `ObservationSource`: source status, `Flow<RawObservation>`, `start()`, and `stop()`.
- `RawObservation` carries source/provider, UTC event time, source and ingestion monotonic time, sequence number, technology, capability/evidence state, provenance, timestamp domain and optional timestamp uncertainty.
- The service currently connects GNSS fix/raw, cellular and device-sensor sources, serializes ingress, assigns sequencing/ingestion metadata, persists observations, and publishes the live bus after durable persistence.
- Room observation records keep session/sequence/time/source/technology/type/provider, raw and normalized payloads, timestamp domain/uncertainty, capability state, evidence status and provenance.
- Current session analysis has source summaries and basic sequence/time integrity checks; current export supports CSV/JSON-style artifacts and SHA-256 metadata.
- The existing adapter/envelope structure is a practical foundation; it does **not** yet prove that feature normalization, pairwise time alignment, model lineage or Fusion-specific evaluation exist.
- Previous repository research reported compile/target SDK 36, min SDK 26, and no current Wi-Fi/Bluetooth scan permissions in the manifest. Re-verify these against source at implementation time before changing permissions.

## 4. What the research implies — and does not imply

### 4.1 Heterogeneity, missingness, and asynchronous acquisition are first-class

Navigation research explicitly handles non-synchronous measurement epochs, variable delivery latency, sensor calibration and missing observations. The 2024 NAVIGATION paper on uncertain measurement epochs uses a linearized temporal measurement update and Monte Carlo analysis to study the impact of epoch uncertainty; its conclusions are tied to its modeled navigation problem, not a generic permission to join every two readings. MINS (2023) uses asynchronous interpolation, dynamic state cloning, and online spatial/temporal calibration for tightly coupled navigation sensors. The transferable point is to model time and calibration explicitly; the non-transferable part is assuming its physical state model fits Wi-Fi/BLE/cellular feature analytics.

Sources:
- Brouk & DeMars, *Kalman Filtering with Uncertain and Asynchronous Measurement Epochs* (2024): https://navi.ion.org/content/71/3/navi.652
- Lee et al., *MINS: Efficient and Robust Multisensor-aided Inertial Navigation System* (2023): https://arxiv.org/abs/2309.15390
- Lin & Sun, *Distributed fusion estimator for multi-sensor asynchronous sampling systems with missing measurements* (2016): https://digital-library.theiet.org/doi/full/10.1049/iet-spr.2016.0017

### 4.2 Unknown correlation changes the valid fusion rule

The inverse covariance intersection paper for asynchronous measurements explicitly targets cases with missing observations and unknown correlation between information sources; it combines compatible local state estimates under those assumptions. Covariance-intersection methods are not a universal algorithm for arbitrary features: estimates must refer to the **same latent state**, in compatible coordinates, and have meaningful covariance estimates. A Wi-Fi RSSI value and a GNSS latitude cannot be fused through covariance intersection simply because both are “sensor data.”

Sources:
- Guo et al., *Distributed asynchronous measurement system fusion estimation based on inverse covariance intersection algorithm* (2024): https://doi.org/10.1038/s41598-024-54761-y
- *Overlapping Covariance Intersection: Fusion with Partial Structural Knowledge of Correlation from Multiple Sources* (arXiv:2603.16768; revised 2026-10-01): https://arxiv.org/abs/2603.16768. This work studies a tighter class of conservative estimates when partial structure of cross-correlations is known. It strengthens the recommendation to document correlation assumptions, but still applies to compatible state estimates, not arbitrary feature-level observability data.

### 4.3 Selective fusion is better than forced fusion

“Learning Selective Sensor Fusion for States Estimation” argues that feature relevance depends on measurement reliability and environmental / motion dynamics, and contrasts soft feature weighting with stochastic hard selection. This supports a selective design principle: expose whether a modality contributed, was downweighted, was rejected, or was unavailable. It does **not** establish that a learned gate is reliable on Horizon; the paper’s image/LiDAR/IMU/navigation settings and learned feature representations differ from the proposed app’s sparse Wi-Fi/BLE scans and raw operating-system telemetry.

Source:
- *Learning Selective Sensor Fusion for States Estimation* (arXiv): https://arxiv.org/abs/1912.13077

### 4.4 Explainable change detection is a separate problem from state estimation

Recent work on conditional Cauchy–Schwarz divergence proposes identifying sensor-wise changes in conditional relationships, not only global deviations. This is a promising candidate for a later cross-modal dependency-shift detector because it can point to which relationships changed. It still needs baseline data, enough samples, drift analysis, false-alarm measurement and an explicit decision about what “normal” means for a session. It should not be the initial primary algorithm.

Source:
- Wang et al., *Interpretable Sensor Change Detection via Conditional Cauchy–Schwarz Divergence* (2026): https://doi.org/10.3390/s26061791

### 4.5 Uncertainty-aware ML provides useful design ideas, but modality-specific evidence matters

Mutual-information-calibrated conformal feature fusion combines uncertainty calibration with camera/LiDAR features for 3D detection. Its efficient calibration ideas are relevant as a research lead, but its benchmark and assumptions are not direct validation of asynchronous GNSS/Wi-Fi/BLE/cellular evidence. Likewise, unsupervised anomaly-detection papers cannot establish what a radio anomaly means without a defensible baseline and independent ground truth.

Source:
- Stutts et al., *Mutual Information-calibrated Conformal Feature Fusion for Uncertainty-Aware Multimodal 3D Object Detection at the Edge* (2023): https://arxiv.org/abs/2309.09593

### 4.6 Traceability is part of the analysis result, not optional metadata

Metrology/IIoT work on sensor traceability supports retaining measurement method, instrument/source metadata, preprocessing and transformations. A Fusion result must name the input observations, definitions, time window, calibration assumptions and algorithm version. A screenshot alone is insufficient to reproduce the result.

Source:
- Eichstädt et al., *Toward Smart Traceability for Digital Sensors and the Industrial Internet of Things* (2021): https://pmc.ncbi.nlm.nih.gov/articles/PMC7998976/


## 5. Fusion Lab's algorithm boundary: two lanes, not one universal “fusion score”

The core design should keep two different classes of outputs apart:

1. **Evidence/relationship analysis (default, first release).** Answers “which measurements are temporally comparable?”, “what changed?”, “which modalities agree or disagree on a defined property?”, “is the relationship stable enough to report?” This lane can analyze heterogeneous observations without pretending they estimate one state.
2. **Physical-state estimation (opt-in algorithm module).** Answers a specifically defined state-estimation problem, such as GNSS/IMU trajectory estimation, only after a state vector, dynamics model, measurement functions, sensor extrinsics/time offsets, covariance assumptions and ground-truth evaluation have been specified. Only compatible measurements enter that estimator.

Fusion Lab should support an algorithm registry; each module declares its input types, time semantics, model requirements, output types, expected compute cost, assumptions, and refusal reasons. The engine must reject incompatible joins rather than silently coerce features.

### Algorithm-selection table

| Family | Appropriate use | Strength | Main risks / prerequisites | Horizon decision |
|---|---|---|---|---|
| Event-time association / temporal joins | Correlate samples/events that may be asynchronous | Transparent and auditable; does not require a shared latent state | Clock-domain mismatch; uncertain or interval-valued time; arbitrary tolerance creates false associations | **First release foundation** |
| Robust univariate statistics (median/MAD, quantiles, EWMA) | Within-feature drift, abrupt value changes, outlier screening | Cheap, explainable, no labels required to start | Baseline contamination, small sample sizes, nonstationarity and multiple comparisons | **First release** with minimum-sample gates |
| Pairwise dependency / lag analysis | Track whether two defined features change together over a chosen window | Exposes lag and sample support | Autocorrelation, common-cause confounding, selection bias, unequal sampling and Simpson's paradox | **First release as descriptive evidence**, never causality |
| CUSUM / sequential change detection | Detect persistent shift relative to a validated baseline | Lightweight and gives an interpretable accumulation statistic | Baseline/threshold choice controls false alarms and delay | **Phase 2**, after baseline protocol |
| Kalman / EKF / UKF | Continuous state estimation with defined process and measurement models | Fast and mathematically analyzable; uncertainty covariance can be propagated | Model mismatch, incorrect covariance, outliers, stale measurements, unmodeled time offsets and observability gaps | **Only in a state-specific module**, not the universal matrix |
| Particle filter | Strong nonlinearities or non-Gaussian / multimodal state posteriors | Flexible posterior representation | More computation; particle degeneracy and parameter sensitivity | Later optional module, only if simpler models fail validated requirements |
| Covariance intersection / inverse-covariance fusion | Combine compatible estimates when cross-correlation is unknown | Can preserve conservative covariance under assumptions | Requires estimates of same state and meaningful uncertainty; not for arbitrary signals | Optional state-estimation backend |
| Dempster-Shafer / evidence-theoretic fusion | Structured uncertain evidence with defensible evidence masses | Can represent ignorance separately from belief | Evidence-source dependence and conflicting evidence can make results misleading | Do not use as a generic “confidence blender”; research only |
| PCA / robust PCA residuals | Multivariate feature deviations after normalization and adequate baseline | Compact, moderately interpretable contribution/residual diagnostics | Linear structure, scale effects, rank selection, missing data | Candidate later baseline |
| Conditional divergence / information-theoretic dependency shift | Changes in inter-feature conditional relationships | Potential sensor-wise explanations of relationship shifts | Requires enough samples and careful estimator selection; results are distribution-level, not causal | Research candidate for later phase |
| Autoencoder / temporal CNN / graph neural model | Complex recurrent or nonlinear patterns if data volume and labels/baselines warrant it | Can find patterns not captured by simple statistics | Data leakage, overfitting, hidden failure modes, model drift, poor calibration and high evaluation burden | **Not in MVP**; compare against simple baselines first |
| Selective / gated fusion | Downweight or exclude unreliable feature branches | Avoids “every sensor always contributes” assumption | Learned gate requires representative training/validation data and can learn spurious shortcuts | Design principle now; learned implementation later only after data |

## 6. Event-time, uncertainty and association mathematics

### 6.1 Keep clock domains distinct

For source (i), let the recorded clock reading be (	au_i). Map it to a common session time only when the clock relationship is known or estimable:

[
t_i = a_i 	au_i + b_i
]

Here, (b_i) is offset and (a_i) is rate/skew. Do not estimate these silently from loose correlations. When a stable source monotonic clock is available, use it for within-session order; preserve UTC/wall time for external interpretation and keep clock-domain labels. If a clock mapping is not justified, represent the event as **not safely comparable in time** rather than fabricating a precise timestamp.

Each event should carry:
- source acquisition timestamp and domain (if provided);
- session monotonic timestamp and ingestion timestamp;
- estimated time uncertainty / interval (or explicit “unknown”);
- delivery latency, where computable;
- source sequence, event/window ID and scan request/completion metadata for scans.

### 6.2 Compare uncertain point timestamps probabilistically

For two point events with estimated times (hat t_i,hat t_j), define the mean difference (Delta=hat t_i-hat t_j). With independent timing uncertainties (sigma_i,sigma_j):

[
sigma_Delta=sqrt{sigma_i^2+sigma_j^2}
]

For a temporal tolerance (w), the probability that their true time difference lies within the tolerance under a Gaussian timing-error approximation is:

[
P(|T_i-T_j|le w)=
Phileft(rac{w-Delta}{sigma_Delta}ight)
-Phileft(rac{-w-Delta}{sigma_Delta}ight)
]

where (Phi) is the standard-normal CDF. This is an optional, **model-dependent** gate, not a claim that the sensors are measuring the same thing. Where independence or Gaussian errors cannot be defended, use an interval-based match state and expose the assumption rather than outputting a probability.

**Illustrative calculation, Wolfram-checked:** if timing standard deviations are 20 ms and 3 ms, then combined uncertainty is (sqrt{20^2+3^2}=20.224) ms. This does not justify a 20 ms universal tolerance; it shows that timing uncertainty from one source dominates and should be visible in the match decision.

### 6.3 Scan windows are intervals, not instantaneous samples

Wi-Fi and BLE scans have start/stop windows, callbacks, batching and result ages. Use an interval representation such as (I_s=[t_{start},t_{end}]) and preserve the timestamp of each individual result when the platform exposes it. For event/window comparison, a duration overlap score such as

[
J(I_i,I_j)=rac{|I_icap I_j|}{|I_icup I_j|}
]

may help describe overlap, but it is not a confidence probability or proof of common causation. If the API does not provide a reliable measurement epoch for a feature, mark epoch uncertainty as unknown and avoid tight alignment claims.

### 6.4 Per-source freshness / missingness must be typed

At a chosen analysis reference time (t), age is (age_i=t-hat t_i) only if the timestamp is comparable to (t). Otherwise display age as unknown. Freshness limits should be specific to source type and use case; Wi-Fi scan results cannot be evaluated against a GNSS-rate expectation.

Do not use zero as a missing-data substitute. Distinguish at least:
- `OBSERVED` — a new valid observation exists;
- `VALID_EMPTY_RESULT` — the source ran successfully and returned no entries;
- `NOT_REQUESTED` — source is disabled / scan was not requested;
- `NO_SAMPLE` — no sample available in this window;
- `STALE_RESULT` — data exists but exceeds its freshness rule;
- `PERMISSION_DENIED`, `SOURCE_DISABLED`, `UNSUPPORTED`, `THROTTLED`, `FAILED`;
- `INGESTION_GAP` or `PERSISTENCE_FAILURE`;
- `TIME_NOT_COMPARABLE` — clock relationship or timestamp uncertainty prevents a safe time join.

A scan failure followed by reading cached results must preserve both facts: “scan failed” and “old results available.” Never make stale values appear new because the collector fetched them now.

## 7. Source-specific feature and relationship contract

Every feature descriptor should be versioned and declare its type, unit, valid range, aggregation rule, expected cadence (optional), clock semantics, source freshness policy, null policy, privacy class, derivation, and minimum sample requirements.

| Modality | Feature examples | Fusion cautions |
|---|---|---|
| GNSS raw / fix / clock / navigation / antenna | fix accuracy and age; C/N0 distributions; carrier/frequency/constellation; measurement counts; clock metrics; used-in-fix state | Distinguish raw observables from receiver-derived status; constellation/SVID is an observation, not a global identity; do not infer spoofing from one statistic |
| Cellular | RAT / band where exposed; serving/neighbour state; RSRP/RSRQ/RSSNR/CQI only if provided; registration state; measurement age | Permissions and device/API variation affect visibility; do not infer network outage or jamming from unavailable cells |
| Wi-Fi | RSSI, frequency/channel, scan status, result age, scan window, number of visible entries, optional channel distribution | Results can be cached; scan-completion broadcasts can reflect platform/other-app scans; throttle/idle/hardware failures must be features |
| BLE | RSSI distribution, result count, service/manufacturer fields after allowlist/redaction, scan settings, callback age | Addresses may randomize; names/payloads may be absent or spoofed; RSSI is not a distance measurement without a validated model |
| IMU / motion | acceleration/gyro/gravity/rotation vectors, sampling interval, sensor accuracy/status, derived magnitude and variance | Axis/frame convention, units, sampling rate and calibration matter; do not join through UTC if monotonic timestamps provide better local timing |
| Environmental sensors | pressure, light, proximity and other supported fields, with units and sensor status | Different vendors and devices have different characteristics; preserve calibration and device metadata |
| System/acquisition | source start/stop, permission changes, queue backpressure, sequence gaps, scan request/results, persistence errors | This context explains data availability but is not itself a measurement of the external environment |

Use a typed feature key rather than the raw JSON path alone, e.g. `(sourceType, featureId, unit, definitionVersion)`. Derived features include input observation IDs and the exact version of their transform. Do not treat two values as comparable merely because both are normalized to 0–1; normalization preserves neither physical meaning nor calibration by itself.


## 8. Proposed Fusion Lab architecture

### 8.1 Pipeline

```text
Source adapters
  -> immutable RawObservation + acquisition context
  -> typed feature extraction (versioned)
  -> per-source quality / freshness descriptors
  -> event-time association service
  -> relationship / state-estimation module selected by typed contract
  -> evidence + uncertainty + counter-evidence + abstention
  -> append-only AnalysisRun / FeatureRelation / Finding records
  -> dedicated Fusion Lab panels, replay and export
```

This is a conceptual flow, not a proposal to create all classes in one migration. Keep raw observations authoritative. Derived state is an append-only, versioned view over raw records. Re-running a new algorithm version must not mutate the source observations or rewrite old findings.

### 8.2 Suggested domain objects (proposal; exact names are not yet committed)

- `FeatureDefinition`: stable ID, semantic meaning, units, type/range, transform version, null/freshness policy, and privacy class.
- `FeatureValue`: observation/session IDs, event-time metadata, value and units, uncertainty, quality dimensions, provenance and redaction status.
- `AssociationDecision`: left/right feature IDs, window, join algorithm/version, timestamp uncertainty, match probability or match state, lag, support count, exclusions and assumptions.
- `FusionModelSpec`: model class, state schema, source-to-measurement mappings, noise/covariance semantics, calibration revision, required observations, supported modalities and explicit refusal conditions.
- `AnalysisRun`: immutable input snapshot/query fingerprint, analysis configuration, algorithm version, window, build/app version, start/end time, result row counts and integrity digest.
- `FusionFinding`: typed finding, outcome/effect size, uncertainty, evidence IDs, counter-evidence, missingness, calibration coverage, limitations, and abstention reason if no conclusion is made.
- `ReplayComparison`: baseline run vs modified run, changed settings/modality, output deltas and run identities.

First check whether normalized feature and analysis tables are required for scale; the current raw/normalized JSON model may be adequate for the first pure-JVM prototypes. Any Room schema change requires a reviewed migration plan, migration tests, export compatibility checks, and rollback considerations.

### 8.3 Queue, lifecycle and deterministic replay

- Fusion computations must run off the main thread and must not block the active acquisition path.
- The acquisition queue should preserve current semantics; if a derived-work queue is bounded, every drop/overflow must be counted, surfaced, and linkable to the analysis run. Never drop silently.
- Scan callbacks and sensor streams may arrive after a nominal event-time window closes. Define a watermark / allowed-lateness policy per source and permit recomputation of affected windows with a new run ID.
- Use one explicit session analysis clock; wall-clock jumps must not reorder within-session events.
- Use deterministic ordering and stable feature definitions so the same input/configuration yields the same result where the algorithm is deterministic.
- Persist “model unavailable”, “not enough samples”, “clock not comparable”, and “calibration absent” as honest states rather than fallback scores.
- No database, service or UI state should be destroyed merely to test Fusion. Test using synthetic in-memory fixtures and imported/offline sample files first.

## 9. Dedicated UI: Fusion Lab, not previous panels under new titles

Fusion Lab should be a separate top-level analytical workspace with its own run selector, analysis configuration and evidence drill-down. Initial panels are proposed below; these are new fusion-specific surfaces and must not be combined with the previous Signal & Environment Matrix or Observation Integrity & Cross-Source Timeline.

### Panel F1 — Fusion Topology Explorer

**Question:** Which measurements/features have a supported temporal or statistical relationship, what is the lag, and what evidence supports it?

- Display a graph where nodes are typed features or modality groups; edges are temporal associations, measured dependencies, or model-declared constraints.
- Show edge type explicitly: `TEMPORAL_OVERLAP`, `ASSOCIATION`, `MODEL_CONSTRAINT`, `DERIVED_FROM`. These are not synonymous.
- Each edge shows time window, lag distribution, sample count/effective sample count, missingness, method/version, effect size and uncertainty interval.
- Clicking an edge opens source observations, raw measurement times, clock assumptions, rejected samples, and alternative lag/window settings.
- Explicitly label correlations as descriptive; a graph edge does not prove causal influence.
- Prevent an edge from being scored where sample support, time comparability, unit semantics or the relationship model fails minimum requirements.

**Why this is distinct:** it explores the structure of the fusion relationships, not a general source-health matrix or an integrity event timeline.

### Panel F2 — Multimodal Evidence Tensor

**Question:** What did each selected modality contribute to a particular fusion window, and what is missing or incompatible?

- Show a three-dimensional logical view: feature/source × analysis window × evidence type. A two-dimensional table with time-window scrubber is acceptable for the initial handset layout.
- Cells encode measurement/derived value, unit, uncertainty, freshness and missingness separately. Do not use color alone.
- Allow selecting a finding or feature to trace every cell back to raw observation IDs.
- Support modality ablation: hide/exclude one source *for an offline re-analysis* and compare the result without changing raw records.
- No universal scalar quality score; source reliability remains a vector of interpretable dimensions.

**Why this is distinct:** it is the input-and-contribution workspace for a fusion run, not a signal distribution dashboard.

### Panel F3 — Residual & Uncertainty Lab

**Question:** Where does a defined model disagree with measurements, how large is the uncertainty, and is the model eligible to conclude?

- For a state-estimation model, display estimated state and uncertainty envelope, innovation/residual distributions, normalized innovation squared only where its assumptions hold, and which sensor updates were accepted/downweighted/rejected.
- For non-state relationship analysis, show effect size and interval, temporal-association probability or state, and sensitivity to window/normalization choices.
- Separate three concepts: measurement uncertainty, model/parameter uncertainty, and evidence sufficiency.
- Provide an explicit “insufficient evidence / abstain” outcome and show why.
- Do not display a probabilistic confidence percentage unless its definition and calibration procedure are available in the run metadata.

**Why this is distinct:** it is a mathematical diagnostic surface for a selected fusion model or relationship, not a generic anomaly list.

### Panel F4 — Fusion Hypothesis Workbench

**Question:** Which explicit relationship or model hypotheses were tested, what evidence supports/contradicts them, and which assumptions determine the outcome?

- Let the user choose a predefined typed analysis, time window, feature pair/group, lag range and threshold version.
- Treat hypotheses as versioned configuration objects; do not silently let UI text become executable formulas.
- Display support count, excluded observations, counter-evidence and sensitivity runs.
- Keep hypothesis templates safe and finite at first: e.g. “dependency between X and Y changed relative to this baseline,” not “the phone detected jamming.”
- Every output must be traceable to deterministic parameters and input IDs.

**Why this is distinct:** it is an interactive scientific analysis workflow, not a general telemetry dashboard.

### Panel F5 — Replay, Ablation & Evaluation Bench

**Question:** Does a proposed algorithm actually improve measured outcomes against a defined baseline, and under which conditions does it fail?

- Choose a recorded/synthetic dataset and replay a versioned algorithm configuration offline.
- Compare baseline vs candidate, and whole-modality vs modality-ablated runs.
- For labeled tasks, report precision/recall, F1 or PR-AUC, false-positive rate at a declared threshold, detection delay, confusion matrix and per-environment/device breakdown.
- For continuous state estimation with truth, report horizontal/vertical position error or RMSE as appropriate, bias, error percentile, interval coverage, consistency and runtime.
- For probabilistic outputs, evaluate interval/region coverage at target nominal levels, log loss / Brier score where applicable, and calibration curves.
- Report compute time, p50/p95/p99 latency, memory/PSS, queue backlog, dropped samples and battery impact on actual target hardware.
- Show dataset and license provenance, train/test split policy, target device/API, model file hash and known limitations.

**Why this is distinct:** it makes Fusion a testable analysis system rather than just a visualization of current observations.

### Panel F6 — Fusion Finding Inspector

**Question:** What exactly warrants this finding, what contradicts it, and can it be reproduced?

- Detail view contains conclusion type, strength/effect size, uncertainty, window, assumptions, input set, supporting and counter-evidence, algorithm/config/model version, calibration details, execution digest and export links.
- Include “what would change this conclusion?” fields: data needed, model gate failed, missing modality, clock uncertainty or minimum sample requirement.
- Findings must be phrased according to evidence grade: measured, derived, model-estimated, hypothesis, or unverified.
- Never promote correlation or a model alert to a physical-cause claim without independent validation.

**Why this is distinct:** it is the audit/explanation surface for any fusion output, not a cross-source event timeline.

## 10. Fusion computation details

### 10.1 Quality is a vector first

For source (s), maintain interpretable quality dimensions rather than a single trust number:

[
mathbf{q}_s=(q_{fresh}, q_{availability}, q_{clock}, q_{calibration},
q_{integrity}, q_{uncertainty}, q_{sampleSupport})
]

Each component has a defined scale, meaning and provenance. Do not combine them by default. If a specific model needs a scalar weight, the weighting function belongs in the model spec and must be tuned/evaluated against labeled data or explicit engineering constraints.

Availability is not quality: a source can be available but stale, precise but miscalibrated, or internally consistent but wrong. “Permission denied” is an acquisition state, not a low environmental signal.

### 10.2 Robust within-feature screening

For a single feature stream with enough observations, a robust standardized deviation can be defined as:

[
z_{robust}=0.67449rac{x-operatorname{median}(x)}{operatorname{MAD}(x)}
]

where (operatorname{MAD}) is the median absolute deviation. If MAD is zero, sample count is too small, or the process is nonstationary, do not divide blindly; switch to a declared scale floor / quantile approach or emit “not scoreable.” Thresholds must be calibrated to the empirical null distribution and intended false-alarm rate. A detected outlier is a statistical deviation, not an explanation.

### 10.3 Residual diagnostic for a valid state model

For a defined estimator with observation (z), prediction (hat z=h(hat x^-)), and innovation covariance (S):

[
r=z-h(hat x^-),qquad mathrm{NIS}=r^T S^{-1}r
]

The NIS can be compared with the appropriate chi-square reference only if the measurement model, degrees of freedom, covariance assumptions and estimator consistency are reasonable. It is invalid as an arbitrary “fusion consistency score” over unrelated feature vectors.

### 10.4 Model weights and covariance intersection

For two estimates of the same latent state with covariance matrices (P_1,P_2), unknown cross-correlation may motivate covariance intersection:

[
P_{CI}^{-1}=omega P_1^{-1}+(1-omega)P_2^{-1}
]

[
hat{x}_{CI}=P_{CI}left(omega P_1^{-1}hat{x}_1+
(1-omega)P_2^{-1}hat{x}_2ight),quad 0leomegale1
]

The choice of (omega) may optimize a stated criterion such as trace or log-determinant of the resulting covariance. This is only applicable when state coordinates and covariance semantics align; do not apply this formula to RSSI-vs-location or categorical source status.

### 10.5 Change detection must include baseline and thresholds

An EWMA or CUSUM can monitor a feature or residual relative to a defined baseline, but thresholds trade false alarms against detection delay. A later multivariate dependency detector could use conditional-distribution divergence, such as conditional Cauchy–Schwarz divergence, to localize which feature relationships shifted. Before enabling it live, record baseline-selection policy, minimum samples, feature normalization, autocorrelation handling, threshold version, multiple-testing policy, drift policy and target false-alarm metrics.

### 10.6 Missing-data policy

- Do not impute missing Wi-Fi/BLE observations in the first release.
- If a later state estimator predicts through a gap, mark the state as predicted-only, increase covariance appropriately and track time since last update.
- Missingness may explain why a modality did not contribute; it is not negative evidence that the environment is empty.
- Distinguish model abstention, invalid data, absent measurement, source disabled, scan throttling and a valid empty scan result.


## 11. Android Wi-Fi and BLE constraints for this app

The live design must be permission-aware and source-configured just-in-time. The current official Android Wi-Fi guide was retrieved directly and states that Android 10+ scan-completion broadcasts can reflect platform or other-app scans, and `getScanResults()` can return old results when the current scan did not successfully complete. The guide lists the familiar scan throttle limits (foreground app up to four scans in two minutes; background apps collectively one scan in thirty minutes) and was marked last updated **2026-10-23 UTC**. These constraints are materially relevant to a system that needs freshness and provenance.

Official sources:
- Wi-Fi scan lifecycle, result freshness and throttling: https://developer.android.com/develop/connectivity/wifi/wifi-scan
- Wi-Fi permissions and the limits of `NEARBY_WIFI_DEVICES`: https://developer.android.com/develop/connectivity/wifi/wifi-permissions
- Current Bluetooth runtime permissions: https://developer.android.com/guide/topics/connectivity/bluetooth/permissions
- BLE discovery example with bounded scan windows: https://developer.android.com/develop/connectivity/bluetooth/ble/find-ble-devices
- BLE background-work patterns and cautions against periodic scans: https://developer.android.com/develop/connectivity/bluetooth/ble/background
- Excessive background Wi-Fi scan quality / battery guidance: https://developer.android.com/topic/performance/vitals/bg-wifi

### 11.1 Wi-Fi collector requirements

- Register and handle the scan-completion signal, check its success/failure flag, check the return from `startScan()`, and record each status independently.
- Persist `scanRequestId`, request/start/completion times where observed, whether the result can be attributed to this request, actual result timestamps/age, `EXTRA_RESULTS_UPDATED` semantics, scan throttling/failure, location-service state and permission state.
- Because Android 10+ may broadcast completion for scans initiated elsewhere, do not treat every broadcast as “Horizon completed its own scan.”
- If a requested scan fails, previous results may be retained only as an explicitly stale/cached record; do not substitute them as a current measurement.
- Android 13+ `NEARBY_WIFI_DEVICES` is not a blanket replacement for `ACCESS_FINE_LOCATION` for `startScan()`/`getScanResults()` in current official guidance. Re-check the exact manifest/runtime permission matrix during implementation for target SDK and OS versions.
- Request `ACCESS_FINE_LOCATION` only where required by the actual feature and user disclosure. Do not set `neverForLocation` if the product later derives physical location from these fields.
- Do not promise “continuous Wi-Fi sampling”; foreground scans are constrained and background scanning can be much more restricted / battery-costly.

### 11.2 BLE collector requirements

- For target API 31+, declare/request `BLUETOOTH_SCAN` for discovery; request `BLUETOOTH_CONNECT` or `BLUETOOTH_ADVERTISE` only if a user-visible feature actually needs them. Verify compatibility permissions capped at API 30 against the final target SDK.
- Keep the first collector as a foreground, user-started, bounded scan session with a clear start/stop affordance, settings, error state and battery-aware duration.
- Record scan settings, scan start/end, callback timing and failure state. Keep “scan window active” separate from “no advertised result was received.”
- Be explicit if `neverForLocation` is used: Android's documentation warns it is a strong product assertion and may filter some beacon results. It cannot be used as a permission workaround while deriving location.
- Background BLE discovery has supported patterns, but periodic polling is discouraged and background execution/foreground-service rules apply. Do not use permanent hidden scanning as the default.
- RSSI, address, name, service/manufacturer data are individually weak evidence: hardware, antenna orientation, multipath, random addressing and spoofable payloads all affect interpretation.

### 11.3 Consent and privacy defaults

- Opt-in per source, just-in-time permission prompt, visible scan status and an explicit stop control.
- Default exports must redact Wi-Fi SSID/BSSID, BLE addresses/names/raw manufacturer payloads and precise location. Allow narrowly scoped inclusion with a redaction preview when justified.
- Per-session salted pseudonyms can support intra-session deduplication, but are **pseudonymous, not anonymous**; do not support cross-session tracking by default.
- Minimize raw payload fields and retention. Explain local storage, export fields, retention/deletion and sensitive-field settings.
- No people/device identity resolution, fingerprint-based re-identification, covert tracking or causal claims about another system based only on scan traces.

## 12. Datasets and evidence-backed evaluation choices

The literature search found useful public datasets, but none should be treated as a drop-in validation set for every planned Fusion function.

| Dataset / reference | Included modalities / scope | Best use in this project | Limits / cautions |
|---|---|---|---|
| **HYMN** (2026, synchronized multitechnology dataset) — https://doi.org/10.1109/ieeedata.2026.3691044 | GNSS, Wi-Fi, BLE, 5G and UWB; industrial hall with indoor/transition reference points | Validate event-time joining and cross-technology localization methods if available dataset files/license fit | The described collection samples 48 stationary reference points (36 indoor, 12 transition), about 3 minutes each, with no data while the platform transits. It is valuable for synchronized modality comparison, but weak coverage for continuous dynamic-motion behavior and phone-vendor-specific API scan policy |
| **OutFin** — https://arxiv.org/abs/2205.14921 | Wi-Fi, Bluetooth, cellular and phone sensors including magnetometer, accelerometer, gyroscope, barometer and light; four sites, two smartphones, 122 reference points | Useful for feature registry/schema coverage and fingerprinting / cross-modality analysis | Fingerprinting/localization dataset, limited devices/sites; not a truth-labeled RF anomaly or jamming corpus |
| **Indoor localization competition dataset** — https://doi.org/10.1145/3570361.3592507 | Wi-Fi, BLE, IMU and geomagnetic data across 204 buildings in a large competition | Useful for offline algorithm comparison and stress testing multimodal localization | Different collection/task and data access terms; do not infer the benchmark accuracy will transfer to Horizon's acquisition stack |
| **MINS repository and datasets** — https://github.com/rpng/mins ; paper https://arxiv.org/abs/2309.15390 | GNSS/IMU plus other navigation sensors in tightly coupled navigation experiments | Technical reference for asynchronous state estimation, calibration and robust measurement updates | Research estimator with a defined physical navigation model; not a generic heterogeneous-observation anomaly detector |
| **Synthetic/fault-injection corpus (to create for Horizon)** | Existing-source schemas and generated edge cases with known injected failure labels | Required for unit/integration tests of event-time joins, queue drops, stale results and source lifecycle states | Synthetic performance never replaces field testing; clearly label simulator truth and seed/version |

### Dataset gate

Before adopting any external dataset, record: license and allowed derivative use; exact source data fields; timestamp domain and uncertainty; hardware / OS and environment; sample rate/collection protocol; ground-truth provenance; split strategy; known leakage risks; and which Fusion module the dataset actually tests. Split by collection session/device/location where possible—not randomly by adjacent rows—so near-duplicates do not leak across train and test.

### Minimum self-generated fault scenarios

1. Wall-clock jump while monotonic time remains ordered.
2. Source clock offset / jitter / drift; unknown clock mapping.
3. Out-of-order, late and batched callbacks; repeated sequence ID; sequence gaps.
4. Wi-Fi scan request rejected by throttling; completion broadcast from another scan; cached results after failed scan; valid successful empty result.
5. BLE permission revoked, Bluetooth disabled, scan timeout, empty scan, duplicate callbacks and delayed delivery.
6. Unsupported sensor, missing sensor accuracy, inconsistent units, zero variance / MAD and outlier bursts.
7. Sensor reset, service restart, foreground/background transition, battery restriction, Room queue saturation and persistence failure.
8. One modality’s distribution shifts while the others do not; two correlated modalities fail together (to expose false redundancy).
9. Adversarial/incorrect feature values and shuffled timestamps; ensure no strong cause is reported without corroboration.
10. Export truncation, redaction mismatch, duplicate observation, and changed feature/algorithm version during replay.

## 13. Evaluation protocol and release gates

### Gate A — semantic correctness before “accuracy”

- Every source feature has a unit, definition version, timestamp domain, freshness/null policy and source provenance.
- Golden tests prove a valid empty scan differs from absent/disabled/throttled/failed/stale source states.
- Temporal-join tests prove expected outcomes for same-time, just-inside/outside tolerance, unknown uncertainty, interval overlap, cached result and wall-clock jump.
- Derived records preserve raw source rows and reference exact input IDs; exports reproduce row counts and checksums.

### Gate B — algorithm correctness

- Unit tests cover edge conditions, unknown covariance/units, insufficient samples, outliers, NaNs/infinities, zero variance and clock incomparability.
- Property-based tests cover monotonicity invariants and deterministic replay.
- A state-estimation module is tested only on a dataset with compatible state measurements and appropriate ground truth.
- A relationship/change detector is evaluated against synthetic known shifts and then independent field data; thresholds are tuned on training/validation sessions only.

### Gate C — detection quality and calibration

For labeled anomaly/change tasks, preregister event labels and use event-based precision/recall, PR-AUC if class imbalance warrants it, false alarm rate per unit time, detection delay, and per-source/environment strata. Do not report only overall accuracy. For probabilistic estimates, evaluate interval coverage at nominal levels, calibration curves, Brier/log score when applicable, and uncertainty behavior during missing modalities and distribution shift. Conformal coverage statements require its assumptions (e.g. exchangeability) and cannot be claimed automatically under arbitrary drift.

For localization with truth, choose metrics appropriate to the coordinate frame and task (e.g. horizontal error CDF and RMSE, tail error, bias, interval coverage and consistency). Do not compare unlike sensors with incompatible units or label an RSSI anomaly as a location error.

### Gate D — real device performance, only in a safe test session

Measure rather than assume: CPU time per analysis window and per event; p50/p95/p99 latency; memory/PSS; Room write/analysis queue latency; queue depth/drops; export time/size; battery impact over a fixed protocol; and the effect of scan windows on GNSS acquisition continuity. Use serialized Gradle tasks and offline unit tests first. Do not run connected instrumentation or alter/stop an active GNSS session without explicit safe-session authorization. A new scan source must be measured on the target handset and Android version; emulator support is not a substitute for hardware scan tests.

### Gate E — explainability and reproducibility

Each displayed result can be reproduced from the same immutable inputs, definition versions, algorithm configuration and parameters. Changing a time window or excluding a modality must create a new run. Findings carry support and counter-evidence, not just a label. The export must include the input manifest, algorithm and feature-registry versions, time/units/uncertainty semantics, missingness summary, privacy/redaction manifest, row counts and integrity hashes.

## 14. Candidate machine-learning path (after baselines)

ML should add measurable value over deterministic baseline algorithms; it is not a prerequisite for calling the subsystem “Fusion.”

1. **Establish baselines:** robust per-feature statistics, lagged association diagnostics, EWMA/CUSUM, and optional robust PCA residuals where feature dimensions and missingness support them.
2. **Create auditable training data:** build a versioned data manifest with device, OS, collection session/environment and independently labeled known events. Keep sessions/devices/environments isolated across splits.
3. **Benchmark lightweight candidates:** tree/Isolation-Forest-like tabular detectors, linear/PCA state models and lightweight temporal models can be tested offline. Select based on event-level false alarms, delay, missing-modality robustness, calibration, compute and interpretability—not novelty.
4. **Only then investigate learned multimodal gates:** a model can choose or weight modalities conditional on reliability and environment, but it may learn accidental device/site fingerprints. Require modality-ablation, cross-device/environment tests, explanation of input contribution and out-of-distribution behavior.
5. **Version and govern models:** persist model hash, feature schema hash, training-data manifest, calibration data, metrics, intended use, limitations and rollback ID. Model output is an estimate, not a raw observation.
6. **Abstention is an outcome:** when input support, temporal alignment, uncertainty or domain checks fail, return a reason-coded abstention rather than an apparently precise score.

No Hugging Face model or dataset was selected as “the solution”: the connected Hugging Face paper search did not execute successfully in this turn, and the available evidence does not support choosing a pretrained model before defining the task and the labels.


## 15. Roadmap and implementation gate

Follow the repository's existing workflow: **INSPECT → RECONCILE → PLAN → IMPLEMENT → TEST → BUILD → VERIFY → DOCUMENT → NEXT GATE**. This document is not authorization to alter the running app or start collection.

### Phase 0 — Contract and baseline review
- Re-read the current `AGENTS.md`, current data model, DI container, service lifecycle, Room schema/migrations, analysis engine, export schemas and test fixtures from the workspace/branch.
- Map all existing `RawObservation` fields and every source's real timestamp/capability/evidence semantics. Make a gap table instead of introducing duplicate metadata.
- Define typed feature schemas, privacy labels, clock-domain rules and state-machine statuses. No UI change.
- Gate: an agreed contract, source-to-feature map, migration/export impact assessment and tests.

### Phase 1 — Pure JVM temporal/feature core
- Add a deterministic, pure Kotlin core under a new Fusion-specific package (candidate: `analysis/fusion`), isolated from Android framework classes.
- Implement feature definitions, typed feature normalization, interval/point-time association, per-source quality vectors, missingness semantics and versioned association decisions.
- Use synthetic fixtures and property-based tests before integrating collectors. Use `kotlinx-coroutines-test` virtual time for Flow/cancellation behavior where async adapters are tested: https://kotlinlang.org/api/kotlinx.coroutines/kotlinx-coroutines-test/index.html
- Gate: deterministic replay, explicit handling of unknown timestamps/units and no main-thread / acquisition-path blocking.

### Phase 2 — Explainable statistics and relationship diagnostics
- Add robust within-feature summaries, time-lag/descriptive relationship tests and baseline-relative change detection with minimum-sample and no-score states.
- Define correction policy for multiple comparisons and a fixed holdout policy before presenting significant-looking findings.
- Gate: known-shift synthetic tests, false-alarm/detection-delay results, no false conversion of correlation into causation.

### Phase 3 — Wi-Fi adapter
- Implement only after permission disclosure, permission matrix and redaction policy are reviewed.
- Use bounded foreground scan windows initially. Persist request/completion/failure and distinguish fresh from stale cache results.
- Gate: permission revoked, location mode disabled, scan throttled, platform/other-app result broadcast, empty successful scan and cached results are all tested on a safe session/device.

### Phase 4 — BLE adapter
- Implement with the minimal runtime permission set, bounded scan windows and explicit lifecycle/consent behavior.
- Gate: permission and Bluetooth disabled cases; scan callback delays/batching; payload/address redaction; bounded energy and no background-periodic loop by default.

### Phase 5 — Optional state-estimation modules
- Select a narrow physical state (e.g. a well-defined GNSS/IMU state) and provide the compatible measurement model and covariance/calibration contract.
- Compare appropriate filters on public data and an independent field test; do not feed all radio telemetry into one state merely to call it “fusion.”
- Gate: benchmarked uncertainty/consistency and failure-mode handling, documented model assumptions and reproducible metrics.

### Phase 6 — Dedicated Fusion Lab UI
- Build F1–F6 as new Fusion-specific panels on top of the stable domain contract.
- No repurposing of previous two panel proposals; no replacement UI work until its own design is approved and the core is testable.
- Gate: accessibility, source/evidence drill-down, state-label truthfulness, stable large-session performance, privacy-safe defaults and replay-backed displays.

### Phase 7 — Export, field evaluation and learned models
- Add a dedicated Fusion Analysis Bundle format and version compatibility tests.
- Evaluate with synthetic/fault-injection cases, selected external datasets, then held-out device/environment sessions with independent ground truth.
- Only consider learned models after a demonstrated baseline gap and an approved dataset/calibration plan.

## 16. Output artifact and export contract

A versioned Fusion bundle should include:
- `manifest.json`: schema versions, session/window, app/build version, device/API metadata where permitted, privacy/redaction policy and run configuration.
- `observations.ndjson` and optional CSV: selected source observations or stable references to raw observation IDs; do not duplicate sensitive raw values by default.
- `features.csv`: typed feature values, units, event/ingestion time, uncertainty, quality vector, missingness and feature-definition version.
- `associations.csv`: source/feature pairs, join state, lag, overlap/probability if justified, tolerance/parameters and observation IDs.
- `findings.json`: conclusion type, effect estimate, uncertainty/calibration state, support and counter-evidence, missingness, limitations, algorithm version and abstention reason.
- `runs.json`: algorithm registry IDs, versions, model hashes, run timestamps, input predicate/fingerprint, metrics, durations and row counts.
- `integrity.json`: output hashes, row counts, redaction summary, omitted-field list, completeness and validation status.
- Optional human-readable summary HTML/PDF only as a view of the structured bundle, not a substitute for machine-readable results.

Export validation must fail on inconsistent row counts or hashes. A redaction preview should explain that per-session pseudonymous IDs remain pseudonymous. Re-running with a changed model/configuration creates a new run; never mutate an old output without changing its identity.

## 17. Risks, mitigations, and anti-patterns

| Risk | Why it matters | Required mitigation |
|---|---|---|
| False temporal pairing | A “nearby” timestamp can reflect delivery time, not acquisition time | preserve clock domain, interval and uncertainty; explicit join gate and sample audit |
| Stale scan treated as fresh | Wi-Fi APIs can return prior results after failed/current scan | scan epochs, source result timestamp/age, request vs completion status |
| Correlated estimates overcounted | Naïvely combining correlated estimates produces overconfident output | keep relationships separate or use a compatible model with cross-correlation handling |
| Unit/type coercion | High/low values across unrelated units create an arbitrary score | typed feature registry; prohibit incompatible model inputs |
| Overclaiming anomaly causes | Anomalous radio features can have many environmental or API explanations | phrase statistical deviations only; require independently labeled field evidence for causal diagnosis |
| ML overfit / leakage | Adjacent time rows or same-location scans leak into train/test | split by sessions/devices/sites, test out-of-domain, report calibration and drift |
| Missing data hidden by interpolation | Smooth synthetic values look like sensor observations | never overwrite raw data; tag estimates/imputations and increase uncertainty |
| Battery/scan impact | Wi-Fi/BLE scanning can be throttled and drain battery | opt-in bounded windows; measure actual device behavior and battery |
| Privacy leakage | RF IDs, advertising payloads and location can be identifying | minimal collection; redaction-by-default; no cross-session identity tracking |
| Live session disruption | Device instrumentation/permissions can disturb the current GNSS session | pure-JVM tests first; safe test session for device validation; no STOP/force-stop actions |

## 18. Acceptance criteria before implementation approval

Fusion Lab design is ready for detailed implementation planning only when:

1. The existing envelope, schema, source lifecycle and export contracts have been re-audited from the current branch.
2. Every proposed feature has unit, source semantics, timing meaning, freshness/null policy and evidence lineage.
3. Temporal alignment is a first-class service with unknown-clock / uncertain-time outcomes, not a hidden timestamp sort.
4. The initial release uses interpretable analysis and produces no opaque all-purpose trust/environment score.
5. Statistical relationship outputs separate association from causation and include support counts, window/lag, uncertainty and counter-evidence.
6. The physical-state-estimation route only accepts typed compatible measurements and a defined state model.
7. Wi-Fi/BLE permission, consent, freshness, scanning limits, privacy redaction and failure states are documented and testable.
8. The unique Fusion Lab panel list F1–F6 is preserved as its own design; the previous panel proposal remains separate.
9. The test and benchmark plans specify independent data splits, ground-truth requirements, false-alarm criteria, runtime/energy metrics and explicit abstention.
10. The active device session remains untouched while contracts and pure JVM algorithms are implemented/reviewed.

## 19. Open questions to resolve during source-level planning

- Which existing observation payloads have enough stable structure to normalize without losing vendor-specific fields?
- What monotonic source clocks and timestamp precision are actually available for each current adapter?
- Do existing database/export schema versions permit adding derived analysis records without breaking prior-session compatibility?
- What exact GNSS/IMU state, if any, is in scope for an estimator, and what independent ground truth can be obtained?
- Which Wi-Fi scan fields are available and permitted on the target phone / OS build?
- What scan duty cycle is acceptable to the user and battery budget?
- Which external datasets can legally be used, and which are representative of the target handset?
- What user-visible evidence level should be required before a cross-modal relationship becomes a “finding” rather than an exploratory pattern?

These are research/implementation gates, not gaps to paper over with assumptions.

## 20. References and current technical documentation

### Official platform / implementation documentation
- Android Wi-Fi scanning lifecycle, throttling and result-age caveat (last updated 2026-10-23): https://developer.android.com/develop/connectivity/wifi/wifi-scan
- Android Wi-Fi permissions and `NEARBY_WIFI_DEVICES`: https://developer.android.com/develop/connectivity/wifi/wifi-permissions
- Android Bluetooth permissions: https://developer.android.com/guide/topics/connectivity/bluetooth/permissions
- Android BLE discovery: https://developer.android.com/develop/connectivity/bluetooth/ble/find-ble-devices
- Android BLE background behavior: https://developer.android.com/develop/connectivity/bluetooth/ble/background
- Kotlin `kotlinx-coroutines-test` and virtual-time scheduler: https://kotlinlang.org/api/kotlinx.coroutines/kotlinx-coroutines-test/index.html

### Fusion, timing, robustness and anomaly literature
- Brouk, J. D., & DeMars, K. J. (2024). *Kalman Filtering with Uncertain and Asynchronous Measurement Epochs*. NAVIGATION. https://navi.ion.org/content/71/3/navi.652
- Lin, H., & Sun, S. (2016). *Distributed fusion estimator for multi-sensor asynchronous sampling systems with missing measurements*. IET Signal Processing. https://digital-library.theiet.org/doi/full/10.1049/iet-spr.2016.0017
- Guo, T., Wang, M., Zhou, S., & Song, W. (2024). *Distributed asynchronous measurement system fusion estimation based on inverse covariance intersection algorithm*. Scientific Reports, 14, 3979. https://doi.org/10.1038/s41598-024-54761-y
- *Overlapping Covariance Intersection: Fusion with Partial Structural Knowledge of Correlation from Multiple Sources* (2026, revised 2026-10-01). https://arxiv.org/abs/2603.16768
- Lee, W., Geneva, P., Chen, C., & Huang, G. (2023). *MINS: Efficient and Robust Multisensor-aided Inertial Navigation System*. https://arxiv.org/abs/2309.15390
- *Learning Selective Sensor Fusion for States Estimation*. https://arxiv.org/abs/1912.13077
- Wang, W., Shen, Y., Ni, Y., & Wu, W. (2026). *Interpretable Sensor Change Detection via Conditional Cauchy–Schwarz Divergence*. Sensors. https://doi.org/10.3390/s26061791
- Stutts, A. C., Erricolo, D., Ravi, S., Tulabandhula, T., & Trivedi, A. R. (2023). *Mutual Information-calibrated Conformal Feature Fusion for Uncertainty-Aware Multimodal 3D Object Detection at the Edge*. https://arxiv.org/abs/2309.09593
- Darban, Z. Z., et al. *Deep Learning for Time Series Anomaly Detection: A Survey*. ACM Computing Surveys. https://doi.org/10.1145/3691338
- *A Survey of AI-Based Anomaly Detection in IoT and Sensor Networks*. Sensors (2023). https://www.mdpi.com/1424-8220/23/3/1352
- Eichstädt, S., et al. (2021). *Toward Smart Traceability for Digital Sensors and the Industrial Internet of Things*. Sensors. https://pmc.ncbi.nlm.nih.gov/articles/PMC7998976/
- Sibolla, B., Coetzee, S., & Van Zyl, T. (2018). *A Framework for Visual Analytics of Spatio-Temporal Sensor Observations from Data Streams*. Journal of Spatial Information Science. https://www.mdpi.com/2220-9964/7/12/475
- *A Review of Multisensor Data Fusion Solutions in Smart Manufacturing: Systems and Trends* (2022). https://pmc.ncbi.nlm.nih.gov/articles/PMC8914726/

### Dataset / benchmark sources
- HYMN multitechnology dataset descriptor (2026): https://doi.org/10.1109/ieeedata.2026.3691044
- OutFin, multi-device multimodal outdoor localization data (2022): https://arxiv.org/abs/2205.14921
- *The Wisdom of 1,170 Teams: Lessons and Experiences from a Large Indoor Localization Competition* (2023): https://doi.org/10.1145/3570361.3592507

## 21. Final recommendation

Build Fusion Lab as a **typed, event-time-aware, provenance-preserving analysis workbench**. Start with source-specific feature semantics, honest missingness, uncertainty-aware temporal association, robust descriptive statistics, and reproducible cross-source relationship evidence. Add state estimation only for a defined physical model, and learned models only after independent validation proves a baseline gap. Design and implement its F1–F6 panels as a separate system. Preserve the prior panel proposal as a different workstream.

**State at document creation:** research/design proposal only; no production source, permissions, Room schema, live UI, active GNSS session, device state, commit or push has been changed.
