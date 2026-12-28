# SatScope — Satellite Telemetry & Signal Analysis for Android
## Master Product & Engineering Document

| Field | Value |
|---|---|
| Version | 1.0 |
| Date | 2026-12-28 |
| Status | Draft for implementation |
| Platform | Android (minSdk 29), Kotlin + Compose + NDK C++20 |
| Scope | Receive-only telemetry & RF analysis; no transmit, no spacecraft commanding |
| Codename | SatScope (placeholder — rename freely) |

---

## 0. How to use this document

- **§1–§5** — product decisions: what to build, what to skip, where data comes from.
- **§6–§8** — engineering foundation: architecture, budgets, platform traps. Read before coding.
- **§9** — the four flagship feature specs (F-01 … F-04). These are the implementation contracts.
- **§10–§13** — roadmap, tests, risks, legal.
- **Appendix A** — copy-ready AI prompt pack (one prompt per flagship feature).
- **Appendix B** — how to export this file to PDF/DOCX.

Feature ID mapping from the original brainstorm: item 1 → **F-01**, item 2 → **F-02**,
item 3 → **F-03**, item 5 → **F-04**. Item 4 (LLM copilot) is intentionally deferred to backlog (§3.2).

---

## 1. Executive summary

Most mobile satellite apps are either orbit trackers or spectrum viewers. Almost none connect
**RF signal behaviour** to **spacecraft telemetry** on a single time base, and none survive a
15-minute live SDR pass on a phone without thermal throttling or dropped samples.

SatScope's thesis: on modern Android hardware the DSP is cheap — a 4096-point FFT costs tens of
microseconds on an ARM core. The real bottlenecks are **USB throughput, thermal headroom, battery,
and platform background-execution rules**. Therefore the product's differentiation is:

1. **Time-linked dual-pane analysis** (telemetry ↔ waterfall on one cursor).
2. **Offline, explainable anomaly detection** (which channel caused the alert, and why).
3. **A thermal-adaptive DSP governor** (degrades visuals before science data).
4. **A fully autonomous pass pipeline** (predict → point → Doppler → decode → report).

Everything above runs on-device, offline, during a pass. Heavy work (model training, RF
fingerprinting, fleet scheduling, long-term IQ archives) stays on a backend and is optional.

---

## 2. Product scope, users, non-goals

### 2.1 Target user variants
| Variant | Primary need | Default data source |
|---|---|---|
| Amateur / SDR enthusiast | Receive & decode amateur satellites, learn DSP | Scenario B (RTL-SDR OTG) |
| University CubeSat team | Health monitoring of their own spacecraft + ground station passes | Scenario A/B + own telemetry dictionary |
| Analyst / educator | Explore public observations, teach link behaviour | Scenario A (no hardware) |

Pick one primary variant before Sprint 1; it changes defaults, not architecture.

### 2.2 In scope (v1)
Pass prediction & tracking, live spectrum/waterfall, Doppler correction, frame decoding,
telemetry dashboards, offline anomaly alerts with explanations, automated pass reports,
annotations & export, optional radio/rotator control.

### 2.3 Non-goals (v1)
Transmitting or uplinking; commanding a spacecraft; SDLS key management; 5G NTN modem work;
on-device model training; precise RF fingerprinting; multi-satellite fleet optimization;
long-duration raw IQ archiving on device.

---

## 3. Innovation catalog with mobile feasibility

Legend: ✅ fully on-device · ⚠️ hybrid (device inference + server support) · ❌ server/ground-segment only.

### 3.1 AI telemetry health
| Feature | Tier | Notes |
|---|---|---|
| Explainable anomaly detection (XAI) | ✅ | **F-02**. Attribution over channels, not just an alert |
| Subsystem health score | ✅ | Weighted decaying alert aggregate |
| Remaining useful life (RUL) per subsystem | ⚠️ | Train server-side, infer on device; needs fleet history |
| Channel correlation / causality graph | ✅ | Rolling correlation + lag scan; label as correlation, not causation |
| Edge summarization (send events, not raw data) | ✅ | Store decimated baseband + events; snapshot raw IQ only on trigger |
| Public-dataset benchmarking | ⚠️ | Use a public labelled telemetry anomaly dataset for validation (verify current availability/licence) |

### 3.2 AI copilot & natural interface (backlog)
| Feature | Tier | Notes |
|---|---|---|
| Natural-language → query DSL (intent model + grammar) | ✅ | Cheap, offline, deterministic. Preferred first step |
| Full on-device LLM chat over telemetry | ⚠️ | Small int4 model on flagships only; RAM/thermal cost is real |
| RAG over mission docs / runbooks | ⚠️ | Server retrieval + on-device cache of top documents |
| Schema-constrained actions + mandatory human approval | ✅ | Only if commanding is ever added (out of v1 scope) |
| Shadow mode (suggest-only, compare to operator) | ✅ | Required gate before any automation is trusted |
| Auto shift/pass report | ✅ | Delivered inside **F-04** |

### 3.3 Smart RF / DSP
| Feature | Tier | Notes |
|---|---|---|
| Live spectrum + waterfall | ✅ | Core of **F-01** |
| Modulation classification from IQ | ✅ | Small CNN on 1024-sample windows, a few inferences/s |
| Interference / jamming detection + spectrum heatmap | ✅ | Energy/persistence statistics; log events with IQ snapshot |
| Precise RF fingerprinting (anti-spoofing) | ❌ | Needs calibrated, plentiful IQ; phone acts as collector only |
| Automatic Doppler from TLE | ✅ | **F-04** |
| Live link budget (rain/ionosphere, scintillation, ACM hint) | ⚠️ | Simple models on device; space-weather inputs need network/cache |
| Software modem / digital IF over IP | ⚠️ | App is a client of a virtualized ground station, not the modem itself |
| Thermal-adaptive DSP | ✅ | **F-03** — low-competition differentiator |

### 3.4 Digital twin & time machine
| Feature | Tier | Notes |
|---|---|---|
| Live twin (model vs reality divergence alerts) | ⚠️ | Reduced-order thermal/battery/power models only |
| Pass replay + what-if sandbox | ✅ | Replay recorded baseband/telemetry; deterministic re-run |
| Ground-station twin for integration tests | ❌ | Backend/CI concern |
| Virtual flat-sat for operator training | ⚠️ | Replay-based scenarios are feasible on device |

### 3.5 Visualization & UX
| Feature | Tier | Notes |
|---|---|---|
| **Time-linked telemetry + waterfall cursor** | ✅ | **F-01** — strongest UX differentiator |
| 3D globe / AR sky with pass footprint | ✅ | ARCore optional; sensor-fusion fallback |
| Configurable dashboard + multi-sat "war room" | ✅ | v2 |
| Night mode, monospace numerics, haptic/audio alerts | ✅ | Cheap, high perceived quality |

### 3.6 Ops automation & fleet
| Feature | Tier | Notes |
|---|---|---|
| Autonomous single pass | ✅ | **F-04** |
| Multi-station pass scheduling optimization | ❌ | Server; phone shows plan + approves |
| API-driven constellation orchestration | ❌ | Ground segment |
| Semi-autonomous FDIR runbooks | ⚠️ | Read-only recommendations in v1 |
| GSaaS / community network integration | ⚠️ | Fetch observations/metadata over API |

### 3.7 Security & trust
| Feature | Tier | Notes |
|---|---|---|
| Hardware-backed keys (Keystore / StrongBox with fallback) | ✅ | For local secrets & signing |
| Biometric approval gate for sensitive actions | ✅ | BiometricPrompt, Class 3 |
| Immutable audit trail (hash chain, periodic server anchoring) | ✅ | Who/what/when for every export, config change, control command |
| Encrypted local DB | ✅ | SQLCipher or equivalent |
| Post-quantum signatures for exported reports | ✅ | BouncyCastle ML-DSA/ML-KEM; verify version support |
| Zero-trust ground-segment architecture | ❌ | Organizational/backend |
| SDLS to a real spacecraft | ❌ | Ground segment |

### 3.8 Data & standards
| Feature | Tier | Notes |
|---|---|---|
| Import telemetry dictionary from XTCE / JSON schema | ✅ | Avoid hand-defining thousands of channels |
| Kaitai Struct frame parsers | ✅ | Declarative, regenerable |
| High-rate time-series storage + smart downsampling | ✅ | Room for metadata; columnar/binary files for samples |
| API / WebSocket / Webhook export, Grafana-friendly CSV | ✅ | v2 |
| Offline-first + delayed sync | ✅ | Mandatory: passes happen without connectivity |

### 3.9 Market differentiators (v2+)
Crowd-sourced signal-quality map (phone as sensor, backend aggregates); anonymous fleet
benchmarking ("your battery degrades 12% faster than peers"); annual spacecraft health report;
SSA/conjunction alerts. All require a backend and a privacy policy.

---

## 4. Mobile feasibility matrix (summary)

| Capability | Verdict | Key condition |
|---|---|---|
| Waterfall + spectrum | ✅ | NDK FFT + GL texture ring |
| Shared timeline | ✅ | LTTB + single time base |
| SGP4 / passes / Doppler | ✅ | Cached TLE, native math |
| Frame + telemetry decode | ✅ | Native demod, declarative parsers |
| Explainable anomaly detection | ✅ | int8 LiteRT, <500 KB model |
| Modulation classification | ✅ | Small CNN, low duty cycle |
| NL → query DSL | ✅ | Intent model + grammar |
| Full LLM copilot | ⚠️ | Flagship-only or server |
| AR pointing | ✅ | Calibration + gyro fallback |
| Radio / rotator control | ✅ | USB-serial or rigctld/TCP |
| Health score / RUL | ⚠️ | Server training |
| Digital twin | ⚠️ | Reduced-order models |
| Security stack | ✅ | Keystore + biometrics + hash chain |
| RF fingerprinting | ❌ | Server |
| Fleet scheduling | ❌ | Server |
| Long IQ archive | ❌ | ~17 GB/hour raw |
| SDLS / NTN | ❌ | Ground segment / modem |

---

## 5. Signal & data source scenarios

All three sit behind one `SignalSource` interface, so features are source-agnostic.

### Scenario A — No hardware (recommended MVP)
- TLEs from a public catalogue (e.g. Celestrak), transmitter/decoder metadata and observations
  from community networks (e.g. SatNOGS DB/Network), optional public WebSDR audio streams.
- Every analytics/UX feature works; zero USB, zero power problems; fastest path to a demo.

### Scenario B — RTL-SDR over USB OTG (real differentiation)
- `UsbManager` + bulk transfers (`UsbRequest` for async), user permission flow.
- Realistic sustained rate **1.0–2.4 MS/s** on mid-range devices; higher rates risk drops.
- Narrowband spacecraft need far less: decimate to **48–96 kHz** baseband, then demod.
- Power caveat: some phones limit OTG current; simultaneous charging while hosting is
  device-dependent. **Test on the target device in week 1.**

### Scenario C — Networked SDR
- `rtl_tcp` / SpyServer / digital-IF client over Wi-Fi. Removes USB power constraints;
  introduces jitter and bandwidth management. Buffer and timestamp on arrival.

### File replay (development backbone)
Recorded baseband + telemetry replay is a first-class source. It makes every feature
deterministically testable in CI without hardware or sky visibility.

---

## 6. System architecture

### 6.1 Module map
```
:app                 Compose UI, navigation, DI, notifications
:core-time           TimeBase, sample-index ↔ wall-clock mapping
:core-model          Domain models, Room schema, repositories
:source-sdr          UsbSdrSource, TcpSdrSource, FileReplaySource (one interface)
:dsp-native          C++20: ring buffers, decimation, FFT, NCO, demod, frame decode
:orbit               SGP4 wrapper, TLE cache, pass prediction, Doppler
:ml                  LiteRT anomaly + modulation classifiers, attribution engine
:governor            Thermal/battery-aware DSP profile state machine
:capture-service     ForegroundService (connectedDevice), pipeline orchestration
:control             Radio CAT/CI-V, rigctld, rotator (GS-232B), USB-serial
:report              Pass report generation (JSON/Markdown/PNG)
:security            Keystore, biometrics, hash-chain audit, encrypted storage
:backend-client      Optional sync, model download, public data fetch
```

### 6.2 Threading & data flow
```
USB/TCP/File ──► [capture thread, RT priority] ──► DirectByteBuffer ring (lock-free, SPSC)
                                                     │
                        ┌────────────────────────────┼────────────────────────────┐
                        ▼                            ▼                            ▼
              decimate → NCO → demod        FFT → magnitude → rows        snapshot writer
              → frame decode → telemetry    (display ring buffer)         (bounded, on trigger)
                        │                            │
                        ▼                            ▼
                 Room / sample files          GL waterfall renderer        file storage
                        │                            │
                        └──────────► :ml (low-priority dispatcher, backpressure: drop oldest)
                                              │
                                              ▼
                                     alerts + attributions → UI
```
Rules: no allocation, no JNI array copies, no locks held across JNI in the capture path.
ML never blocks capture. UI observes `StateFlow` only; it never touches native buffers directly
except through read-only views.

### 6.3 Data model (Room + files)
| Table | Purpose |
|---|---|
| `satellite` | NORAD ID, name, aliases, family |
| `tle` | Epoch, elements, fetched_at, checksum_ok |
| `transmitter` | Frequency, modulation, bitrate, framing, decoder_id |
| `pass` | AOS/LOS, max elevation, az/el track, ground location |
| `session` | Capture config, source type, achieved rate, drop counters |
| `channel_def` | Telemetry dictionary entry: name, unit, calibration, limits |
| `frame` | Raw bytes, CRC status, decode status, session_id, timestamp |
| `sample_series` | Metadata pointing to binary/columnar sample files |
| `alert` | Score, window, state, model_version, rule_or_model |
| `attribution` | Per-channel contribution for an alert |
| `annotation` | Cursor bookmarks, notes, snapshot references |
| `governor_log` | Level transitions, trigger, achieved rate |
| `audit_log` | Hash-chained entries for sensitive actions |
| `report` | Generated pass reports + export paths |

Binary sample files store decimated complex int16 with a sidecar JSON (rate segments,
start time, channel mapping). Raw IQ snapshots are short and explicitly bounded.

### 6.4 Time base discipline (non-negotiable)
- **Monotonic base:** `SystemClock.elapsedRealtimeNanos()` for sample indexing and durations.
- **UTC base:** epoch millis for orbital math, reports, and UI labels.
- Maintain a **rate-segment table**: every sample-rate change appends
  `(startSampleIndex, startMonotonicNanos, rate)`. Sample→time conversion walks segments.
- Never interpolate telemetry across data gaps; render gaps explicitly.
- Unit-test the mapping across rate changes, restarts, and clock adjustments.

---

## 7. Resource budgets (targets — measure on the actual device)

| Item | Estimate | Implication |
|---|---|---|
| Raw IQ @ 2.4 MS/s, 8-bit I/Q | 4.8 MB/s ≈ **17 GB/h** | Never archive raw; snapshots only |
| Baseband @ 48 kHz complex int16 | 192 kB/s ≈ 690 MB/h | Short sessions only |
| Baseband @ 12 kHz complex int16 | 48 kB/s ≈ **173 MB/h** | Archivable on device |
| FFT 4096 @ ~600 rows/s (native) | order of tens of ms/s of CPU | DSP is not the bottleneck |
| Waterfall texture upload (1024×50 px/s) | negligible | Scroll via offset, don't re-upload |
| Anomaly inference (int8, ≤300k params) | target **<5 ms/window** | 1 Hz duty cycle is free |
| Attribution (occlusion, N channels) | target **<60 ms** | Run only when an alert fires |
| RTL-SDR power draw | ~1.2–1.5 W from phone | Dominates battery cost |
| 12-minute pass, screen on | roughly **5–8% battery** | Verify per device |
| Sustained full-rate capture | throttling risk after ~10–15 min | **F-03** exists for this reason |
| Total heap | **<150 MB** | Pre-allocate per governor level |

---

## 8. Android platform pitfalls & checklist

1. **OTG power & charging:** current limits vary; simultaneous charge+host is not universal.
   Validate on target hardware before committing to Scenario B. Higher-draw SDRs may need a
   powered hub.
2. **Foreground service typing:** modern Android requires a declared
   `foregroundServiceType`; use `connectedDevice` for SDR capture. Do **not** classify capture
   as `dataSync` (daily time caps). Re-check the current platform policy for the target SDK.
3. **Exact alarms & Doze:** requesting exact-alarm permission may be denied; always implement a
   documented fallback (inexact alarm + persistent "armed" notification). Re-arm after reboot.
4. **Thermal APIs:** `PowerManager` thermal status listener and headroom query; handle devices
   where headroom is unsupported (fall back to status + achieved-rate/drop heuristics).
5. **ML delegates:** prefer LiteRT delegates (XNNPACK/GPU) or vendor NPU SDKs; avoid relying on
   deprecated NNAPI paths.
6. **Storage:** use scoped storage/SAF for large recordings; enforce a retention policy and a
   visible storage meter; never write unbounded IQ.
7. **USB permission UX:** persist permission per device, handle detach/reattach mid-pass,
   and surface a clear recovery path.
8. **Magnetometer near metal/antennas:** calibration prompts + gyro-only degraded AR mode.
9. **Hot path language choice:** DSP in C++ with NEON; Kotlin only for orchestration/UI.
10. **Config changes & process death:** persist viewport, cursor, session state; restore exactly.
11. **Receive-only legality:** amateur/weather reception is generally permitted, but decoding
    third-party commercial or encrypted links may be unlawful. Show a jurisdiction notice;
    ship no transmit capability.
12. **Uncertain APIs:** if an API's existence/signature is unclear, verify against current
    official docs — do not invent it.

---

## 9. Flagship feature specifications

### F-01 — Time-Linked Dual-Pane Inspector
**Goal:** one time cursor synchronizing telemetry charts and the RF waterfall/spectrum.

**Functional requirements**
1. Single source of truth: `TimeViewport(startEpochMillis, endEpochMillis)` + cursor timestamp
   as `StateFlow`; scrubbing either pane moves both.
2. Top pane: selectable multi-channel lines, dual Y axes, unit labels, LTTB downsampling to
   ≤2000 points per visible channel per pane width.
3. Bottom pane: OpenGL ES 3.0 waterfall as a **texture ring** — upload only new FFT rows and
   scroll by texture offset. 1024 bins/row, up to 50 rows/s, ≥10 minutes retained.
4. Gestures: anchored pinch zoom, fling pan, long-press cursor, double-tap reset, "follow live"
   that disengages on user interaction.
5. Cursor readout: timestamp, interpolated value per visible channel, nearest FFT row's peak
   frequency and power in dBFS.
6. Annotations: tap-to-bookmark persisted in Room; optional 10-second baseband snapshot around
   the cursor for later replay.
7. Export: current viewport as PNG and CSV (timestamp, channel, value, unit).

**Constraints:** one time base (§6.4); native ring buffer surfaced as read-only `ByteBuffer`;
zero per-frame allocation; explicit gap rendering.

**Performance budget:** 60 fps with 8 channels + live waterfall; <150 MB heap; no allocations
per rendered frame (prove with Perfetto/allocation tracking).

**Acceptance criteria**
- Scrubbing 30 minutes stays responsive; panes never desync by more than one frame.
- Zoom from full-pass to a 2-second window preserves the exact cursor timestamp.
- Rotation/process death preserves viewport, cursor, annotations.

**Deliverables:** `TimeViewport`, LTTB + tests, `WaterfallRenderer`, `TelemetryPane`,
repository + Room schema, replay-based sync test, perf notes.

---

### F-02 — Offline Explainable Anomaly Detection
**Goal:** on-device multivariate anomaly detection that names the responsible channels.

**Functional requirements**
1. LiteRT int8 model (1D-CNN or TCN, 50k–300k params, **<500 KB**) over a sliding window of N
   normalized channels. Explicit I/O contract: shape, dtype, scale/zero-point, per-channel
   normalization stats from JSON.
2. Output: score 0..1 + per-channel attribution via **occlusion** (replace channel with its
   median, measure score delta) or integrated gradients. Choose one, justify, cache results.
3. Explanation UI, e.g.: *"Anomaly 0.87 — 73% driven by VBAT_BUS drop over the last 40 s;
   18% by TX_TEMP rise."* Ranked contribution bars, window highlighted in F-01, detail sheet.
4. Robust alerting: median/MAD baselines, enter/exit hysteresis, minimum duration, per-channel
   cooldown — a single spike must not spam the operator.
5. Subsystem health score 0..100 from weighted, decaying recent alerts.
6. Fallback: missing/failed model → deterministic rule engine (limits + rate-of-change),
   clearly labelled "rule-based, model unavailable".
7. Persist alerts, scores, attributions, model version; expose `Flow` to UI.
8. Hot-swap `.tflite` + stats JSON from app storage without restarting capture.

**Constraints:** XNNPACK, 2–4 threads; dedicated low-priority dispatcher with backpressure
(drop oldest window, never block capture); **no on-device training**. Ship a separate Python
script that trains on a public labelled telemetry dataset and exports int8 LiteRT + stats JSON
matching the exact contract.

**Performance budget:** <5 ms inference, <60 ms explanation on mid-range; <3% sustained CPU at
1 window/s; no measurable battery impact over a 15-minute pass.

**Acceptance criteria**
- Injected synthetic anomalies (step, ramp, stuck-at, spike, correlated drift) detected with the
  correct channel ranked first in **≥90%** of test cases.
- Deterministic: identical window → identical score and attribution ordering.
- Airplane mode: full pipeline works end to end.

**Deliverables:** `AnomalyDetector` interface + LiteRT implementation, attribution engine, alert
state machine + tests, Room entities, Compose alert/explanation UI, Python export script,
synthetic fixtures, perf notes.

---

### F-03 — Thermal-Adaptive DSP Governor
**Goal:** keep a 15+ minute pass stable — no throttling collapse, no lost science data.

**Inputs:** thermal status + headroom forecast, battery level/charging state, USB/TCP drop
counters, achieved vs requested sample rate, native p95 block time.

**Output:** one immutable `DspProfile` applied atomically. Degradation ladder (defaults):

| Level | Raw rate | FFT / rows per s | UI fps | ML duty |
|---|---|---|---|---|
| L0 Nominal | 2.4 MS/s | 4096 @ 50 | 60 | 1 Hz |
| L1 Warm | 2.4 MS/s | 2048 @ 30 | 60 | 1 Hz |
| L2 Hot | 1.8 MS/s | 2048 @ 20 | 30 | 0.5 Hz |
| L3 Throttling | 1.2 MS/s | 1024 @ 10 | 30 | 0.2 Hz |
| L4 Critical | 0.96 MS/s | 1024 @ 5 | 15 | paused (record only) |

**Priority rule (critical):** the narrowband science chain (decimation → demod → frame decode →
storage) stays continuous at every level. Degrade spectrum/waterfall rendering and ML duty
cycle **first**; reduce raw rate only when unavoidable, and always keep the tuned channel inside
the retained bandwidth. Assert this in tests.

**Stability:** hysteresis + minimum dwell (≈20 s) + asymmetric transitions (downgrade fast,
upgrade slowly); debounce thermal spikes; no oscillation.

**Transparency:** UI chip with level + reason ("L2 — thermal headroom 0.7"); persisted decision
log (timestamp, trigger, from→to, achieved rate).

**User modes:** Auto (default), Performance (cap at L1 with risk warning), Eco (start at L2),
Lock (fixed profile for reproducible measurements).

**Constraints:** pure Kotlin state machine with injectable `ThermalSource` and `Clock` (unit
testable without hardware); pre-built buffers per level so applying a profile allocates nothing
in the capture path; glitch-free rate changes (reconfigure decimation + NCO, keep demod phase/
frequency continuity, update rate-segment table); documented fallback where headroom is absent.

**Acceptance criteria**
- Simulated thermal ramp NOMINAL→CRITICAL→back yields a monotonic, non-oscillating sequence with
  correct dwell times.
- Replay test: **zero lost telemetry frames** and unbroken demod across all transitions.
- Live 15-minute pass on mid-range hardware: report drop rate, p95 block time, battery delta.

**Deliverables:** `DspProfile` + ladder, governor state machine + tests, real/fake `ThermalSource`,
pipeline reconfiguration hooks, UI chip, decision log, measurement procedure (Perfetto /
`dumpsys thermalservice`).

---

### F-04 — Autonomous Pass Pipeline
**Goal:** predict → schedule → point → Doppler-correct → capture → decode → report, offline.

**Functional requirements**
1. **Orbit:** SGP4 with cached TLEs, checksum validation, staleness warning. Predict next 24 h of
   passes for a ground location with elevation mask and minimum duration; output AOS/LOS, max
   elevation, az/el track.
2. **Scheduling:** arm next pass with an exact alarm; handle permission denial with a documented
   fallback; survive Doze, app kill, and reboot (re-arm on boot). Start the capture
   ForegroundService a configurable lead time before AOS.
3. **Doppler:** range-rate from SGP4 state vectors, `Δf = −f₀ · v_range / c`, updated 1–10 Hz.
   Two backends behind one interface: (a) SDR software NCO offset (phase-continuous),
   (b) radio CAT/CI-V, Hamlib `rigctld` over TCP, or USB serial. Log commanded vs applied
   frequency and residual error.
4. **Pointing:** live az/el compass + AR sky overlay (ARCore optional, sensor-fusion fallback),
   magnetometer calibration prompts, gyro-only degraded mode.
5. **Capture & decode:** record decimated complex int16 baseband + raw frames; AX.25 with CRC
   check; AFSK 1200 and BPSK 9600 demodulators; telemetry parsed via declarative definitions
   (Kaitai Struct or JSON schema with calibration curves). Unknown frames are **stored and
   flagged**, never discarded.
6. **Report:** auto summary — pass geometry, link-budget estimate, SNR/Eb-N0 trend, frame count
   and CRC error rate, key decoded channels with min/max/trend, F-02 anomalies if available.
   Export JSON + Markdown + shareable PNG; save to app storage; offer share intent.
7. **Notifications:** pre-pass reminder, ongoing "pass live", post-pass summary deep-linking into
   F-01 at AOS.

**Constraints:** no network needed during a pass (TLE + transmitter/decoder definitions cached
beforehand); Doppler and demod in native code; scheduler never busy-waits; one monotonic base for
samples, one UTC base for orbit math (§6.4); every backend (SDR/radio/rotator) optional and
mockable.

**Acceptance criteria**
- SGP4 matches published reference vectors within stated tolerance.
- Doppler curve for a known LEO pass matches an independent reference within a few hundred Hz at
  145 MHz; corrected signal stays inside decoder lock range in replay.
- Replay a recorded pass with no operator input: frames decoded, report generated, timeline
  populated.
- Airplane mode + reboot before AOS: pass still runs and produces a report.

**Deliverables:** orbit/pass predictor + tests, alarm scheduler with permission handling,
`DopplerController` + backends, pointing UI, demod/decode chain + schema loader, `ReportGenerator`,
notification/deep-link wiring, replay fixtures, perf notes.

**Out of scope:** transmitting, commanding, encryption/key management.

---

## 10. Delivery roadmap & exit criteria

| Phase | Duration | Deliverables | Exit criteria |
|---|---|---|---|
| **0 — Foundation** | 1–2 wk | Module skeleton, TimeBase, `SignalSource` + FileReplay, Room schema, CI | Replay source drives a stub pipeline in CI |
| **1 — Scenario A MVP** | 2–3 wk | TLE/SGP4, pass list, AR pointing, F-01 with public data | 30-min scrub at 60 fps; correct pass geometry |
| **2 — Governor** | 1–2 wk | F-03 + measurement harness | Non-oscillating ladder; zero frame loss in replay |
| **3 — Live RF** | 3–4 wk | RTL-SDR OTG source, waterfall, F-04 Doppler + decode | 15-min live pass, drop rate <0.1%, frames decoded |
| **4 — Intelligence** | 3–4 wk | F-02 + Python export script + alert UX | ≥90% top-1 attribution on synthetic suite; offline |
| **5 — Autonomy & polish** | 2–3 wk | F-04 scheduling/reports/notifications, radio control | Reboot + airplane-mode pass succeeds unattended |
| **6 — Optional backend** | later | Model delivery, IQ archive, crowd map, benchmarking | Privacy policy + sync conflict strategy signed off |

Recommended build order for the flagship features: **F-03 → F-01 → F-04 → F-02**.
Rationale: stabilize the pipeline, then make it visible, then automate it, then make it smart.

---

## 11. Test strategy & KPIs

### 11.1 Test layers
- **Unit:** LTTB, time-base mapping across rate segments, SGP4 vs reference vectors, governor
  state machine (fake thermal source + fake clock), alert hysteresis/cooldown.
- **Native:** FFT correctness vs reference, decimation filter response, NCO phase continuity,
  demod BER on synthetic noisy signals, ring-buffer overflow behaviour.
- **Replay/integration:** golden recorded passes → expected frame counts, decoded values,
  report contents; determinism across runs.
- **Fault injection:** USB detach mid-pass, permission revoked, model file corrupted, disk full,
  thermal ramp to CRITICAL, process death, reboot before AOS.
- **Device matrix:** at least one mid-range and one flagship; record achieved rate, drop rate,
  thermal level timeline, battery delta.
- **ML validation:** synthetic anomaly suite + a public labelled dataset; report precision,
  recall, false alerts/hour, top-1 attribution accuracy.

### 11.2 KPIs (v1 targets)
| KPI | Target |
|---|---|
| Sample drop rate, 15-min pass | <0.1% |
| Telemetry frames lost across governor transitions | 0 |
| p95 native block time | <25% of block period |
| UI frame rate while live | ≥60 fps (level-dependent floor per F-03) |
| Anomaly top-1 attribution accuracy (synthetic) | ≥90% |
| False alerts | <1 per hour of nominal replay |
| Unattended pass success (replay + live) | ≥95% |
| Battery per 12-min pass | ≤8% (device-reported) |
| Max thermal level during 15-min pass | ≤L2 on mid-range |
| Cold start to live waterfall | <3 s |

---

## 12. Risk register

| Risk | Impact | Mitigation |
|---|---|---|
| OTG power/charge incompatibility on target phone | Blocks Scenario B | Week-1 hardware spike; Scenario A/C fallbacks |
| Sustained capture throttling | Data loss mid-pass | F-03 governor + measurement harness |
| Platform background/alarm policy changes | Passes don't start | Abstract scheduler; permission-denied fallback; re-check policy per target SDK |
| Model false positives erode trust | Users ignore alerts | Hysteresis, cooldown, explanations, shadow mode first |
| Model drift across spacecraft families | Wrong alerts | Per-family models + normalization stats; rule-engine fallback |
| TLE staleness | Bad pointing/Doppler | Age warnings, cached fallback, visible error estimate |
| Unbounded recording growth | Storage exhaustion | Retention policy, decimated baseband, storage meter |
| Magnetometer distortion near antennas | Bad AR pointing | Calibration flow + gyro-only mode |
| Legal exposure from decoding protected links | Compliance | Receive-only, jurisdiction notice, no transmit, no decryption |
| Scope creep into ground-segment features | Never ships | Enforce §2.3 non-goals |

---

## 13. Security & legal notes

- **Local secrets:** Android Keystore, StrongBox-backed when available with documented fallback.
- **Sensitive actions:** BiometricPrompt (Class 3) gate for radio control, exports of sensitive
  telemetry, and configuration changes.
- **Audit:** append-only hash-chained `audit_log`; optionally anchor the chain head to a backend.
- **At rest:** encrypted DB for telemetry/metadata; recordings access-controlled via app storage.
- **Export integrity:** sign reports (classical or post-quantum via BouncyCastle; verify version).
- **Receive-only:** no transmit path in the codebase. Decoding third-party commercial or
  encrypted services may be unlawful in some jurisdictions — display a notice and document the
  intended use (amateur, educational, own-spacecraft).
- **Privacy (if backend enabled):** location is sensitive (ground station position); make crowd
  features opt-in, aggregate/coarsen location, publish a clear policy.

---

## 14. References & tooling (verify current versions before use)

| Area | Reference |
|---|---|
| Orbit propagation | SGP4/SDP4 (Vallado et al.), published test vectors |
| TLE catalogue | Celestrak |
| Community satellite data | SatNOGS DB / SatNOGS Network; gr-satellites decoders |
| Framing & telemetry standards | CCSDS TM sync/channel coding; CCSDS XTCE (dictionary exchange) |
| Link security (context only) | CCSDS Space Data Link Security (SDLS) |
| Frame parsing | Kaitai Struct |
| SDR | librtl-sdr; rtl_tcp / SpyServer protocols |
| DSP | KissFFT, Ne10 (NEON) |
| On-device ML | LiteRT (TensorFlow Lite), XNNPACK delegate |
| Radio/rotator control | Hamlib `rigctld`; GS-232B; usb-serial-for-android |
| Android thermal/power | `PowerManager` thermal status & headroom APIs |
| Profiling | Perfetto, Android Studio profiler, `dumpsys thermalservice` |
| Crypto | Android Keystore, BouncyCastle (PQC), SQLCipher |
| ML validation data | Public labelled spacecraft telemetry anomaly datasets (check licence/availability) |

---

## Appendix A — AI prompt pack

Paste **A.0 Shared Context** first, then the prompt for the feature you are implementing.
Recommended order: A.3 (F-03) → A.1 (F-01) → A.4 (F-04) → A.2 (F-02).
For repo-aware tools, add: *"Do not modify existing files unless strictly required; list any
file you change and why."*

### A.0 Shared Context
```text
PROJECT CONTEXT
You are a senior Android + DSP engineer. Build production-quality code for an Android app
for satellite telemetry and RF signal analysis.

Stack: Kotlin, Jetpack Compose, Coroutines/Flow, Room, minSdk 29, targetSdk latest stable.
Native DSP in C++20 via NDK + CMake, NEON intrinsics, KissFFT (or Ne10). ML via LiteRT
(TensorFlow Lite) int8 with XNNPACK. Charts via Compose Canvas; waterfall via OpenGL ES 3.0.
Signal sources behind one interface: (a) RTL-SDR over USB OTG (UsbManager, bulk transfers),
(b) rtl_tcp / SpyServer over TCP, (c) file replay of recorded baseband for offline development.

Hard constraints:
- Zero allocation and zero JNI array copies in the RF hot path; use DirectByteBuffer ring
  buffers and pre-allocated pools.
- All DSP and ML inference off the main thread; UI must hold 60 fps.
- Offline-first: every feature must work with no network during a pass.
- Long-running capture runs in a ForegroundService with foregroundServiceType="connectedDevice".
- Degrade visualization quality before degrading science data (never break demod continuity).
- One time base: elapsedRealtimeNanos for sample indexing, epoch millis (UTC) for orbit/UI,
  with a rate-segment table mapping sample index to wall clock.

Output rules:
- Give a file tree, then complete compilable files (no TODOs, no pseudocode, no placeholders).
- Include Gradle/CMake snippets, unit tests, and at least one instrumented or replay-based test.
- Include a short perf note: expected CPU, memory, and allocation behaviour.
- If you are unsure whether an Android API exists or its exact signature, say so explicitly
  and propose a verified alternative instead of inventing an API.
- Ask at most 3 clarifying questions, only if a requirement is genuinely blocking.
```

### A.1 Prompt — F-01 Time-Linked Dual-Pane Inspector
```text
TASK: Implement a "Time-Linked Dual-Pane Inspector": one shared time cursor synchronizing
a telemetry chart pane and an RF waterfall/spectrum pane.

Functional requirements
1. Single source of truth: TimeViewport(startEpochMillis, endEpochMillis) + cursor timestamp,
   exposed as StateFlow. Both panes observe it; scrubbing either pane moves both.
2. Top pane: multi-channel telemetry lines (selectable channels, dual Y axes, unit labels),
   downsampled with LTTB to <= 2000 points per visible channel per pane width.
3. Bottom pane: rolling waterfall as an OpenGL ES 3.0 texture ring: upload only new FFT rows
   and scroll via texture offset, never re-upload the full image. 1024 bins/row, up to
   50 rows/s, >= 10 minutes of history retained.
4. Gestures: pinch zoom anchored at focal point, fling pan, long-press to place cursor,
   double-tap reset, optional "follow live" that disengages on user interaction.
5. Cursor readout: timestamp, interpolated value per visible channel, nearest FFT row's peak
   frequency and power in dBFS.
6. Bookmarks: tap to annotate; optionally capture a 10-second baseband snapshot around the
   cursor for later replay. Persist annotations in Room.
7. Export current viewport as PNG and CSV (timestamp, channel, value, unit).

Technical constraints
- Timestamps from one monotonic-aligned clock; provide the sample-index-to-wall-clock utility
  and prove correctness across sample-rate changes.
- Telemetry in Room; FFT rows in a native ring buffer exposed as a read-only ByteBuffer view.
  No per-frame object allocation.
- Handle gaps and out-of-order data explicitly: render gaps, never interpolate across them.

Performance budget
60 fps while live-scrolling with 8 channels + waterfall; < 150 MB heap; zero allocations per
rendered frame (verify with allocation tracking or Perfetto instructions).

Acceptance criteria
- Scrubbing 30 minutes stays responsive; cursor and panes never desync by > 1 frame.
- Zooming from full-pass view to a 2-second window preserves the exact cursor timestamp.
- Rotation or backgrounding preserves viewport, cursor, and annotations.

Deliverables: TimeViewport model, LTTB + tests, WaterfallRenderer (GL), TelemetryPane (Compose),
repository + Room schema, replay-based sync test, perf notes.
```

### A.2 Prompt — F-02 Offline Explainable Anomaly Detection
```text
TASK: Implement fully offline multivariate telemetry anomaly detection WITH per-channel
explanations, running on-device.

Functional requirements
1. Inference: LiteRT int8 model (1D-CNN or TCN, 50k-300k params, < 500 KB) over a sliding
   window of N normalized channels. Define an explicit I/O contract (input shape, dtype,
   scale/zero-point, per-channel normalization stats loaded from JSON).
2. Output: anomaly score 0..1 + per-channel attribution. Compute attributions on-device with
   occlusion (mask each channel with its median, measure score delta) or integrated gradients;
   pick one, justify the choice, cache results.
3. Explanation UI: an alert card reading like
   "Anomaly 0.87 - 73% driven by VBAT_BUS drop over the last 40 s; 18% by TX_TEMP rise."
   Show ranked contribution bars, highlight the window in the shared timeline (F-01),
   and a "why this fired" detail sheet.
4. Robust alerting: per-channel median/MAD baselines, hysteresis (enter/exit thresholds),
   minimum duration, per-channel cooldown so one spike cannot spam the operator.
5. Health score 0..100 per subsystem from weighted recent alerts with decay.
6. Fallback: if the model is missing or fails to load, run a deterministic rule engine
   (limits + rate-of-change) and label results "rule-based, model unavailable".
7. Persist alerts, scores, attributions, model version in Room; expose a Flow for UI.
8. Hot-swap a new .tflite + stats JSON from app storage without restarting capture.

Technical constraints
- XNNPACK delegate, 2-4 threads; never infer on the main thread or inside the RF capture
  thread. Dedicated low-priority dispatcher with backpressure (drop oldest window).
- No training on device. Ship a separate Python script that trains on a public labelled
  telemetry dataset and exports int8 LiteRT + normalization JSON matching the exact contract.

Performance budget
< 5 ms per window inference, < 60 ms per explanation on a mid-range device; < 3% sustained CPU
at 1 window/second; no measurable battery impact during a 15-minute pass.

Acceptance criteria
- Synthetic anomalies (step, ramp, stuck-at, spike, correlated drift) are detected with the
  correct channel ranked first in >= 90% of test cases.
- Deterministic: same window yields identical score and attribution ordering.
- Airplane mode: full pipeline works end to end.

Deliverables: AnomalyDetector interface + LiteRtAnomalyDetector, attribution engine, alert state
machine + tests, Room entities, Compose alert/explanation UI, Python export script, synthetic
fixtures, perf notes.
```

### A.3 Prompt — F-03 Thermal-Adaptive DSP Governor
```text
TASK: Implement a "Thermal-Adaptive DSP Governor" that keeps a 15+ minute SDR pass stable
without thermal throttling, frame drops, or battery collapse.

Functional requirements
1. Inputs: PowerManager thermal status listener + getThermalHeadroom(forecastSeconds), battery
   level and charging state, USB/TCP drop counters, achieved vs requested sample rate, and
   native DSP timing (p95 per block).
2. Output: one immutable DspProfile applied atomically to the whole pipeline. Ladder:
     L0 Nominal    : 2.4 MS/s, FFT 4096 @ 50 rows/s, UI 60 fps, ML 1 Hz
     L1 Warm       : 2.4 MS/s, FFT 2048 @ 30 rows/s, UI 60 fps, ML 1 Hz
     L2 Hot        : 1.8 MS/s, FFT 2048 @ 20 rows/s, UI 30 fps, ML 0.5 Hz
     L3 Throttling : 1.2 MS/s, FFT 1024 @ 10 rows/s, UI 30 fps, ML 0.2 Hz
     L4 Critical   : 0.96 MS/s, FFT 1024 @ 5 rows/s, UI 15 fps, ML paused, recording only
3. Priority rule (critical): the narrowband science chain (decimation -> demod -> frame decode
   -> telemetry storage) must stay continuous at every level. Degrade spectrum/waterfall
   rendering and ML duty cycle FIRST; reduce raw capture rate only when unavoidable, always
   keeping the tuned channel inside the retained bandwidth. Assert this in tests.
4. Stability: hysteresis + minimum dwell per level (~20 s) + asymmetric transitions (downgrade
   fast, upgrade slowly) so the profile never oscillates. Debounce thermal spikes.
5. Transparency: UI chip showing level and reason ("L2 - thermal headroom 0.7") plus a
   persisted decision log (timestamp, trigger, from/to level, achieved sample rate).
6. User modes: Auto (default), Performance (cap at L1, warn on risk), Eco (start at L2),
   Lock (fixed profile for reproducible measurements).
7. Sample-rate changes must be glitch-free: reconfigure decimation and NCO, keep demod
   phase/frequency continuity, and update the sample-index-to-time mapping correctly.

Technical constraints
- Governor is a pure Kotlin state machine with injectable ThermalSource and Clock, unit-testable
  without hardware; the real implementation wraps PowerManager.
- Applying a profile must not allocate in the capture path: pre-build all buffers per level.
- Handle API-level differences and devices without thermal headroom support via a documented
  fallback (thermal status only, or achieved-rate/drop-rate heuristics).

Acceptance criteria
- Simulated thermal ramp NOMINAL->CRITICAL and back yields a monotonic, non-oscillating level
  sequence with correct dwell times.
- Replay test: zero lost telemetry frames and unbroken demod across all level transitions.
- 15-minute live pass on a mid-range device: report drop rate, p95 block time, battery delta.

Deliverables: DspProfile + ladder table, governor state machine + unit tests, ThermalSource
abstraction (real + fake), pipeline reconfiguration hooks, UI chip, decision log, perf report
template, and a written measurement procedure (Perfetto / dumpsys thermalservice).
```

### A.4 Prompt — F-04 Autonomous Pass Pipeline
```text
TASK: Implement an end-to-end automated satellite pass: predict -> schedule -> point ->
Doppler-correct -> capture -> decode -> report, all offline.

Functional requirements
1. Orbit engine: SGP4 (native or well-tested port) with cached TLEs, staleness warning, checksum
   validation. Predict passes for a ground location over the next 24 h with configurable
   elevation mask and minimum duration; output AOS/LOS, max elevation, az/el track.
2. Scheduling: arm the next pass with an exact alarm; handle exact-alarm permission gracefully
   (request; fall back to inexact + persistent "armed" notification if denied). Survive Doze,
   reboot (re-arm on BOOT_COMPLETED), and app kill. Start a ForegroundService
   (connectedDevice) a configurable lead time before AOS.
3. Doppler: range-rate from SGP4 state vectors; delta_f = -f0 * v_range / c; update at 1-10 Hz.
   Two backends behind one interface:
     (a) SDR: software NCO/frequency offset in the native chain (phase-continuous updates),
     (b) Radio: CAT/CI-V or Hamlib rigctld over TCP, or USB serial (FTDI/CP210x/CH34x).
   Log commanded vs applied frequency and residual error.
4. Pointing: live az/el compass + AR sky overlay (ARCore optional, sensor-fusion fallback),
   magnetometer calibration prompts, gyro-only degraded mode near metal structures.
5. Capture & decode: record decimated complex baseband (int16) + raw frames; decode AX.25
   (CRC check), AFSK 1200 and BPSK 9600 demodulators, then parse telemetry via a declarative
   frame definition (Kaitai Struct or JSON schema with calibration curves). Unknown frames are
   stored and flagged, never discarded.
6. Post-pass report: pass geometry, link-budget estimate, SNR/Eb-N0 trend, frame count and CRC
   error rate, decoded key channels with min/max/trend, anomalies from F-02 if available.
   Export JSON + Markdown + shareable PNG; save to app storage; offer a share intent.
7. Notifications: pre-pass reminder, ongoing "pass live", post-pass summary deep-linking into
   the F-01 timeline at AOS.

Technical constraints
- No network required during a pass (TLE + transmitter/decoder definitions cached beforehand).
- Doppler updates and demod in native code; scheduler must never busy-wait.
- One monotonic time base for sample indexing, one UTC base for orbital math; document and test
  the conversion.
- Every backend (SDR, radio, rotator) optional and independently mockable.

Acceptance criteria
- SGP4 output matches published reference test vectors within stated tolerance.
- Doppler curve for a known LEO pass matches an independent reference within a few hundred Hz
  at 145 MHz; corrected signal stays inside decoder lock range in replay tests.
- Replay a recorded pass end to end with no operator input: frames decoded, report generated,
  timeline populated.
- Airplane mode + device reboot before AOS: pass still runs and produces a report.

Deliverables: orbit/pass predictor + tests, alarm scheduler with permission handling,
DopplerController + backends, pointing UI, demod/decode chain + schema loader, ReportGenerator,
notification/deep-link wiring, replay fixtures, perf notes.

Out of scope: transmitting, commanding the spacecraft, encryption/key management.
```

---

## Appendix B — Save & export

1. Save this document as `SatScope_Master_Spec_v1.0.md` (UTF-8).
2. Optional: split Appendix A into `prompts/` files, one per feature, for tool ingestion.
3. Export with Pandoc:
```bash
# PDF (requires a LaTeX engine; use xelatex for non-ASCII)
pandoc SatScope_Master_Spec_v1.0.md -o SatScope_Master_Spec_v1.0.pdf \
  --pdf-engine=xelatex --toc --number-sections -V geometry:margin=2.2cm

# DOCX for review/comments
pandoc SatScope_Master_Spec_v1.0.md -o SatScope_Master_Spec_v1.0.docx --toc

# Standalone HTML
pandoc SatScope_Master_Spec_v1.0.md -o SatScope_Master_Spec_v1.0.html \
  --standalone --toc --metadata title="SatScope Master Spec v1.0"
```
4. Keep the spec in the repo under `docs/` and version it with the code; update §9 acceptance
   criteria whenever a KPI in §11 changes.

---

## Appendix C — Glossary

| Term | Meaning |
|---|---|
| AOS / LOS | Acquisition / Loss of Signal (pass start/end) |
| TLE | Two-Line Element set (orbital elements) |
| SGP4 | Standard propagator used with TLEs |
| IQ | In-phase / Quadrature raw samples |
| NCO | Numerically Controlled Oscillator (frequency shift) |
| LTTB | Largest-Triangle-Three-Buckets downsampling |
| MS/s | Mega-samples per second |
| AX.25 | Amateur packet-radio link protocol |
| AFSK / BPSK | Audio FSK / Binary PSK modulations |
| Eb/N0 | Energy per bit to noise density ratio |
| XAI | Explainable AI (attribution of a model decision) |
| MAD | Median Absolute Deviation (robust dispersion) |
| LiteRT | TensorFlow Lite runtime for on-device inference |
| FDIR | Fault Detection, Isolation and Recovery |
| SDLS | CCSDS Space Data Link Security |
| XTCE | XML Telemetric and Command Exchange (dictionary format) |
| GSaaS | Ground Station as a Service |
| Doze | Android power-saving mode restricting background work |

---

**End of document — v1.0**
