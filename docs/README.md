# Horizon documentation index

Read the capability status first, then use the engineering references for implementation details. Every document describes the current source boundary and must distinguish observed, derived, predicted, model-generated, research-only and unverified behavior.

## Start here

| Document | What it answers |
|---|---|
| [SatScope integration](SATSCOPE_INTEGRATION.md) | Receive-only replay, thermal preview, acceptance evidence and remaining live gates |
| [SatScope v1.0 draft](SatScope_Master_Spec_v1.0.md) | Product proposal and engineering targets |
| [SatScope measurement protocol](SATSCOPE_F03_MEASUREMENT.md) | Device replay, preview, tracing and live SDR measurement template |
| [System architecture](architecture/SYSTEM_ARCHITECTURE.md) | Runtime components, ownership, wiring, data flow and trust boundaries |
| [Module/API reference](API_REFERENCE.md) | Gradle module graph, interfaces, primary entry points and dependency boundaries |
| [Data contracts](DATA_CONTRACTS.md) | DTO fields, Room entities, timestamp domains, units, provenance and compatibility |
| [Bounded export pipeline](EXPORT_PIPELINE.md) | SQLite spool architecture, correlation semantics, archive parity, device measurements and acquisition-loss limits |
| [GNSS navigation-message decoder reference](architecture/GNSS_NAVIGATION_MESSAGE_DECODER_REFERENCE.md) | Android type registry, per-format field extraction and bit offsets, input bounds, status semantics, receiver parity separation, tests, privacy boundaries and conformance gates |
| [GNSS decoder and emergency continuity](architecture/GNSS_NAVIGATION_DECODER_AND_EMERGENCY_CONTINUITY.md) | Runtime overview of partial navigation diagnostics, bounded event logging, report export, sky presentation and relative-only emergency step tracking |
| [State machines and protocols](STATE_MACHINES.md) | Session/service transitions, analysis generations, USB connection and frame protocol |
| [Numerical pipelines](computation/NUMERICAL_PIPELINES.md) | GNSS timing, pseudorange, WLS, Fusion statistics and orbit geometry |
| [Neural Lab and ML status](neural-lab/README.md) | Current CSV intake, ML policy seam, private autoencoder boundary and model roadmap |
| [Neural/GNSS research register](research/NEURAL_GNSS_RESEARCH_REGISTER.md) | Research papers, dataset audit, model-task distinctions and promotion gates |
| [Build and validation](BUILD_AND_VALIDATION.md) | Reproducible commands, test tasks, artifacts and evidence limits |
| [Developer guide](DEVELOPER_GUIDE.md) | Clean setup, tests, firmware build, migrations, protocol changes and release discipline |
| [Dependencies and licenses](DEPENDENCIES_AND_LICENSES.md) | Direct versions, upstream licenses, vendored provenance and supply-chain gates |
| [Capability status and limitations](STATUS_AND_LIMITATIONS.md) | Implemented / partial / research-only / planned / unverified matrix |
| [Traceability matrix](TRACEABILITY_MATRIX.md) | Source-to-test-to-documentation mapping |
| [Glossary](GLOSSARY.md) | Acronyms, frames, time and statistical terms |

## Architecture and domain references

- [Android–ESP32 system architecture](architecture/ANDROID_ESP32_SYSTEM_ARCHITECTURE.md): USB Host transport, UART framing, messages and firmware behavior.
- [GNSS SPP/WLS baseline](architecture/GNSS_SPP_WLS_BASELINE.md): solver input contract, equations, abstention and validation requirements.
- [Raw GNSS pipeline gate](architecture/RAW_GNSS_SPP_PIPELINE_DESIGN_2026-10-27.md): timing, ephemeris and independent positioning validation gates.
- [Fusion data contract](architecture/FUSION_LAB_DATA_CONTRACT.md): observation and feature data contract.
- [Scientific methods](architecture/SCIENTIFIC_METHODS.md): statistical and scientific method notes.
- [ADR-001 — SGP4/SDP4 backend](adr/ADR-001-sgp4-sdp4-backend.md): accepted integration boundary; propagation accuracy acceptance remains separately gated.

## Historical and research documents

Files with dates in their names preserve the scope and evidence state of their original research sessions. They are not automatically current implementation specifications.

- FUSION_LAB_DEEP_RESEARCH_DESIGN_2026-10-25.md and related research registers describe a design/research track, not proof that every proposed estimator is implemented.
- The raw GNSS/SPP design record is retained for gate history; the current code boundary is summarized in the updated GNSS SPP/WLS baseline.
- Private Neural Lab datasets, model weights, checkpoint files and private training manifests are not distributed in this repository.

## Evidence vocabulary

- **Implemented:** code exists in this repository and is reachable in the stated runtime path.
- **Implemented, isolated:** code exists but is not connected to the main product flow.
- **Research-only:** analysis or an experiment exists outside the public product implementation.
- **Planned:** a design candidate; no implementation claim is implied.
- **Unverified:** source exists, but the stated runtime/device/scientific acceptance evidence has not been produced.
- **Not implemented:** no supporting product code exists in this source snapshot.

A passing unit test validates only the tested contract. It does not automatically validate physical GNSS accuracy, end-to-end hardware operation, neural generalization, production security or release readiness.
