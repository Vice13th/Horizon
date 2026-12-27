# Satellite navigation message decoding: methods and Horizon implementation guide

**Reviewed:** 2026-12-27  
**Repository baseline:** `vice13th-horizon-task` at `9d882fdf966be8820f9295f2842d2726a754e054`  
**Status:** implementation specification and staged engineering instructions; not a claim that the listed decoders are implemented or that Horizon currently produces an independently validated PVT solution.

## 1. Purpose and scope

This guide defines how Horizon should interpret satellite navigation messages (NAV data), preserve their evidence, decode supported signal formats, assemble broadcast ephemerides, and eventually provide qualified satellite states to the existing numerical positioning components.

It deliberately separates six layers:

1. **Receiver acquisition and demodulation** — RF tracking, symbol/bit synchronization and signal demodulation.
2. **Android message intake** — fragments delivered by `GnssNavigationMessage`.
3. **Signal-specific decoding** — byte/bit layout, framing, parity, CRC, FEC outputs and field extraction.
4. **Message assembly and ephemeris qualification** — joining words/pages with consistent satellite identity, issue-of-data and time.
5. **Satellite clock and orbit computation** — state at the signal transmission epoch in the correct time system and terrestrial frame.
6. **PVT** — corrected pseudoranges plus valid satellite states supplied to a separately verified estimator.

A successful step at one layer does not prove the next layer. In particular, a valid CRC does not authenticate a satellite, a decoded CED set is not automatically a valid ephemeris, an ephemeris is not a measured satellite position, and a satellite state is not a receiver position.

## 2. Critical boundary: Android callback data is not raw RF

Horizon currently acquires navigation records through Android's `GnssNavigationMessage.Callback`. The Android GNSS HAL contract describes these records as navigation-message fragments whose data are already **demodulated by the GNSS receiver**. They are not raw IF/IQ samples, and they are not server-sourced assistance data.

Therefore:

- The current Android path starts at the receiver-demodulated message-fragment boundary.
- Do not implement acquisition, carrier/code tracking, symbol synchronization, or a full SDR demodulator inside the Android message parser.
- Do not blindly run convolutional Viterbi, LDPC or deinterleaving over Android callback bytes. Those operations belong to the signal-demodulation layer unless the applicable Android HAL/API contract explicitly says the delivered payload remains encoded.
- The parser must still implement the signal-specific logical message layout and any integrity checks that apply to the delivered representation.
- Retain Android's receiver status separately from Horizon's own CRC/parity results.

A future SDR/IF ingestion project would be a different upstream pipeline with its own samples, synchronizers, FEC and demodulation receipts. It must not be conflated with the Android callback implementation.

Primary Android contract:  
https://android.googlesource.com/platform/hardware/interfaces/+/main/gnss/aidl/android/hardware/gnss/IGnssNavigationMessageCallback.aidl

Android API reference:  
https://developer.android.com/reference/android/location/GnssNavigationMessage

## 3. Horizon source baseline inspected

### 3.1 Acquisition and persistence

Current source: `app/src/main/kotlin/horizon/observatory/acquisition/gnss/GnssObservationSource.kt`

The navigation callback currently persists these fields in the `GNSS_NAVIGATION_MESSAGE` payload:

- `type`
- `svid`
- `messageId`
- `submessageId`
- `status`
- `dataLength`
- `dataBase64`

The record is marked `RAW_ACQUISITION`; the callback timestamp is based on Android elapsed realtime at Horizon's receipt boundary. That timestamp is **message receipt/ingress time**, not the satellite transmit epoch and not a substitute for decoded TOW/GST/GPST/BDT.

Keep the original payload immutable. A decoded field, integrity result, assembled ephemeris, or propagated state must be stored as a separate derived object or summary with a link to the source observation IDs/sequences. Never overwrite the original Base64 bytes with a normalized or corrected representation.

### 3.2 Implemented decoder surface on the inspected branch

Current source files include:

- `GnssNavigationMessageDecoder.kt`
- `GalileoCedAssembler.kt`
- `GalileoBroadcastSequenceDiagnostics.kt`
- `GalileoSatellitePropagator.kt`
- `GstWeekResolver.kt`

Observed source capabilities at the baseline commit:

| Capability | Source state |
|---|---|
| Android type mapping | GPS L1 C/A, BeiDou D1 and Galileo I/NAV are mapped |
| Galileo I/NAV page parsing | Implemented for the current nominal 29-byte Android payload |
| Galileo I/NAV CRC-24Q | Implemented as a diagnostic integrity check |
| Galileo CED words 1–4 | Typed extraction with signed/unsigned scaling implemented |
| Galileo CED assembly | Bounded by session, SVID and IODnav; conflicting values invalidate a candidate |
| Galileo word 5/6 GST association | Bounded same-session/SVID association with TOW agreement |
| Absolute GST week resolution | Implemented only when independently sourced epoch bounds are supplied |
| Galileo reference-epoch satellite state | Diagnostic propagator implemented with explicit limitations |
| GPS L1 C/A field decoder / ephemeris assembler | Not implemented in this decoder surface |
| BeiDou D1 field decoder / ephemeris assembler | Not implemented in this decoder surface |
| Other Android navigation types | Not mapped by the current `NavigationMessageFormat` enum |

Important limits already recorded by the project:

- A 120-second message-assembly window is a **collection policy**, not a broadcast ephemeris validity interval.
- The Galileo propagator's reference-age gate is a **diagnostic policy**, not a broadcast health or fit-interval test.
- The current Galileo work excludes or does not qualify signal health, BGD, absolute receiver GST, authentication and live PVT.
- Galileo callback diagnostics and broadcast-derived geometry remain isolated from a qualified live PVT chain.

The decoder's current Galileo implementation comments cite Galileo OS SIS ICD issue 2.2. The European GNSS Service Centre currently lists **Galileo OS SIS ICD v2.3 (December 2026)** as the in-force reference. Before changing bit offsets or claiming current ICD conformance, perform a clause/table-level review against v2.3 and record any delta. Do not silently assume issue 2.2 and 2.3 are identical.

Current in-force document register:  
https://www.gsc-europa.eu/electronic-library/programme-reference-documents/galileo-in-force/open-service

## 4. Android navigation-message envelope and payload formats

Android's message type is a signal-format discriminator, not just a constellation label. Preserve the integer type even when Horizon does not yet know how to decode it.

The AOSP HAL currently defines these types:

| Android type | Format | Current Horizon decoder state |
|---:|---|---|
| 0x0101 | GPS L1 C/A (LNAV) | Recognized; parser unavailable |
| 0x0102 | GPS L2-CNAV | Not mapped |
| 0x0103 | GPS L5-CNAV | Not mapped |
| 0x0104 | GPS CNAV-2 (L1C) | Not mapped |
| 0x0201 | SBAS | Not mapped |
| 0x0301 | GLONASS L1 C/A | Not mapped |
| 0x0401 | QZSS L1 C/A | Not mapped |
| 0x0501 | BeiDou D1 | Recognized; parser unavailable |
| 0x0502 | BeiDou D2 | Not mapped |
| 0x0503 | BeiDou CNAV1 | Not mapped |
| 0x0504 | BeiDou CNAV2 | Not mapped |
| 0x0601 | Galileo I/NAV | Nominal parser implemented |
| 0x0602 | Galileo F/NAV | Not mapped |
| 0x0701 | NavIC L5 C/A (deprecated identifier) | Not mapped |
| 0x0702 | NavIC L5 | Not mapped |
| 0x0703 | NavIC L1 | Not mapped |

The Android HAL specifies the following important payload packings (MSB first). Byte counts below describe the Android callback envelope, not RF symbol counts.

| Format | Android payload representation |
|---|---|
| GPS L1 C/A, QZSS L1 C/A, BeiDou D1/D2, NavIC L5 | 10 × 30-bit words; 40 bytes; each 30-bit word occupies the low 30 bits of a 4-byte big-endian word |
| GLONASS L1 C/A | 85 bits per string including checksum; 11 bytes; trailing B86–B88 are padding |
| Galileo F/NAV | 238 bits per word; 30 bytes; trailing B239–B240 are padding |
| Galileo I/NAV | Two 114-bit page parts, 228 bits total; 29 bytes; trailing B229–B232 are padding |
| SBAS | 250 bits per block; 32 bytes; trailing B251–B256 are padding |
| BeiDou CNAV1 | Subframe 1: 14 bits / 2 bytes; subframe 2: 600 bits / 75 bytes; subframe 3: 264 bits / 33 bytes |
| BeiDou CNAV2 | 288 bits per subframe; 36 bytes |
| NavIC L1 | Subframe 1: 9 bits / 2 bytes; subframe 2: 600 bits / 75 bytes; subframe 3: 274 bits / 35 bytes |

For GPS CNAV/CNAV-2 and any type whose exact callback packing is not specified in the AIDL comment for the target Android release, inspect the matching Android API/HAL version and actual captured payload lengths before writing a parser. Do not infer a payload size from a different signal family.

Android metadata semantics:

- `svid` identifies the transmitting satellite within Android's constellation/SVID conventions.
- `messageId` and `submessageId` help assemble fragments, but their meaning varies by message type.
- Some message types also carry a more specific type/word ID inside the payload. Prefer the ICD-defined in-payload field when it is authoritative; retain both values and report disagreement.
- `status` is receiver-reported status. AOSP defines `PARITY_PASSED`, `PARITY_REBUILT` and `UNKNOWN`; preserve the raw value.
- The AIDL declares status as a bitfield. The current Horizon enum maps exact values 1 and 2. Review this mapping against the target HAL contract before changing it, and add tests for unknown/composite values rather than silently promoting them.

AOSP source for type IDs, metadata semantics and packed data layouts:  
https://android.googlesource.com/platform/hardware/interfaces/+/main/gnss/aidl/android/hardware/gnss/IGnssNavigationMessageCallback.aidl

## 5. Decoding methods by message family

### 5.1 GPS L1 C/A — LNAV

**Recommended first new complete decoder.** Horizon already derives GPS L1 C/A pseudorange diagnostics, so a qualified GPS broadcast ephemeris path is the most direct route to connecting raw timing, satellite clock/orbit and the isolated SPP/WLS solver.

Message structure:

- 50 bit/s navigation data.
- A 1,500-bit frame consists of five 300-bit subframes.
- Each subframe contains ten 30-bit words.
- The Android payload for one subframe is 40 bytes: ten big-endian 32-bit containers with two unused high bits per word.
- Subframes 1–3 carry the primary clock/ephemeris content. Subframes 4–5 carry page/subframe data such as almanac and other system information.

Decoder requirements:

1. Parse the Android 40-byte envelope without assuming that it is a byte-aligned 300-bit stream.
2. Extract each 30-bit word using the low 30 bits of its big-endian 32-bit container. Validate the two unused high bits according to the Android contract.
3. Preserve the raw 30-bit word. Decode TLM/HOW and the subframe identity only after structural checks.
4. Implement LNAV parity with the required previous-word D29*/D30* state. Handle data inversion controlled by D30* exactly as specified. A word's parity cannot be independently re-created if the required preceding state is absent; return an explicit state-unavailable result.
5. Keep Android receiver parity status separate from any Horizon-computed parity result. Do not treat `PARITY_REBUILT` as a fresh independent parity pass.
6. Extract subframes 1, 2 and 3 using the current applicable IS-GPS-200 revision and its revision notices. Enforce IODC/IODE consistency, satellite health, URA, fit interval, week/TOW bounds and required reserved/spare-field rules.
7. Assemble an ephemeris only when the required subframes belong to the same SVID and coherent issue-of-data set. Conflicting or incomplete words must produce an abstention.
8. Preserve GPST as the native time system. Week rollover resolution must use explicit, independently sourced bounds; do not infer an absolute week from the phone wall clock alone.

Do not use the six parity bits as if they were navigation data. Do not ignore D29*/D30* state. Do not accept a single subframe as a complete ephemeris. Do not label a parity-clean message as healthy or authenticated.

Normative references:

- IS-GPS-200N: https://www.gps.gov/interface-control-documents-icds-interface-specifications-iss
- Current GPS civil ICD revision notices listed on GPS.gov (including the June 2026 ISM-format update): same document register.
- ESA Navipedia overview: https://gssc.esa.int/navipedia/index.php/GPS_Navigation_Message

### 5.2 GPS L2-CNAV and L5-CNAV

Treat CNAV as a separate packet/message decoder, not a variation of the LNAV 30-bit-word parser.

Method:

- Validate preamble, message type, transmitter identity and the message's time-of-week field.
- Validate the 24-bit CRC using the exact polynomial, initialization, bit order and coverage defined by the applicable signal ICD.
- Decode message-type-specific fields only for message IDs defined by the current ICD.
- Assemble ephemeris message types by satellite, signal/time system and issue-of-data identifiers. Message transmission order is flexible; do not assume a fixed subframe sequence.
- Apply FEC only at the RF/symbol layer when the input still contains encoded symbols. The Android callback payload is already receiver-demodulated; verify what coding stages the target HAL has removed before implementing any further decoding.

References: IS-GPS-200 for L2 and IS-GPS-705 for L5, both linked from https://www.gps.gov/interface-control-documents-icds-interface-specifications-iss

### 5.3 GPS CNAV-2 / L1C

CNAV-2 has a different three-subframe structure. The RF signal path uses BCH for the TOI portion and LDPC/interleaving for the clock/ephemeris and variable-data subframes. Do not feed Android's delivered data through those encoders/decoders without first confirming the exact HAL representation.

Implement a dedicated parser with explicit subframe length, TOI, clock/ephemeris and variable-data contracts. Confirm the Android payload packing against the target AOSP/HAL revision and captured fixtures. Keep GPS L1 C/A and L1C signal identity distinct even though both occupy L1.

Reference: IS-GPS-800 and its current revision notices, linked from GPS.gov.

### 5.4 Galileo I/NAV

**Existing Horizon implementation.** Keep it isolated and extend only after reviewing Galileo OS SIS ICD v2.3.

Android delivers one page containing two 114-bit parts, even and odd, packed MSB-first into 29 bytes, with four trailing padding bits. The decoder must:

1. Check the exact 29-byte length and recorded-length equality.
2. Check padding and page-part/header consistency.
3. Read the word type from the in-payload field; do not rely solely on Android `submessageId`.
4. Distinguish nominal pages from alert pages.
5. Verify the ICD-defined CRC-24Q over the exact protected bit range before extracting protected CED fields.
6. Preserve receiver parity status and Horizon CRC result as separate evidence fields.
7. Decode typed word 1–4 fields with their exact signedness and binary scaling; keep IODnav attached to each word.
8. Assemble only matching session/SVID/IODnav words. Identical duplicates may be tolerated; a conflicting duplicate invalidates the candidate. Never carry words across sessions.
9. Keep word 5/6 GST timing association separate from the CED assembly. Their TOW values must agree; the week field and absolute epoch must remain explicit.
10. Resolve modulo GST week only with externally established, provenance-bearing epoch bounds.

The current decoder extracts nominal word type, IODnav and selected GST values. The CED decoder extracts words 1–4. The current 120-second association bucket is not an ephemeris fit interval. The current 7,200-second propagator reference-age limit is an internal diagnostic gate, not a broadcast validity guarantee.

Current Galileo I/NAV improvements include RedCED in word 16 and Reed–Solomon CED redundancy in words 17–20. These are separate message types/features; do not interpret them as nominal words 1–4. Add them only from the current v2.3 ICD and its relevant tables, with dedicated fixtures and tests.

References:

- In-force Galileo OS SIS ICD v2.3, December 2026: https://www.gsc-europa.eu/electronic-library/programme-reference-documents/galileo-in-force/open-service
- Galileo I/NAV improvements (RedCED, RS FEC2 and SSP): https://www.gsc-europa.eu/galileo/services/galileo-open-service/inav-improvements

### 5.5 Galileo F/NAV

F/NAV is not interchangeable with I/NAV. Android supplies a 238-bit word in a 30-byte MSB-first container. Create a dedicated F/NAV parser and fixture set from the current Galileo OS SIS ICD. Validate the F/NAV-specific word type, page/frame identity, CRC and field layout. Share low-level checked bit-reading utilities only; do not reuse I/NAV offsets or its 29-byte CRC routine.

### 5.6 BeiDou D1 and D2

Both legacy formats arrive as ten 30-bit words in a 40-byte Android payload, but **D1 and D2 are not interchangeable**.

- D1 is the 50-bit/s format used by B1I MEO/IGSO satellites. Its superframe/frame/subframe/page structure and BCH/interleaving rules must be implemented from the B1I ICD.
- D2 is the 500-bit/s format used by B1I GEO satellites. Its transmission hierarchy and BCH/interleaving differ from D1.
- The first word and remaining words have different coding treatment. Do not treat all ten words as a single GPS-like LNAV frame.
- Preserve BDT explicitly. Convert to GPST/GST only through a documented, versioned offset model with uncertainty and provenance.

Horizon currently recognizes D1 but has no field decoder for it. Add D2 as a separate format only when its own parser and tests are ready.

### 5.7 BeiDou B-CNAV1 / B-CNAV2

These modern message families need dedicated parsers and code paths:

- B-CNAV1 has different subframe payload sizes (14, 600 and 264 bits in the Android HAL envelope).
- B-CNAV2 has 288 data bits per subframe in the Android HAL envelope.
- The B1C/B2a/B2b signal-to-message mapping is defined by the corresponding BDS signal ICDs; do not infer signal identity from SVID alone.
- Confirm whether the target HAL has removed channel coding/interleaving before applying logical-message CRC or field extraction.
- Preserve BDT and all issue-of-data identifiers.

BDS OS signal documentation distinguishes B-CNAV1, B-CNAV2, B-CNAV3, D1 and D2. A D1 decoder must not be presented as general BeiDou message support.

References:

- China Satellite Navigation Office, BDS OS documentation: https://www.beidou.gov.cn/xt/gfxz/
- B1I ICD documents: https://en.beidou.gov.cn/SYSTEMS/ICD/

### 5.8 GLONASS L1 C/A

Android delivers an 85-bit string including checksum in an 11-byte, MSB-first container; the trailing three bits are padding. Each string is two seconds long.

Implement a GLONASS-specific parser:

- Validate the string number and Hamming-code/check-bit structure.
- Preserve the GLONASS time marks and native GLONASS time fields.
- Parse immediate ephemeris/time data separately from non-immediate almanac data.
- Retain frequency-channel identity when available; GLONASS FDMA signal identity must not be guessed from SVID.
- Convert GLONASS time and PZ-90 coordinates explicitly; do not silently treat GLONASS time as UTC or its frame as WGS-84/GTRF.
- Assemble the required strings and reject inconsistent time/issue sets.

Android HAL identifies the legacy GLONASS L1 C/A representation and cites GLONASS ICD edition 5.1. Verify the exact ICD edition and applicable modern updates before claiming full current-system coverage.

Reference: https://www.use-snip.com/kb/wp-content/uploads/2016/03/ICD_GLONASS_5.1_2008_en.pdf

### 5.9 SBAS

Android delivers a 250-bit message in 32 bytes, MSB first. Decode SBAS message type and validate the 24-bit message CRC as defined by the applicable SBAS standards. Keep message types distinct: satellite masks, fast corrections, long-term corrections, ionosphere corrections, integrity and service/provider messages have different identities and applicability rules.

Before any correction is applied, validate provider/system identity, satellite mask, IOD relationships, issue/time tags, update interval, timeout, health and applicable service region. A received SBAS message is not evidence that the Android provider used SBAS corrections in its location fix.

### 5.10 QZSS

The currently listed Android HAL type is QZSS L1 C/A, which uses the corresponding LNAV-style envelope. Reuse GPS LNAV low-level code only after checking QZSS-specific ICD requirements and message semantics. Keep QZSS SVID/system identity and time/bias parameters separate from GPS.

Do not infer that Android's QZSS L1 C/A type also exposes QZSS L1C/CNAV2 or L5/CNAV. Those are distinct signal/message families and need explicit Android type support and separate ICD-backed parsers.

QZSS also operates a navigation-message authentication service. CRC/parity validation must never be reported as cryptographic authentication. Authentication requires the relevant service data, trust anchors/public keys and verification protocol.

References:

- QZSS PNT signal and navigation-message specifications: https://qzss.go.jp/en/technical/download/
- QZSS Signal Authentication Service: https://qzss.go.jp/en/overview/notices/qznma_240401.html

### 5.11 NavIC L5 and L1

Keep NavIC L5 and L1 separate:

- The legacy L5 callback is represented in the Android 10 × 30-bit / 40-byte layout.
- NavIC L1 has distinct subframe payload sizes (9, 600 and 274 bits) in the Android HAL contract.
- Implement time origin, week rollover, message IDs, parity/FEC and field scaling from the correct L5/S or L1 ICD.
- Preserve NavIC system time; do not substitute GPST or UTC without an explicit conversion and uncertainty.

References:

- ISRO NavIC signal-in-space ICD register: https://www.isro.gov.in/SatelliteNavigationServices.html
- NavIC L5/S SIS ICD v1.1 and L1 SPS ICD v1.0 are linked from that page.

## 6. Required Horizon decoder architecture

Keep the decoding path pure, bounded and evidence-preserving.

### 6.1 Suggested pipeline

`GNSS_NAVIGATION_MESSAGE raw row`  
→ bounded payload parser  
→ Android format registry  
→ format-specific envelope parser  
→ receiver-status + format-specific integrity checks  
→ typed decoded message  
→ bounded per-session/SVID/IOD assembler  
→ ephemeris qualification  
→ signal/time-system corrections  
→ satellite clock and state at transmit epoch  
→ diagnostic SPP input  
→ independently validated PVT integration

Each arrow is a separate acceptance gate. A parser must not directly publish a location fix.

### 6.2 Typed boundaries

Keep these concepts distinct in Kotlin models:

- **Raw fragment:** exact original Android metadata and bytes, source observation ID, session ID, sequence and receipt monotonic timestamp.
- **Format identity:** Android type, constellation, signal/band and ICD revision.
- **Receiver status:** exact Android status value and its interpretation.
- **Decoder integrity:** format-specific CRC/parity/Hamming/BCH result, coverage and algorithm version.
- **Decoded page/word:** message identity, word/page type, issue-of-data and decoded fields with bit ranges and scale.
- **Assembly result:** complete/incomplete/conflicted/stale candidate and exact source fragment IDs.
- **Ephemeris candidate:** all raw decoded parameters, native time system, reference epoch, health/accuracy metadata, issue values, fit/age fields and provenance.
- **Qualified ephemeris:** explicit pass/fail/unknown results for each required qualification gate.
- **Satellite state:** coordinate frame, epoch/time system, clock correction, signal-specific group delay treatment, units and source ephemeris identity.

Do not use one boolean such as `valid` to represent receiver parity, CRC, assembly completeness, satellite health, ephemeris age, authentication and orbit qualification.

### 6.3 Bit-reader rules

Implement a small, tested MSB-first bit reader with:

- explicit payload bit length;
- checked range arithmetic before every read;
- unsigned and two's-complement signed extraction;
- zero-based internal bit offsets, with documented conversion to ICD bit numbering;
- no read beyond the declared logical payload (padding is not data);
- explicit field scaling, units and reserved-value handling;
- deterministic behavior on malformed, truncated and oversized arrays.

Use integer/long extraction for raw fields. Convert to floating point only when applying the ICD scale. Preserve the original integer field and scale exponent in the decoded evidence.

### 6.4 Assembly keys and conflict policy

At minimum, assembly must be partitioned by:

`(sessionId, navigationFormat, svid, signalIdentity, issueOfData, referenceEpoch)`

Add frequency channel or other identity dimensions when the format requires them.

Rules:

- Never merge records across sessions, SVIDs, Android message types or signal identities.
- Accept out-of-order arrival when message identity and native timing permit it.
- Treat Android `messageId`/`submessageId` as helper indices, not a universal ordering key.
- Identical duplicates may be recorded and ignored for field replacement.
- Conflicting duplicate fields invalidate the affected assembly bucket.
- Incomplete buckets remain incomplete; do not fill absent words from older sessions or unrelated IODs.
- Bound input rows, bucket count, payload bytes and retention time. Surface truncation counts.
- A monotonic collection window is not a broadcast validity interval.

## 7. Ephemeris qualification and satellite-state requirements

A message that parses successfully is only a decoded message. Before an ephemeris is eligible for satellite-state computation, validate all format-specific conditions, including:

1. **Identity:** transmitter SVID agrees with embedded identity fields where present.
2. **Issue coherence:** IOD/IODE/IODC/IODnav and equivalent fields are coherent across all required words/pages.
3. **Integrity:** receiver status and format-specific parity/CRC/check bits satisfy the declared acceptance policy.
4. **Health:** broadcast health and signal health are explicitly interpreted; unknown health is not healthy.
5. **Accuracy:** URA/SISA or equivalent indices are decoded with the correct lookup/scaling and retain unavailable states.
6. **Time:** native week/TOW and reference epochs are valid; rollover is resolved only with explicit provenance-bearing bounds.
7. **Age/fit:** toe/toc, fit flags, update interval, message age and constellation-specific validity are checked from the ICD.
8. **Signal biases:** signal-specific group delay/BGD/TGD/ISC corrections are not omitted, double-applied or borrowed across signals.
9. **Clock model:** polynomial reference epoch, relativistic correction and clock sign convention are unit-tested against independent vectors.
10. **Orbit model:** Keplerian/harmonic terms, Earth rotation, frame, Earth constants and time system follow that constellation's ICD.
11. **Uncertainty:** source uncertainties and unmodelled terms remain explicit. Do not manufacture a covariance or infer position accuracy from a decoder pass.

The final satellite state must be evaluated at the **signal transmit time**, not blindly at the receive/callback time. The transmit-time estimate, satellite clock correction and Earth-rotation treatment must use one documented sign/frame/time convention.

For multi-constellation PVT, first convert each system's time and signal biases to the chosen estimator model, then introduce explicit inter-system clock-bias states. A solver accepting multiple constellation codes does not prove that the inputs are physically time-aligned.

CRC/parity are error-detection/correction evidence, not cryptographic source authentication. Where an authentication service exists (for example QZSS SAS or Galileo OSNMA), it requires its own independent implementation and trust-root/key lifecycle.

## 8. Implementation order for Horizon

Do not attempt every constellation at once. Deliver one end-to-end, independently testable format before expanding.

### P0 — Freeze and audit the current baseline

- Confirm the exact working branch and commit before editing.
- Review the Galileo I/NAV parser/CRC/CED offsets against the current Galileo OS SIS ICD v2.3.
- Review the Android type/status mapping and capture fixtures on the target Android version.
- Confirm whether the current receiver status mapping is valid for the target device/HAL, including unknown and composite status values.
- Preserve all current raw navigation observations and existing export behavior.
- Do not change Room schema or live acquisition unless the contract demonstrably requires it.

### P1 — Complete GPS L1 C/A LNAV

- Add a dedicated GPS LNAV parser behind the format registry.
- Implement 30-bit word extraction and D29*/D30* parity state exactly.
- Decode TLM/HOW, subframe IDs and the subframe 1–3 clock/ephemeris fields.
- Assemble only coherent IODC/IODE sets.
- Add health, URA, fit, week/TOW and age gates.
- Use public, legally redistributable fixed vectors and compare against an independent implementation/reference.
- Keep output diagnostic until satellite clock and ECEF state are independently checked.

### P2 — Qualify the current Galileo path

- Reconcile issue 2.2 implementation references with the current v2.3 ICD.
- Add v2.3 regression vectors for nominal I/NAV pages, CRC, alert pages, words 1–6, invalid ranges, RedCED and RS-FEC2 where applicable.
- Add a complete qualification matrix for health, SISA, BGD, absolute GST, signal identity and time conversion.
- Independently compare broadcast-derived state/clock against matched reference products with frame/clock datum aligned.
- Keep unsupported new words explicitly unsupported until exact field mapping and vectors are available.

### P3 — Add BeiDou D1, then D2

- Implement D1 and D2 independently from their current signal ICDs.
- Verify BCH and interleaving behavior at the Android delivered-data layer.
- Add BDT epoch and week handling.
- Enforce GEO/MEO/IGSO and signal mapping only from supported evidence, never SVID guesses.

### P4 — Add the remaining formats as separate decoders

Suggested order after P1–P3: GLONASS L1 C/A, SBAS, Galileo F/NAV, GPS L2/L5 CNAV, GPS CNAV-2, BeiDou CNAV1/CNAV2, QZSS extensions and NavIC L5/L1. Reorder only when actual handset capture coverage or a defined engineering use case justifies it.

Each family must ship with a format-specific parser, tests, current ICD reference, fixture provenance and explicit unsupported-field behavior.

## 9. Test and verification requirements

### 9.1 Parser tests

For every format:

- exact nominal length and one-byte-short/one-byte-long inputs;
- padding-bit behavior;
- MSB-first bit order and cross-byte field boundaries;
- signed, unsigned, zero, maximum and reserved values;
- unknown message/page/word IDs;
- invalid preamble/header and malformed metadata;
- checksum/parity pass, mismatch, unknown and rebuilt status;
- single-bit corruption in protected and unprotected regions;
- integer overflow and non-finite scale boundaries.

### 9.2 Assembly tests

- in-order and out-of-order delivery;
- missing fragments;
- identical duplicates;
- conflicting duplicates;
- cross-session and cross-SVID isolation;
- cross-format/signal isolation;
- IOD change during assembly;
- week rollover and time-system boundaries;
- expired collection window;
- deterministic row/bucket/byte caps and visible truncation;
- monotonic timestamp regressions and missing timestamps.

### 9.3 Ephemeris and propagation tests

- official ICD examples and public reference vectors;
- independent field-by-field expected values;
- toe/toc week boundary;
- valid and invalid health/URA/SISA values;
- IOD mismatch and age/fit rejection;
- signal group delay and clock sign;
- Kepler equation convergence and harmonic corrections;
- ECEF/GTRF/PZ-90 frame expectations as appropriate;
- reference state at toe and at toe ± a bounded interval;
- clock and position comparison against independent products with aligned time/frame/clock datum.

A second implementation is useful for independent comparison, but agreement between two implementations is not ground truth. Record the reference version, input source, licenses, data epoch and comparison method.

### 9.4 Acceptance ladder

Use separate statuses:

1. `RAW_CAPTURED`
2. `FORMAT_RECOGNIZED`
3. `STRUCTURE_PARSED`
4. `INTEGRITY_CHECKED`
5. `MESSAGE_ASSEMBLED`
6. `EPHEMERIS_QUALIFIED`
7. `SATELLITE_STATE_COMPUTED`
8. `SATELLITE_STATE_INDEPENDENTLY_VALIDATED`
9. `PVT_INPUT_ELIGIBLE)
10. `PVT_INDEPENDENTLY_VALIDATED)

A gate may also be `INCOMPLETE`, `UNAVAILABLE`, `UNSUPPORTED`, `CONFLICTED`, `REJECTED` or `UNVERIFIED`. Never collapse unknown into pass or zero.

### 9.5 Required engineering receipts

For each implementation slice, report:

- exact repository branch and base/head commit;
- files changed and reason for each;
- supported Android type IDs and payload lengths;
- ICD title, issue/revision, table/section and access date;
- fixture provenance and independent expected values;
- parser/assembly/qualification tests with counts and results;
- build/lint/test commands and actual exit status;
- unsupported cases and known limitations;
- proof that raw acquisition, Room data, export parity and existing Galileo behavior remain unchanged where not in scope.

Do not claim a build, device test, external comparison or accuracy result unless its command/artifact/measurement was actually observed.

## 10. Instructions for an implementation agent

Work only in the requested GNSS decoder scope. Follow this order:

1. **INSPECT:** read the current branch, source files, tests, data contracts, API reference and existing Galileo checkpoint documents. Do not work from an old default-branch snapshot if the active working branch is newer.
2. **REPORT:** list actual mapped types, actual decoders, call sites, test coverage and unverified assumptions. Distinguish the Android-demodulated callback path from an SDR/raw-IQ path.
3. **PLAN:** select one message format and state the exact ICD revision, envelope layout, integrity rule, bit fields, assembly identity and acceptance gate before coding.
4. **IMPLEMENT:** add the smallest pure-Kotlin parser and typed result required. Keep Android, Room, UI and live PVT integration out of the bit parser. Preserve raw payloads and provenance.
5. **TEST:** add deterministic fixtures before claiming correctness. Include malformed, truncated, parity/CRC failure, unknown, missing, duplicate, conflict and rollover cases.
6. **COMPARE:** compare decoded fields against an independent decoder and/or official vectors. Record disagreements; do not tune offsets merely to fit a single capture.
7. **VERIFY:** run focused tests, the complete relevant JVM suite, build/lint and repository quality gates. Inspect the final diff and check for unrelated changes.
8. **DOCUMENT:** update API/data-contract/traceability/status documents only when the implementation or public data contract actually changes. Do not describe design candidates as implemented.
9. **STOP:** do not connect to live PVT, change acquisition or migrate Room as part of a parser-only task unless a separately reviewed dependency requires it.

No broad refactor, dependency addition, guessed SVID identity, wall-clock-derived week, silent correction, network service, remote ephemeris injection, or fabricated test evidence is permitted.

## 11. Normative and technical references

Use the current in-force ICD/IS for the exact signal. Secondary tutorials are explanatory only.

- **Android GNSS HAL navigation-message contract:** https://android.googlesource.com/platform/hardware/interfaces/+/main/gnss/aidl/android/hardware/gnss/IGnssNavigationMessageCallback.aidl
- **Android GnssNavigationMessage API:** https://developer.android.com/reference/android/location/GnssNavigationMessage
- **GPS ICD/IS register:** https://www.gps.gov/interface-control-documents-icds-interface-specifications-iss
- **Galileo current in-force OS SIS ICD:** https://www.gsc-europa.eu/electronic-library/programme-reference-documents/galileo-in-force/open-service
- **Galileo I/NAV improvements:** https://www.gsc-europa.eu/galileo/services/galileo-open-service/inav-improvements
- **BeiDou official ICD register:** https://en.beidou.gov.cn/SYSTEMS/ICD/
- **BeiDou Open Service Performance Standard:** https://www.beidou.gov.cn/xt/gfxz/202105/P020210526216231136238.pdf
- **GLONASS ICD edition 5.1 reference:** https://www.use-snip.com/kb/wp-content/uploads/2016/03/ICD_GLONASS_5.1_2008_en.pdf
- **QZSS technical specifications:** https://qzss.go.jp/en/technical/download/
- **QZSS Signal Authentication Service notice:** https://qzss.go.jp/en/overview/notices/qznma_240401.html
- **NavIC official SIS ICD register:** https://www.isro.gov.in/SatelliteNavigationServices.html
- **ESA Navipedia — data demodulation and processing:** https://gssc.esa.int/navipedia/index.php/Data_Demodulation_and_Processing
- **ESA Navipedia — GPS navigation message:** https://gssc.esa.int/navipedia/index.php/GPS_Navigation_Message

This document is a source-bound implementation guide. The repository's code and test receipts—not the existence of this document—determine what Horizon has implemented or validated.
