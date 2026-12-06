# Contributing

Keep changes focused, preserve module boundaries and treat data, database and wire contracts as compatibility surfaces.

## Before changing code

1. Read the applicable source instructions and the current capability/status documents.
2. Confirm the active source tree, branch and working-tree status before editing.
3. Identify the producer, consumer, DTO, tests and docs affected by the change.
4. Preserve unrelated dirty files and generated local artifacts.
5. Do not silently promote research-only or unverified behavior to an implemented capability.

## Required documentation updates

Update the relevant files when changing:
- Kotlin interfaces, DTOs, JSON payload keys or module dependencies: docs/API_REFERENCE.md and docs/DATA_CONTRACTS.md;
- timestamp semantics, units, GNSS equations, estimator assumptions or thresholds: docs/computation/NUMERICAL_PIPELINES.md;
- session/service lifecycle, USB behavior or firmware message handling: docs/STATE_MACHINES.md and microcontrollers/README.md;
- model schemas, data labels, dataset rights, inference behavior or promotion gates: docs/neural-lab/README.md and docs/research/NEURAL_GNSS_RESEARCH_REGISTER.md;
- build commands, migrations or test suites: docs/DEVELOPER_GUIDE.md and docs/BUILD_AND_VALIDATION.md;
- new/changed tests: docs/TRACEABILITY_MATRIX.md;
- any public capability: docs/STATUS_AND_LIMITATIONS.md and README.md.

## Validation expectations

For Android changes, run the relevant JVM test tasks and assemble the primary debug APK. For Room changes, add a versioned migration and MigrationTestHelper coverage. For protocol changes, update both Kotlin and ESP32 codec/handlers, add shared golden vectors, run host codec tests and document compatibility. For model changes, preserve OFF/SHADOW isolation and provide grouped split, calibration, OOD and parity evidence.

A source compile, unit test, Arduino compile or static check must not be reported as a physical device acceptance or scientific accuracy validation.

## Security and privacy

Do not commit credentials, local machine configuration, app databases, observation exports, raw GNSS datasets, private training arrays, model checkpoints, signing keys, APKs or raw board flash images. Keep a real secrets.h local and untracked. Imported files and external catalog responses are untrusted input.

## Protocol compatibility

For protocol changes, update the Kotlin implementation and ESP32 codec, add cross-implementation test vectors, and document compatibility behavior in docs/architecture/ANDROID_ESP32_SYSTEM_ARCHITECTURE.md and docs/STATE_MACHINES.md. A declared message ID does not imply an implemented operation.

## Review checklist

- [ ] Source and test behavior match the written contract.
- [ ] Missing/unknown data remains explicit; no sentinel values fabricate evidence.
- [ ] Units, timestamp domains and provenance are documented.
- [ ] Security/privacy boundaries remain intact.
- [ ] Relevant tests/builds ran and exact evidence is recorded.
- [ ] Documentation links and traceability matrix are updated.
- [ ] Changelog and capability status reflect the actual change.
