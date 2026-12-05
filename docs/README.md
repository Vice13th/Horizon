# Horizon documentation index

This index separates current implementation references from historical research/design records. Read the status document before interpreting any research or verification result.

## Start here

| Document | What it answers |
|---|---|
| [System architecture](architecture/SYSTEM_ARCHITECTURE.md) | Components, ownership, runtime wiring, data flow and trust boundaries |
| [Numerical pipelines](computation/NUMERICAL_PIPELINES.md) | GNSS timing, pseudorange, WLS, Fusion statistics and orbit geometry |
| [Neural Lab and ML status](neural-lab/README.md) | What is implemented, what research exists, model families and promotion gates |
| [Build and validation](BUILD_AND_VALIDATION.md) | Reproducible commands, test tasks, artifacts and evidence limits |
| [Capability status and limitations](STATUS_AND_LIMITATIONS.md) | Implemented / partial / research-only / planned / unverified matrix |
| [Android–ESP32 system architecture](architecture/ANDROID_ESP32_SYSTEM_ARCHITECTURE.md) | USB Host transport, UART framing, messages and firmware behavior |
| [GNSS SPP/WLS baseline](architecture/GNSS_SPP_WLS_BASELINE.md) | Solver input contract, equations, abstention and validation requirements |
| [Raw GNSS pipeline gate](architecture/RAW_GNSS_SPP_PIPELINE_DESIGN_2026-10-27.md) | Timing, ephemeris and independent positioning validation gates |
| [Fusion data contract](architecture/FUSION_LAB_DATA_CONTRACT.md) | Observation and feature data contract |
| [Scientific methods](architecture/SCIENTIFIC_METHODS.md) | Statistical and scientific method notes |

## Architecture decision records

- [ADR-001 — SGP4/SDP4 backend](adr/ADR-001-sgp4-sdp4-backend.md): accepted integration boundary; propagation accuracy acceptance remains separately gated.

## Historical and research documents

Files with dates in their names preserve the scope and evidence state of their original research sessions. They are not automatically current implementation specifications. In particular:
- `FUSION_LAB_DEEP_RESEARCH_DESIGN_2026-10-25.md` and related research registers describe a design/research track, not proof that every proposed estimator is implemented.
- The raw GNSS/SPP design record is retained for its gate history; the current code boundary is summarized in the updated [GNSS SPP/WLS baseline](architecture/GNSS_SPP_WLS_BASELINE.md).
- Private Neural Lab datasets, model weights, checkpoint files and private training manifests are not distributed in this repository.

## Evidence vocabulary

- **Implemented:** code exists in this repository and is reachable in the stated runtime path.
- **Implemented, isolated:** code exists but is not connected to the main product flow.
- **Research-only:** analysis or an experiment exists outside the public product implementation.
- **Planned:** a design candidate; no implementation claim is implied.
- **Unverified:** source exists, but the stated runtime/device/scientific acceptance evidence has not been produced.
- **Not implemented:** no supporting product code exists in this source snapshot.

A passing unit test validates only the tested contract. It does not automatically validate physical GNSS accuracy, end-to-end hardware operation, neural generalization, production security or release readiness.
