# GNSS navigation-message decoder reference

**Source baseline:** Horizon Observatory 2.0.0-alpha.2, inspected 2026-12-28.
**Implementation status:** partial, header-oriented diagnostics only. This document describes the current implementation in `ConstellationNavDecoder.kt`; it is not an ICD conformance statement, a broadcast ephemeris decoder specification, or a receiver/PVT qualification.

## 1. Executive boundary

Horizon receives Android `GnssNavigationMessage` callbacks and preserves their metadata and payload in the normal observation stream. A separate parser extracts a small number of fields from selected message formats. Its results are intended for diagnostics and inspection.

The current parser does **not** assemble complete navigation pages or frames, qualify ephemerides, calculate satellite clock corrections, calculate satellite position/velocity, or produce a PVT solution. A recognized preamble or header field is not proof that the full message is valid. `PARTIAL` is the strongest successful local decode status currently emitted; `completeLocallyValidated` remains false.

The Android receiver's parity status is retained as a separate receiver-reported field. It must not be conflated with Horizon's local checks.

Related implementation overview: [GNSS diagnostics and emergency continuity](GNSS_NAVIGATION_DECODER_AND_EMERGENCY_CONTINUITY.md).

## 2. Android message-type registry

The high byte of Android `GnssNavigationMessage.type` identifies the constellation family; the low byte identifies the message format. Horizon derives its display constellation from `type ushr 8`. The callback does not require Horizon to infer the constellation from SVID.

The table records Android's public type names and the code behavior in this source snapshot. API introduction is Android framework availability, not a promise that a handset or vendor will emit that format.

| Android type | Android constant / format | Android API | Horizon parser behavior |
|---:|---|---:|---|
| `0x0101` | `TYPE_GPS_L1CA` — GPS L1 C/A LNAV | 24 | TLM preamble and HOW/subframe/TOW extraction; partial HOW parity check |
| `0x0102` | `TYPE_GPS_L2CNAV` — GPS L2 CNAV | 24 | Preamble, message type and TOW header |
| `0x0103` | `TYPE_GPS_L5CNAV` — GPS L5 CNAV | 24 | Same limited header extraction as L2 CNAV |
| `0x0104` | `TYPE_GPS_CNAV2` — GPS L1C CNAV-2 | 24 | Explicitly unsupported |
| `0x0201` | `TYPE_SBS` — SBAS | 30 | Accepted SBAS preamble and message-type header |
| `0x0301` | `TYPE_GLO_L1CA` — GLONASS L1 C/A | 24 | Four-bit string-header value only |
| `0x0401` | `TYPE_QZS_L1CA` — QZSS L1 C/A | 30 | GPS-LNAV-style TLM/HOW path; partial HOW check |
| `0x0501` | `TYPE_BDS_D1` — BeiDou D1 | 24 | Explicitly unsupported |
| `0x0502` | `TYPE_BDS_D2` — BeiDou D2 | 24 | Explicitly unsupported |
| `0x0503` | `TYPE_BDS_CNAV1` — BeiDou CNAV-1 | 30 | Explicitly unsupported |
| `0x0504` | `TYPE_BDS_CNAV2` — BeiDou CNAV-2 | 30 | Explicitly unsupported |
| `0x0601` | `TYPE_GAL_I` — Galileo I/NAV | 24 | Word type, alert indication and selected type-5 WN/TOW fields |
| `0x0602` | `TYPE_GAL_F` — Galileo F/NAV | 24 | Six-bit page-type header only |
| `0x0701` | `TYPE_IRN_L5CA` — legacy NavIC/IRNSS L5 C/A | 30 | Subframe and TOWC header extraction; display label `NavIC L5 C/A` |
| `0x0702` | `TYPE_IRN_L5` — NavIC/IRNSS L5 | 35 | Unsupported by this parser |
| `0x0703` | `TYPE_IRN_L1` — NavIC/IRNSS L1 | 35 | Unsupported by this parser |

Android defines the navigation-message callback API from API 24. The listed type constants were introduced across API levels: SBAS, QZSS, BeiDou CNAV-1/CNAV-2 and legacy NavIC L5 C/A at API 30; newer NavIC L5/L1 at API 35. The legacy `TYPE_IRN_L5CA` constant is deprecated in favour of `TYPE_IRN_L5`, but Horizon currently implements only the legacy `0x0701` parser branch. The decoder's dispatch on an integer type does not itself enforce the platform API level; callback availability and actual signal support remain device-dependent.

## 3. Acquisition payload contract

`GnssObservationSource` serializes each navigation callback into a `GNSS_NAVIGATION_MESSAGE` `RawObservation`. The JSON payload currently contains:

| Key | Meaning |
|---|---|
| `type` | Android message-type integer; high byte carries the constellation family |
| `svid` | Android satellite vehicle identifier |
| `messageId` | Android message identifier as reported by the callback |
| `submessageId` | Android submessage identifier as reported by the callback |
| `status` | Android receiver parity status integer |
| `dataLength` | Number of raw callback bytes |
| `dataBase64` | Raw callback bytes encoded as Base64 |

No separate `constellationType` or band field is written into this payload. The signal label is derived from the Android message type. Do not recover constellation identity from SVID ranges.

### Android message and submessage identifiers

Android documents these as format-dependent receiver metadata, not interchangeable global indexes:

| Format | `messageId` semantics | `submessageId` semantics |
|---|---|---|
| GPS L1 C/A | For subframes 4/5, frame ID 1–25; may be -1 for subframes 1–3 | Subframe number 1–5 |
| QZSS L1 C/A | For subframes 4/5, frame ID 1–25; may be -1 for subframes 1–3 | Not separately specified in the current public submessage-ID table; do not silently assume GPS behavior |
| GLONASS L1 C/A | Frame ID 1–5 | String number 1–15 |
| BeiDou D1 | Frame number 1–24 | Subframe number 1–5 |
| BeiDou D2 | Frame number 1–120 | Subframe number 1–5 |
| Galileo F/NAV | Nominal frame subframe number 1–12 | Page type 1–6 |
| Galileo I/NAV | Nominal frame subframe number 1–24 | Word type 1–10+; the current HAL AIDL also permits 0 for a spare word; embedded type bits may be more informative |
| SBAS | Unused; may be -1 | Message type 1–63 |
| BeiDou CNAV-1 | Page type 1–63 | Subframe number 1–3 |
| BeiDou CNAV-2 | Unused; may be -1 | Message type 1–63 |
| NavIC L5 C/A | For subframes 3/4, message ID 1–63; may be -1 for subframes 1/2 | Subframe number 1–4 |
| NavIC L1 | For subframe 3, message ID 1–63; may be -1 for subframes 1/2 | Subframe number 1–3 |

These are Android HAL/API definitions, not fields decoded or validated by Horizon. Horizon preserves the integer values and displays them; the current parser does not use them to assemble complete messages. In particular, Galileo word/page identifiers exposed by Android may differ from the selected type bits Horizon extracts from the raw data. See the [Android API description of message IDs](https://developer.android.com/reference/android/location/GnssNavigationMessage#getMessageId()) and [submessage IDs](https://developer.android.com/reference/android/location/GnssNavigationMessage#getSubmessageId()).

The service callback timestamps the observation using `elapsedRealtimeNanos`; its UTC display timestamp is derived from that monotonic event time through Horizon's timestamp engine. The standalone UI panel separately records `System.currentTimeMillis()` at callback receipt. Both are receipt times. Neither is the satellite navigation-message epoch, decoded TOW, or transmission time.

The observation is marked GNSS / `MEASURED` / `RAW_ACQUISITION`; it is still a platform callback, not a locally verified navigation frame.

### Android HAL payload layout

The Android GNSS HAL AIDL defines the navigation payload as raw receiver-demodulated data, MSB first. It describes these nominal callback representations:

| Android signal family | HAL raw data representation | Nominal bytes |
|---|---|---:|
| GPS L1 C/A, NavIC legacy L5, BeiDou D1/D2 | 10 × 30-bit words; each occupies the final 30 bits of a 32-bit word slot (skip the first two bits) | 40 |
| GLONASS L1 C/A | 85 data bits including checksum; skip the final three storage bits | 11 |
| Galileo F/NAV | 238 useful bits after sync/tail removal; skip the final two storage bits | 30 |
| Galileo I/NAV | Two page parts × 114 useful bits (even and odd); sync/tail removed | 29 |
| SBAS | 250 data bits; unused tail storage bits skipped | 32 |
| BeiDou CNAV-1 | Subframe 1: 14 bits; subframe 2: 600 bits; subframe 3: 264 bits | 2 / 75 / 33 |
| BeiDou CNAV-2 | 288 bits per subframe | 36 |
| NavIC L1 | Subframe 1: 9 bits; subframe 2: 600 bits; subframe 3: 274 bits | 2 / 75 / 35 |

The parser's minimum-length guard is not automatically equivalent to the HAL's full raw-fragment length. In particular, the legacy NavIC L5 C/A path now requires the complete 40-byte HAL subframe. For other branches the guards and the subset of fields actually inspected are tabulated below; passing a guard does not validate the rest of the message, CRC, parity or page assembly. Android specifies that the payload must be raw data as demodulated by the receiver, not data downloaded from an external server.

## 4. Runtime paths and ownership

```mermaid
flowchart TD
    A[Android GnssNavigationMessage callback] --> B[GnssObservationSource]
    B --> C[RawObservation: GNSS_NAVIGATION_MESSAGE]
    C --> D[ObservatoryService ingress and persistence]
    C --> E[ResilienceRuntime diagnostic assessment]
    E --> F[NavigationMessageDiagnosticsLedger]
    F --> G[Bounded diagnostic events and session summary]
    H[NavDecoderPanel callback] --> I[ConstellationNavDecoder]
    I --> J[Rolling UI list, maximum 500]
    J --> K[Markdown report: Save / Share]
```

The two callback registrations have different purposes and retention behavior:

- `GnssObservationSource` runs under the collection source lifecycle. It creates durable observation rows and carries the raw callback payload as Base64.
- `NavDecoderPanel` registers its own callback while the composable is active. It keeps at most the latest 500 report entries in its local list and removes the oldest entry when the cap is exceeded. Its cumulative callback counter is not the same as the number of retained entries.
- `ResilienceRuntime` parses the persisted observation payload for a small diagnostic assessment. For `GNSS_NAVIGATION_MESSAGE`, it retains that assessment and returns `null`; it does not create a `ResilienceRuntimeUpdate` or advance navigation state.
- `ObservatoryService` bounds detailed diagnostic events with `NavigationMessageDiagnosticsLedger` and writes a session summary. These are not a second raw-message archive.

## 5. Bit numbering and extraction conventions

`ConstellationNavDecoder` reads bits in network/MSB-first order within each byte:

```kotlin
bitValue = (data[bit / 8] ushr (7 - bit % 8)) and 1
```

A field beginning at bit offset `b` with width `n` is accumulated left-to-right. Offsets in this document are zero-based from the first bit of the Android callback byte array, not from a parity-stripped or page-reassembled buffer.

For the GPS/QZSS LNAV path, a 30-bit data word is read after the two leading non-data bits in each 32-bit word slot:

```kotlin
word(index) = bits(index * 32 + 2, 30)
```

Minimum byte lengths below are the parser's local access guards. Meeting a minimum length is not proof that a complete frame was received.
## 6. Implemented format branches

| Format | Minimum bytes | Fields currently extracted | Local behavior |
|---|---:|---|---|
| GPS L1 C/A LNAV (`0x0101`) | 40 | TLM preamble; HOW subframe ID; HOW TOW count converted to seconds | Partial/local HOW parity check |
| QZSS L1 C/A (`0x0401`) | 40 | Same TLM/HOW fields as GPS L1 C/A | Same partial/local check |
| GPS L2 CNAV (`0x0102`) | 38 | Preamble, message type, TOW count converted to seconds | Header only |
| GPS L5 CNAV (`0x0103`) | 38 | Preamble, message type, TOW count converted to seconds | Header only |
| SBAS L1 (`0x0201`) | 32 | Preamble, message type | Header only |
| GLONASS L1 (`0x0301`) | 11 | Four-bit string-header value | No full string decode |
| Galileo I/NAV (`0x0601`) | 29 | Alert-page indication, word type; type-5 WN and TOW | Header extraction; no page assembly |
| Galileo F/NAV (`0x0602`) | 30 | Page type | Header only |
| NavIC legacy L5 C/A (`0x0701`) | 40 | Subframe index and TOWC | Header only; 40 bytes is the Android HAL subframe representation |

Unsupported branches return `UNSUPPORTED` with no decoded fields: GPS L1C CNAV-2, BeiDou D1/D2, BeiDou CNAV-1/CNAV-2, NavIC L5/L1 message types `0x0702`/`0x0703`, and unrecognized type IDs.

### 6.1 GPS L1 C/A and QZSS L1 C/A — LNAV

Both types use the shared `0x0101` / `0x0401` path. The parser:

1. Requires at least 40 bytes.
2. Reads the first 30-bit word and checks that its top eight data bits equal the TLM preamble `0x8B`.
3. Reads the second 30-bit word as HOW and reconstructs its data using the prior word's D29*/D30* context.
4. Applies the six Hamming parity masks to the HOW candidate, including the supported data-bit inversion case controlled by D30*.
5. Extracts `subframe = (HOW_data ushr 2) and 7` and `TOW_seconds = ((HOW_data ushr 7) and 0x1FFFF) * 6`.

This is intentionally **not** a complete LNAV decoder or full subframe parity validation. The parser does not verify parity for every word in the 10-word subframe, validate all TLM/HOW semantics, assemble subframes into ephemeris, or check issue-of-data consistency. The UI text and local status must continue to call this partial/local validation.

### 6.2 GPS L2 CNAV and GPS L5 CNAV

For `0x0102` and `0x0103`, the parser requires 38 bytes, checks the first eight bits for `0x8B`, and extracts:

- message type: bits `[14, 20)` (six bits);
- TOW count: bits `[20, 37)` (17 bits), multiplied by six seconds.

No CNAV message sequence is assembled. No message-specific payload fields, CRC/LDPC checks, ephemeris, clock, health, or correction parameters are decoded.
### 6.3 SBAS L1

For `0x0201`, the parser requires 32 bytes. It accepts one of the three preamble values `0x53`, `0x9A`, or `0xC6` in bits `[0, 8)`, then extracts the six-bit message type from `[8, 14)`.

This does not decode an SBAS message, apply fast/long-term corrections, interpolate an ionospheric grid, validate UDRE/GIVE or DFMC integrity data, or feed a correction into SPP/WLS.

### 6.4 GLONASS L1 C/A

For `0x0301`, the parser requires 11 bytes and extracts the four-bit value in `[1, 5)`. It labels this as a string-header value and explicitly does not decode the complete 85-bit GLONASS string, time fields, ephemeris or almanac.

### 6.5 Galileo I/NAV

For `0x0601`, the parser requires 29 bytes and extracts:

- alert indication from bit 1;
- word type from bits `[2, 8)`;
- for word type 5 only, WN from callback-buffer bits `[75, 87)` (12 bits) and TOW from `[87, 107)` (20 bits). In the current Galileo OS SIS ICD Issue 2.3 Table 46, these fields occupy `[73, 85)` and `[85, 105)` within the 128-bit Word Type 5 payload; the two-bit I/NAV page-part header accounts for the callback-buffer offset. The decoder does not assemble or validate the complete two-part page.

The WN and TOW values are reported as header fields only. Their offsets were reconciled against Galileo OS SIS ICD Issue 2.3 (December 2026), Table 46: the 128-bit Word Type 5 data allocation places WN at bits 73–84 and TOW at bits 85–104; the Android callback representation includes the two leading even/odd and page-type bits, so Horizon reads them at absolute buffer offsets 75 and 87. The parser still does not pair odd/even page parts across callbacks, verify the complete page/CRC, check word-type sequencing, qualify ephemeris, or interpret the extracted values as a receiver time solution.

### 6.6 Galileo F/NAV

For `0x0602`, the parser requires 30 bytes and extracts only the six-bit page-type field from `[0, 6)`. It does not decode the remainder of an F/NAV page or reconstruct navigation data.

### 6.7 NavIC / IRNSS legacy L5 C/A

`0x0701` maps to Android's legacy `TYPE_IRN_L5CA` identifier. Horizon labels it `NavIC L5 C/A` so it is not confused with the newer Android `TYPE_IRN_L5` (`0x0702`). The newer L5 and L1 identifiers are currently unsupported.

For `0x0701`, the parser requires the complete 40-byte Android HAL subframe and extracts:

- subframe index = the two-bit value in `[27, 29)` plus one;
- TOWC = the 17-bit value in `[8, 25)` multiplied by 12 seconds.

This is a header extraction only. It does not decode the complete NavIC subframe, the week/time-system fields, ephemeris, integrity, or clock corrections.

## 7. Decode statuses and abstention semantics

`decode()` returns a signal label, a human-readable summary, zero or more named fields, and a string status. The service diagnostic maps that status to `NavigationMessageLocalValidation`:

| Status | Meaning |
|---|---|
| `PARTIAL` | The parser extracted its selected header fields; no complete local validation is claimed |
| `INVALID` | A checked preamble or the local GPS/QZSS HOW parity check failed |
| `UNSUPPORTED` | The type is known-but-not-implemented or unrecognized |
| `UNAVAILABLE` | Payload is empty or shorter than the format's minimum byte count |
| `MALFORMED` | Diagnostic JSON/Base64 is malformed or exceeds a diagnostic input bound |
| `MISSING` | Required message type or payload bytes are absent |

Absent, short, malformed or unsupported bits are not filled with defaults. An unavailable value is not a zero-valued measurement.
## 8. Receiver parity is not local validation

Android exposes `GnssNavigationMessage.status`. Horizon maps it as follows:

| Android status | Horizon display |
|---|---|
| `STATUS_UNKNOWN` (`0`) | `UNKNOWN` |
| `STATUS_PARITY_PASSED` (`1`) | `PASSED` |
| `STATUS_PARITY_REBUILT` (`2`) | `REBUILT` |
| Any other integer | `UNKNOWN` |

`PASSED` means Android reported that its receiver-side parity check passed; `REBUILT` means Android reported a parity-rebuilt message. Neither is an independent Horizon result. Likewise, Horizon's local HOW check is not a replacement for receiver parity and is only partial. Reports, logs, tests and UI must retain the two dimensions separately.

Android's `messageId` and `submessageId` are also carried through as callback metadata. Their interpretation depends on constellation/message format; they are not a universal page identifier and must not be used to infer missing page contents. For example, Android documents different submessage-ID semantics for GPS/QZSS, GLONASS and Galileo.

## 9. Resource limits and privacy boundaries

### 9.1 Service diagnostic bounds

`diagnosePayload()` applies these bounds before decoding:

| Bound | Value | Applies to |
|---|---:|---|
| JSON payload string | 8,192 characters | Diagnostic JSON input |
| Base64 field | 5,464 characters | Diagnostic encoded byte field |
| Decoded message bytes | 4,096 bytes | Diagnostic decode input |
| Summary / field text | 160 characters | Each bounded diagnostic text value |
| Decoded fields | 8 | Each diagnostic event |
| Detailed events | 128 per session | Service ledger; later events are counted as suppressed |

The ledger continues to count observed messages, parity states, local-validation states and suppressed details after the event cap. Its summary reports `navigationImpact = NONE`, `influence = DIAGNOSTICS_ONLY`, and `completeLocallyValidatedMessages = 0`. These counters are volume/status summaries, not a signal quality or integrity score.

These parser-input limits belong to `diagnosePayload()` and the service diagnostic path. Do not describe them as a universal byte limit on every report callback or on the standard session archive.

### 9.2 Internal Log

`InternalLogDetailsFormatter` emits only allowlisted summary/header fields, with an 800-character rendered output limit, up to eight displayed fields and a 120-character per-value limit. It does not echo arbitrary errors or payload JSON, and it excludes latitude/longitude/altitude and raw navigation bytes/Base64.

This is a display projection, not a redaction guarantee for other export formats.
### 9.3 Standalone Markdown report and normal session archive

The standalone navigation report is built from the panel's rolling buffer (maximum 500 retained entries). It includes callback receipt UTC, constellation/SVID, Android type and message identifiers, receiver parity status, decode status, decoded fields, raw navigation bytes as hexadecimal when available, and the coverage notes.

- Save writes UTF-8 Markdown to a user-selected Storage Access Framework destination.
- Share creates a Markdown file under the app cache share directory and grants read-only access through AndroidX `FileProvider`.
- Raw hexadecimal is intentional in this diagnostic report. Treat a shared report as a raw navigation-data export.

The normal session ZIP is a different export path. Its `observations.json` and exported `horizon_session.sqlite` retain the ordinary observation `rawPayloadJson`, including `dataBase64`, when present. The Internal Log allowlist does not sanitize those archives. The report's hexadecimal representation and the session archive's Base64 representation are both raw navigation payloads; choose the export according to the sharing boundary.

## 10. Verification and current test evidence

`NavDecoderPanelTest` contains deterministic synthetic bit-vector fixtures for the implemented branches:

| Fixture/test area | What the test asserts |
|---|---|
| GPS L1 C/A | Invalid preamble abstention; valid TLM/HOW test vector; decoded subframe/TOW; partial HOW parity label |
| GPS L2 CNAV / GPS L5 CNAV | Preamble, message type and TOW extraction |
| SBAS L1 | Accepted preamble/message type and invalid-preamble rejection |
| QZSS L1 C/A | Shared LNAV extraction and partial HOW parity path |
| GLONASS L1 | Header nibble only; full 85-bit string remains explicitly undecoded |
| Galileo I/NAV | Type-5 WN/TOW extraction and no WN/TOW extraction for another word type |
| Galileo F/NAV | Page-type field only |
| NavIC legacy L5 C/A | Subframe and TOWC extraction |
| BeiDou D1/D2 and CNAV-1/CNAV-2, GPS CNAV-2, newer NavIC L5/L1 and unknown | Explicit unsupported status and no invented fields |
| Portable report | Metadata, raw hex, retained entries and limitation notes |

`NavigationMessageDiagnosticsTest` covers receiver/local status separation, missing/malformed/short/oversized inputs, bounded ledger events, summary counts, raw/coordinate exclusion from diagnostic detail, and non-interference with later navigation decisions. `InternalLogDetailsFormatterTest` and `NavigationMessageDocumentExporterTest` cover the corresponding log/report contracts.

All decoder bit-vector fixtures are synthetic unit-test inputs. They exercise selected code paths and bit offsets; they are **not** known-answer payloads captured from satellites or official ICD conformance vectors. No statement of complete format conformance should be inferred from these tests.

## 11. Explicitly not implemented

- Complete GPS LNAV/CNAV/CNAV-2, QZSS, SBAS, GLONASS, BeiDou, Galileo or NavIC message/page decoding.
- Full word/page assembly across callbacks; sequence, alert, CRC/FEC and issue-of-data qualification beyond the explicitly described local checks.
- Ephemeris, almanac, health, ionospheric model, UTC and inter-system time-parameter decoding.
- Ephemeris age/fit-interval, satellite health, issue-of-data consistency and signal-specific group-delay qualification.
- Satellite clock correction and satellite ECEF position/velocity at signal transmission epoch.
- Relativistic, Earth-rotation/Sagnac, tropospheric/ionospheric correction and uncertainty propagation driven by decoded navigation data.
- SBAS/augmentation correction application or integrity processing.
- A connected multi-constellation raw-observation → qualified ephemeris → satellite state → SPP/WLS → PVT pipeline.
- Independent physical truth replay, receiver/OEM interoperability acceptance, or official-ICD known-answer conformance qualification.

## 12. Promotion gates for deeper decoding

Before expanding a message type beyond diagnostics:

1. Pin the exact Android type constant, API level and applicable ICD issue/revision.
2. Define the complete bit layout, field signedness, scaling, units, reserved bits, parity/FEC/CRC and cross-page assembly rules from the authoritative ICD.
3. Add official known-answer vectors with provenance and independently calculated expected fields; retain malformed, boundary, rollover and incomplete-frame vectors.
4. Validate callback and page-assembly behavior on multiple Android API levels and receiver/OEM implementations; measure callback loss and ordering rather than assuming delivery is complete.
5. Validate health, issue-of-data, epoch, age and signal identity before admitting any broadcast data into an ephemeris store.
6. Keep decoder output immutable and provenance-linked to raw observation IDs. Missing or conflicting pages must remain explicitly unavailable.
7. Only then design satellite clock/state calculation and correction propagation as separately tested components.
8. Use independent reference truth for PVT evaluation. Unit-test success alone is not a positioning-accuracy or integrity result.

## 13. Authoritative references

- Android [`GnssNavigationMessage`](https://developer.android.com/reference/android/location/GnssNavigationMessage) API: public message types, callback fields, status values and API introduction levels.
- Android GNSS [measurement and navigation guide](https://developer.android.com/develop/sensors-and-location/sensors/gnss).
- Android GNSS HAL [navigation-message AIDL](https://android.googlesource.com/platform/hardware/interfaces/+/main/gnss/aidl/android/hardware/gnss/IGnssNavigationMessageCallback.aidl): type IDs, receiver status, message/submessage ID semantics, MSB-first order and nominal raw payload layouts.
- GPS [Interface Control Documents index](https://www.gps.gov/interface-control-documents-icds-interface-specifications-iss) and [IS-GPS-200N](https://archive.gps.gov/technical/icwg/IS-GPS-200N.pdf): GPS L1/L2/L5 signal and navigation message definitions.
- European GNSS Service Centre, [Galileo OS SIS ICD in force](https://www.gsc-europa.eu/sites/default/files/sites/all/files/Galileo_OS_SIS_ICD_in_force.pdf) (Issue 2.3, December 2026): current Galileo I/NAV and F/NAV message structure and data contents.
- ISRO, [IRNSS SPS ICD v1.1](https://www.isro.gov.in/media_isro/pdf/Publications/Vispdf/Pdf2017/irnss_sps_icd_version1.1-2017.pdf): NavIC legacy SPS message definitions.

The Android type registry and HAL byte layout are platform contracts, not receiver-conformance evidence. Use the current normative ICD revision for the signal being implemented. Unit fixtures are not a substitute for official known-answer vectors, full parity/CRC checks, receiver interoperability or independent truth.
