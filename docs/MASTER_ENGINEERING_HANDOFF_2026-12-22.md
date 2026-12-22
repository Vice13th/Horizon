# Master Engineering Handoff — 2026-12-22
## Baseline and superseding decision — 2026-12-22
Hive: D:\HorizonBorn\Appsource; HMNE: D:\HorizonBorn\HORIZON-Micro-Neural-Engine-HMNE. Branch feature/gnss-gst-week-resolution; verified checkpoint 64de0a49bd6aa887c7b151496e3e44cfc49b96f4. The December 13 hardware exclusion is superseded by subsequent explicit ESP32 deployment and wireless development requests. Uno remains retired; Wolfram and research connectors are development-only.
[Source checkpoint](https://github.com/Vice13th/Horizon/commit/64de0a49bd6aa887c7b151496e3e44cfc49b96f4) · [Verified APK release](https://github.com/Vice13th/Horizon/releases/tag/checkpoint-2026-12-22-hmne-dr)
## Evidence
SM-A075F installed debug alpha.2 code 3; APK SHA256 24cdd7a19dee7e9f728d28af888e0abad5d9e79bc79f6e2c9be5b8ebbd521a5d. Prior 834 passed / 3 skipped / 0 failed; BLE groundwork not included. Firmware 1.2 ESP32-D0WD-V3 rev3.1, 4 MiB, COM10; fixed independent HNN8 2-8-1 XOR fixture, CRC32 3eb912d8 over 65536 logits and 135 direct comparisons twice. Not trained on board. Wi-Fi association only, no wireless inference proof. DR 163 historical estimates, 155 near-time GPS pairs, median separation 9.92 m not absolute accuracy; 20 s horizon; constant velocity, no IMU integration. Original trainers missing. Private rollback files remain local.
## Ordered execution backlog
| ID | Priority | Scope and technical acceptance | Dependencies |
|---|---|---|---|
| W01 | P0 | Independent power, board inventory, preserve rollback; prove OTG disconnected with board powered | Baseline |
| W02 | P0 | Firmware TCP and BLE GATT, per-link bounded parser/session, MTU23 fragmentation, queues, watchdog; preserve serial HNN8 | W01 |
| W03 | P0 | Android network-bound TCP sockets, BLE permissions/discovery/serialized GATT operations, lifecycle cancellation | W02 contract |
| W04 | P0 | Unified link manager, heartbeat, jittered exponential backoff, request IDs, deduplication, failover, authenticated pairing/session | W02/W03 |
| W05 | P0 | HIL each wireless path alone, disconnect/reboot/screen-off, 60 min soak, record p50/p95 latency, loss, recovery, heap and resets | W04 |
| N01 | P0 | GNSS source/callback/ingress timestamps, queue drops and bounded backpressure; distinguish RF outage from processing delay | Baseline |
| N02 | P0 | DR live field replay, stale/mock/ordering/reboot/expiry, independent synchronized truth; no accuracy claim until measured | N01 |
| A01 | P0 | Fusion populated UI 12-edge bound, CSV malformed/oversize/import isolation, sensor/cellular/timeline/export evidence | Baseline |
| S01 | P0 | Threat model, secrets scanning, authenticated wireless commands, replay protection, privacy/redaction; CRC is not authentication | W02-W04 |
| H01 | P1 | Recover original FP32/INT8 sources or explicitly version independent replacement; fix signed -128 bounds, numerical gradient checks, reproducible seeds | Baseline |
| H02 | P1 | Portable FP32 trainer and INT8 inference, calibrated quantization, HNN8 schema validation, host/target parity | H01 |
| H03 | P1 | On-board bounded XOR learning, heap/stack/time budgets, watchdog, checkpoints and power-loss recovery; compare loss and accuracy to host | H02 |
| H04 | P1 | Android Neural Lab inference client, capabilities, telemetry, cancellation, model identity and error states | W05/H02 |
| H05 | P1 | Hybrid host/board training, authenticated chunked model transfer, A/B persistence, atomic activation and rollback | H03/H04/S01 |
| N03 | P1 | IMU calibration, time alignment, gravity removal, attitude, bias estimation, EKF/error-state fusion and covariance consistency | N02 |
| N04 | P1 | Galileo I/NAV CRC, GST/GGTO/week resolution, ephemeris and independent epoch anchor; SPP/PVT abstention and residuals | Independent captures |
| N05 | P1 | OrbitCore SGP4 deep-space reference vectors, reproduce three skipped tests, independent tolerances | Reference fixtures |
| R01 | P1 | Room migration, disk-full, cancellation, export consistency, API matrix, permissions, signing and reproducible build | A01 |
| H06 | P2 | Continual/transfer learning, bounded replay, forgetting tests, independent holdout, dataset license and provenance | H05 |
| N06 | P2 | Neural navigation residual research, leakage-free trajectory split, baseline comparison, uncertainty calibration, fallback; never silently replace measured GNSS | N03/H06/N04 |
| U01 | P2 | Connectivity dashboard, Neural Lab controls, accessibility, localization, diagnostics and resource usage | W05/H04 |
| R02 | P2 | CI/HIL automation, SBOM, dependency provenance, release receipts, rollback drill and independent acceptance | All relevant gates |
## Parallel operating model
Wave 0 inventory and evidence; Wave 1 independent firmware, Android transport, GNSS timing, Fusion/UI regression, HMNE source recovery and security design; Wave 2 integration and independent tests; Wave 3 wireless HIL and GNSS field tests; Wave 4 training and scientific validation; Wave 5 release. Logical agents: coordinator, firmware, BLE, TCP, Android lifecycle, protocol/security, GNSS, IMU, Galileo/PVT, OrbitCore, numerical core, quantization, training, Neural Lab, UI, persistence, HIL, CI, independent reviewer and documentation. Spawn only when available; otherwise execute sequentially and record. Separate worktrees and exclusive COM10/ADB flash locks; no concurrent edits to same file. Each task records objective, dependency, SHA, changed files, commands, actual results, source citations, limitations and next action.
## Acceptance and evidence rules
Proposed wireless targets: 60 min per transport, 100 reconnect cycles, zero duplicate state-changing commands, zero crashes/watchdog resets, no unbounded heap growth; measure recovery and latency before setting production thresholds. Keep USB optional, not power-dependent. No training or navigation accuracy claims from XOR. Preserve original G01–G35 and T01–T12 gate definitions; reconcile against local records rather than silently renumbering. Run focused tests, full Gradle regression/lint/build, firmware compile and HIL, then independent review. Publish only verified APK and sanitized evidence. Keep raw tracks, credentials, signing keys and flash images private.
## Research and continuity
Use relevant Context7, Exa, Firecrawl, Parallel, Consensus, ScholarGPT, SciSpace, Hugging Face and Wolfram for development research/compute; record real receipts and unavailable tools, never invent results. GitHub is source-of-truth, Notion roadmap/evidence index, Hive execution. Before context exhaustion save checkpoint, diff, test receipts, blockers and next exact command. No force push or default branch merge without explicit review.
## Existing evidence links
[Dead reckoning handoff](https://github.com/Vice13th/Horizon/blob/64de0a49bd6aa887c7b151496e3e44cfc49b96f4/docs/HANDOFF_DEAD_RECKONING_2026-12-22.md)
[Deployment receipt](https://github.com/Vice13th/Horizon/blob/64de0a49bd6aa887c7b151496e3e44cfc49b96f4/docs/DEPLOYMENT_HIVE_2026-12-22.md)
[Checkpoint](https://github.com/Vice13th/Horizon/blob/64de0a49bd6aa887c7b151496e3e44cfc49b96f4/docs/CHECKPOINT_2026-12-22.md)

## Current checkpoint (2026-12-22)
Historical results above remain unchanged. Current deployment, wireless compile evidence, open gates and next actions: https://github.com/Vice13th/Horizon/tree/feature/independent-wireless/docs/HANDOFF_WIRELESS_STAGE1_2026-12-22.md (local file: D:\HorizonBorn\Appsource\docs\HANDOFF_WIRELESS_STAGE1_2026-12-22.md). Branch publication not yet performed; use local file. Wireless candidate compiled, not flashed; BLE/Android wireless pending.

Latest checkpoint: [HMNE 1.3](HANDOFF_HMNE13_2026-12-22.md).
