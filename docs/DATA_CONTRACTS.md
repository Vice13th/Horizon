# Data contracts, schemas, units and provenance

This document defines the meaning of data crossing the app's principal boundaries. It is based on current Kotlin DTOs and Room entities. JSON payload keys are source-specific and are not a promise of a universal external schema.

## 1. Evidence classes

| Class | Meaning | Example |
|---|---|---|
| Observed | Platform/receiver callback or user-provided observation | Android GNSS measurement callback |
| Derived | Deterministic calculation from recorded evidence | C/N0 summary, exact-event clock join, robust deviation score |
| Predicted | Model computed from catalog/state and a requested time | SGP4/SDP4 propagated satellite state |
| Model-generated | Output from a learned model | Hypothetical future Neural Lab correction/quality estimate |

A derived or predicted value must retain its source identity and method. A catalog prediction is not a measured GNSS range. A model output must not be relabeled as an observation.

## 2. RawObservation contract

Source: app/src/main/kotlin/horizon/observatory/domain/model/Models.kt

| Field | Type | Meaning / unit |
|---|---|---|
| type | ObservationType | Semantic observation category |
| utcTimestampMs | Long | Wall-clock UTC milliseconds |
| provider | String | Android/provider source label |
| payloadJson | String | Raw source payload; schema varies by observation type |
| monotonicTimestampNs | Long? | Source/event monotonic timestamp in nanoseconds, when available |
| ingestionMonotonicTimestampNs | Long? | Horizon ingress monotonic timestamp in nanoseconds |
| sequenceNumber | Long | Per-session ordering identity assigned at ingress |
| technology | String | Technology descriptor |
| capabilityState | CapabilityState | Capability/availability state, not measurement evidence |
| evidenceStatus | EvidenceStatus | Evidence quality/state |
| provenance | ObservationProvenance | RAW_ACQUISITION / NORMALIZED / DERIVED / MODEL |
| timestampDomain | TimestampDomain | Domain of the event timestamp |
| timestampUncertaintyNs | Long? | Timestamp uncertainty in nanoseconds when known |

TimestampDomain distinguishes ANDROID_ELAPSED_REALTIME_NANOS, SOURCE_TIMESTAMP, WALL_CLOCK_UTC_MILLIS and UNKNOWN.

Do not compare timestamps from incompatible domains. Do not replace a null source timestamp with zero or ingress time. Ingress time answers when Horizon received this row; it is not the physical measurement time.

## 3. Room persistence contract

Current database: horizon_observatory.db, Room schema version **7**.

### sessions

SessionEntity stores session ID, start/end wall-clock milliseconds, lifecycle state, device manufacturer/model and Android/app versions, schema version, device metadata, capability report and permission-state JSON.

### observations

ObservationEntity stores:
- primary observation ID;
- session ID and sequence number;
- UTC timestamp, optional monotonic event timestamp, optional ingestion monotonic timestamp;
- timestamp domain and optional timestamp uncertainty;
- source, technology, type and provider;
- raw and normalized JSON payloads;
- capability state, evidence status and provenance.

The (sessionId, sequenceNumber) pair is unique. An observation references its owning session. Sequence order is a durable ordering contract; wall-clock UTC is not a substitute for it.

### pending_observations

PendingObservationEntity mirrors persisted evidence fields and uses (sessionId, sequenceNumber) as its primary key. The queue first inserts a pending row, then atomically inserts the durable observation and deletes the pending row during drain.

### Migration policy

Room migrations are explicit from versions 1 through 7 and exported schemas are used by instrumentation tests. Migration 6→7 drops and recreates only the orbit catalog cache because the older simplified record did not preserve source epoch text, BSTAR and the complete OMM fields required by propagation. The orbit catalog is refetchable public catalog data. Session and observation tables are not dropped by this migration.

Never add fallbackToDestructiveMigration() to the main database builder. Every schema change requires a new version, explicit migration, updated exported schema, migration tests and preservation assertions for sessions and observations.

## 4. Session lifecycle and ordering

Legal states:
- IDLE → READY;
- READY → RECORDING;
- RECORDING → STOPPING or CRASH_CLOSED;
- STOPPING → COMPLETED.

COMPLETED and CRASH_CLOSED are terminal. Do not invent a direct transition from READY to COMPLETED or reopen a terminal session.

The per-session sequence number is monotonic ordering evidence. It is separate from Android source event time, Horizon ingress time and UTC display time.

## 5. Android GNSS clock and measurement contract

GnssObservationSource persists event-level clock context and per-measurement values. The adapter joins rows only when the measurement and clock records have the exact same eventElapsedRealtimeNanos.

Relevant raw fields include:
- TimeNanos;
- FullBiasNanos;
- BiasNanos;
- HardwareClockDiscontinuityCount;
- ReceivedSvTimeNanos;
- ReceivedSvTimeUncertaintyNanos;
- TimeOffsetNanos;
- State;
- ConstellationType;
- Svid;
- CodeType;
- CarrierFrequencyHz;
- FullInterSignalBiasNanos and its uncertainty when exposed by the platform.

The pseudorange diagnostic path currently accepts GPS L1 C/A only. It does not infer a code type or constellation from SVID alone. It returns explicit abstention reasons for unsupported signal identity, missing fields, clock discontinuity, missing code-lock/TOW state, millisecond ambiguity, invalid uncertainty or non-physical range.

GpsPseudorangeResult may carry pseudorange metres, uncertainty metres, GPS week, receive/transmit TOW seconds, travel time, signal identity, optional full-ISB correction and an abstention reason. A successful range is still not a satellite position or receiver PVT.

See [Numerical pipelines](computation/NUMERICAL_PIPELINES.md) for exact equations and unit conversions.

## 6. SPP/WLS solver input/output

SppObservation requires:
- constellation integer and SVID;
- pseudorange in metres;
- satellite ECEF X/Y/Z in metres;
- positive measurement sigma in metres;
- optional satellite clock correction in metres;
- optional signed additional model correction in metres.

The current solver estimates four unknowns: receiver ECEF X/Y/Z and receiver clock bias in metres. It assumes one compatible constellation/time system. It does not include inter-system clock-bias states, decode navigation messages, derive satellite ephemerides or consume the app's diagnostic pseudorange summary.

SppWlsResult includes status, optional ECEF position/clock bias, iteration count, used/rejected observation counts, weighted residual RMS, maximum normalized residual, matrix rank, condition number, residuals and a reason string. It intentionally does not claim covariance, DOP, protection levels or independent truth.

## 7. Fusion DTO contract

FusionFeatureValue includes stable feature ID, numeric value and explicit unit, source, observation ID and sequence number, optional monotonic timestamp and timestamp domain, evidence status and freshness classification.

TemporalAssociation records two observation IDs/sources, delta nanoseconds, configured tolerance and a kind/description. It means within a time window, not caused by or physically fused.

FusionOutlierCandidate records feature ID, observation ID, value/unit, robust z-score, sample count and method (MEDIAN_MAD). It is a candidate for review, not an alarm or causal diagnosis.

The current engine excludes sensor rows explicitly marked Android SENSOR_STATUS_UNRELIABLE from quantitative feature/outlier inputs; raw rows remain persisted. LOW/MEDIUM accuracy are not silently promoted to calibrated accuracy.

## 8. Neural Lab import contract

GnssLoggerRawCsvParser requires a GNSSLogger Raw header with Svid, Cn0DbHz and ConstellationType.

It streams UTF-8 input, supports CSV quoting, validates constellation/SVID and finite C/N0, and returns aggregate counts. It does not retain rows or persist the original document.

Resource bounds:
- file: 10 MiB;
- Raw rows: 200,000;
- physical line: 64 KiB;
- retained issue examples: at most 20.

GnssLoggerImportSummary contains bytes read, raw/valid/invalid row counts, unique satellite count, row and satellite counts by constellation, optional C/N0 min/mean/max and bounded issue samples. These are import-quality statistics, not a positioning metric.

## 9. Orbit record and coordinate units

OmmRecord preserves catalog source units:
- angular elements: degrees;
- mean motion: revolutions/day;
- eccentricity: dimensionless;
- BSTAR: inverse Earth radii;
- mean-motion derivative: rev/day²;
- second derivative: rev/day³;
- epoch text as received plus parsed UTC instant.

The propagation contract converts these fields into backend units. Sgp4Sdp4Input carries angles in radians and mean motion in radians/minute. TemeState, EciState and EcefState use kilometres and kilometres/second. TopocentricState uses azimuth/elevation degrees, range kilometres and range-rate kilometres/second.

The two-body semi-major axis exposed by OmmRecord is a derived display convenience; it is not a replacement for source OMM elements in SGP4/SDP4.

## 10. USB frame contract

Wire format is protocol version 1:
- 11-byte raw header: version u8, type u8, flags u8, sequence u16 LE, payload length u16 LE, device millis timestamp u32 LE;
- payload: 0–128 bytes;
- CRC-16/CCITT-FALSE: initial 0xFFFF, polynomial 0x1021, transmitted little-endian;
- COBS encoding and a zero-byte frame delimiter;
- 16-bit sequence numbers with wrap-aware duplicate/stale rejection.

A defined message type does not imply an implemented operation. ESP32 currently handles HELLO/CAPABILITIES, PING/PONG and HEARTBEAT; COMMAND is rejected. ACK and TELEMETRY are defined but not a general command service.

See [State machines and protocols](STATE_MACHINES.md) and [Android–ESP32 architecture](architecture/ANDROID_ESP32_SYSTEM_ARCHITECTURE.md).

## 11. Change-control rules for data contracts

Any change to a field name, unit, nullability, timestamp domain, enum, CSV column, database schema, message ID, payload layout or sequence behavior must update producer and consumer, this document, relevant tests and compatibility/migration notes. Retain an explicit unknown/abstention path when input is insufficient.

## 12. Session export and GNSS delivery diagnostics

The export archive is a serialization of persisted session evidence, not a record of every platform callback that may have been emitted. Its `dataset_manifest.json` records the session identity, observation count, sequence bounds, integrity flags, timestamp audit fields and `gnssDeliveryDiagnostics` snapshot. The same delivery diagnostics are checked against the session metadata in the exported SQLite database and session log.

Delivery diagnostics distinguish:
- `attempted`: callbacks counted at the relevant delivery boundary;
- `accepted`: callbacks accepted by the downstream persistence path;
- `rejected`: callbacks rejected before durable Room persistence;
- `countsComplete` and `invariantsHold`: whether final counters are complete and satisfy the conservation checks.

For a finalized stream, the expected conservation identity is `attempted = accepted + rejected`. Accepted-to-persisted reconciliation is checked during archive verification. A correct archive does not imply zero upstream rejection: only the accepted, persisted rows can be exported.

The GNSS correlation snapshot is derived from the four persisted types `GNSS_STATUS`, `GNSS_RAW_MEASUREMENT`, `GNSS_NAVIGATION_MESSAGE` and `GNSS_ANTENNA_INFO`. The output records derived match categories and provenance; it does not claim that navigation messages were decoded into ephemerides or that a position solution was independently validated.

See [Bounded export pipeline](EXPORT_PIPELINE.md) for the complete archive member list, matching windows, page-size contract, benchmark observations, callback rejection example and evidence limits.

## 13. GNSS navigation-message callbacks, diagnostics and portable reports

The acquired `GNSS_NAVIGATION_MESSAGE` observation retains Android callback metadata and the raw callback payload under the ordinary observation contract. Its current payload keys are `type`, `svid`, `messageId`, `submessageId`, `status`, `dataLength` and `dataBase64`. The constellation family is derived from the high byte of `type`; no separate `constellationType` key is added. `dataBase64` is the original Android callback byte array encoded as Base64.

`ConstellationNavDecoder` derives a separate bounded diagnostic assessment. The assessment stores message type, SVID, Android message/submessage IDs, receiver parity label, local validation state, signal label, short summary and at most eight decoded header fields. It sets `navigationImpact = NONE` and `influence = DIAGNOSTICS_ONLY`; it does not carry raw navigation bytes, base64, coordinates or position estimates. Service diagnostic parsing bounds its JSON input to 8,192 characters, Base64 field to 5,464 characters and decoded bytes to 4,096. Those limits do not redefine the raw-observation or full session-export schema.

The receiver parity value is Android-reported callback metadata (`PASSED`, `REBUILT` or `UNKNOWN`). The local validation state is a separate decoder result (`PARTIAL`, `INVALID`, `UNSUPPORTED`, `UNAVAILABLE`, `MALFORMED` or `MISSING`). GPS L1 C/A's TLM/HOW parity check is partial/local only. No local validation state promotes this implementation to complete message verification.

The service persists at most 128 decoder detail events per session, then continues counting suppressed details and aggregate parity/validation states. A summary is emitted during normal session stop. The Internal Log applies a separate display allowlist and omits raw bytes and coordinates. These bounds apply to diagnostic events and their display projection; they do not imply that the original raw acquisition observations are redacted from a session export.

The standalone Markdown navigation report is a separate user-selected export. It retains up to 500 panel entries, labels timestamps as callback receipt UTC, preserves Android metadata and decoded fields, includes raw bytes as hexadecimal when present, and embeds decoder coverage notes. Because this report may contain raw GNSS navigation data, it is not the same privacy boundary as the Internal Log summary. The ordinary session archive separately retains `rawPayloadJson` in `observations.json` and `horizon_session.sqlite`; the archive therefore contains Base64 callback bytes when the row has them. See [decoder reference](architecture/GNSS_NAVIGATION_MESSAGE_DECODER_REFERENCE.md) for all three export/display boundaries.

## 14. Emergency relative step-displacement contract

The service-owned emergency process consumes only `SENSOR_ROTATION` and `SENSOR_STEP` observations while explicit emergency continuity is enabled and the resilience navigation state is GNSS lost/coasting. Step detector events are counts; a step counter first establishes a baseline and subsequently contributes bounded non-negative deltas. Rotation-vector heading is subject to freshness checks; stale or missing heading increments unlocated-step counts without applying directional displacement.

The relative PDR model uses an assumed 0.70 m stride (configurable between 0.40 and 1.20 m) and bounded path history. Its ENU offsets are relative to a reset origin. They are not latitude/longitude, an Android location, a fix, PVT, or calibrated accuracy. The sensor heading reference is magnetic north unless independently corrected. Step-sensor access on Android 10/API 29+ requires `ACTIVITY_RECOGNITION`; absent permission or sensor is represented as unavailable.

See [GNSS decoder and emergency continuity](architecture/GNSS_NAVIGATION_DECODER_AND_EMERGENCY_CONTINUITY.md) for message-type coverage, event limits, lifecycle, permission and privacy details.
