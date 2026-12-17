# W8 ? SessionAnalysisCoordinator Architecture

Date: 2026-10-30
Status: implementation added; focused and full app tests/build pass; physical device UI QA remains gated.

## Contract

SessionAnalysisCoordinator creates one defensive, sorted, unmodifiable observation list per session/lifecycle/window. The version contains session ID, lifecycle state, count, sequence bounds, latest observation ID and SHA-256 identity over row IDs/sequences. Timestamp domains and source event-time bounds are retained.

The exact same List<ObservationEntity> instance is passed to SessionAnalysisEnginePort and, when enabled, FusionEnginePort. A current-boot monotonic reference is attached only to an active session whose entire snapshot has Android elapsed-realtime event times. Completed/recorded sessions never compare persisted boot-relative timestamps with the current boot clock.

Request generations are partitioned by channel (ui, report). A newer request on one channel suppresses an older result on that channel without invalidating the other channel. cancel invalidates only its own generation. CPU work already inside a synchronous engine is not preempted; its result is discarded at the coordinator boundary, while Compose coroutine cancellation prevents stale UI publication after the worker returns.

The UI panels consume `SessionObservationSnapshot.observations`, whose live query is bounded to at most 512 newest rows per persisted observation type (the aggregate may exceed 512). The analysis result is committed only when its version still matches the current session/lifecycle snapshot. Fusion-off or missing/superseded results are rendered as unavailable, not as a stale analysis result. Separately, if a same-session refresh unexpectedly returns no panel rows, the UI may retain the last committed panel snapshot as a presentation safeguard; it does not recover persisted data and is not reused for a different session. Full-session report analysis uses its own report-channel immutable snapshot and the same list for derived report values and serialized observation rows.

## Tests

- Exact list identity shared by analysis and Fusion ports.
- Defensive immutable list behavior.
- Session/lifecycle/version/sequence metadata.
- Android elapsed-realtime vs mixed/unknown event-time basis.
- No current-boot reference for completed sessions.
- Fusion disabled means no engine call and a null Fusion snapshot.
- Superseded result suppression under concurrent execution.
- UI/report generation channels are isolated.
- Cross-session and duplicate sequence inputs are rejected.

Focused test class: SessionAnalysisCoordinatorTest.
