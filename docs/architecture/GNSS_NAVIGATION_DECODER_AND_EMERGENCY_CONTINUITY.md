# GNSS navigation-message diagnostics and emergency continuity

**Source scope:** Horizon Observatory 2.0.0-alpha.2 source tree, GNSS decoder / sky presentation / emergency-continuity changes reviewed 2026-12-28.
**Status:** Implemented, deliberately partial. This document describes the code currently in this repository; it is not a GNSS navigation-data decoding certification, PVT qualification, or device acceptance report.

## 1. Scope and non-goals

This change set adds three distinct observability capabilities:

1. A richer observed-satellite sky plot, including slower automatic presentation rotation, direct user orbit interaction, a bounded evidence readout, and an expanded 3D sphere.
2. A separate Signal Spectrum panel that presents receiver-reported per-satellite C/N0 and fix-use state. It is not rendered inside the sky sphere.
3. A navigation-message decoder panel and portable Markdown report for Android navigation-message callbacks, plus bounded service diagnostics and a service-owned emergency step-continuity process.

These capabilities do not complete the raw-GNSS-to-PVT chain. The decoder does not produce ephemeris, satellite clock corrections, satellite position, a navigation solution, or a new location fix. Diagnostic callbacks are explicitly isolated from navigation-state decisions. Emergency dead reckoning reports relative displacement only.

Unrelated design proposals are outside this source scope and are not represented as Horizon app features in this change.

## 2. Runtime component map

| Concern | Current implementation |
|---|---|
| Observed sky plot and interaction | `ui/SkyDome3D.kt`, `ui/MainActivity.kt`, `ui/SkyPlotFullscreenDialog.kt` |
| Fullscreen sky receiver summaries/charts | `SkyPlotScienceData` in `live/ObservedSkyState.kt`, rendered by `SkyPlotFullscreenDialog.kt` |
| Sky plot evidence readout | `SkyPlotEvidenceReadout` in `ui/MainActivity.kt` |
| Reported C/N0 bars and constellation filter | `ui/SignalSpectrumPanel.kt` |
| Live navigation-message panel | `ui/NavDecoderPanel.kt` |
| Header decoder and report adapter | `resilience/ConstellationNavDecoder.kt` |
| Runtime-only decoder diagnostic assessment | `resilience/ResilienceRuntime.kt` |
| Per-session diagnostic event cap and summary | `NavigationMessageDiagnosticsLedger`, owned by `ObservatoryService` |
| Safe in-app log projection | `resilience/InternalLogDetailsFormatter.kt` |
| Portable Markdown report model/export | `export/NavigationMessageDocument.kt` |
| Save/share operations | `export/NavigationMessageDocumentActions.kt`, UI wrapper in `ui/NavigationMessageDocumentActions.kt` |
| Relative step continuity | `resilience/EmergencyDeadReckoningProcess.kt`, `resilience/PedestrianDeadReckoning.kt` |

The sky panel, live callback panel, service diagnostic path, portable report, and emergency continuity service have different ownership and trust boundaries. Their outputs must not be merged into a single inferred navigation state.

## 3. Sky plot and Signal Spectrum presentation

### 3.1 Sky plot

The expanded sky plot uses observed azimuth/elevation data to place satellite markers. The expanded 3D sphere adds elevation contours and cardinal/intercardinal labels, visual emphasis for the horizon and selected marker, and touch selection. Drag/pan and pinch zoom are handled as user interaction; automatic rotation is slowed to approximately one revolution per 12 seconds and pauses while the user is interacting. A double tap restores the default view.

The companion evidence readout reports receiver-observed quantities: geometry counts, above-horizon count, excluded geometry count, receiver-reported fix-use flags, and C/N0/elevation min/median/max where finite values are available. The fullscreen action is available from the compact overview and the GNSS page. It provides 3D and 2D modes; the 3D dome supports drag orbit, pinch zoom and double-tap reset, while the 2D mode is a fixed plan view. A close action returns to the originating screen. The per-satellite list shows constellation/SVID, azimuth, elevation, C/N0 and fix-use state.

The fullscreen receiver-data panel reports visible, used-in-fix, not-marked and unknown-use counts, geometry exclusions, finite C/N0/elevation min/median/max, and descriptive C/N0/elevation histograms. It also reports positive-sample median C/N0 per constellation, with positive and reported-zero sample counts shown separately. Zero values do not enter that median; a constellation with no positive sample shows the median as unavailable. These summaries describe one receiver observation snapshot and do not estimate DOP, covariance, fix accuracy or signal quality.

Interpretation rules:

- `USED` means the receiver marked the satellite as used in its fix; it is not a Horizon integrity decision.
- `NOT MARKED` means the receiver did not mark it as used.
- `UNKNOWN` means the receiver did not report the use flag.
- C/N0 is receiver-reported signal telemetry; it is not a calibrated multipath, interference or position-accuracy measurement.
- Sky-plot geometry is not a DOP, covariance, protection level or independent position estimate.
- No predicted orbit positions are substituted into this observed sky plot.

### 3.2 Separate Signal Spectrum panel

`SignalSpectrumPanel` is a separate panel below the expanded sky plot. It groups observed satellite C/N0 values by constellation, supports a constellation filter, displays per-satellite bars, and exposes details when a bar is selected. A white cap marks the receiver's `usedInFix == true` state. Missing C/N0 remains missing; it is not replaced with zero.

No signal spectrum is drawn inside the 3D sphere. The separate panel is the only Signal Spectrum presentation in this change set.

## 4. Android navigation-message capture and decoder panel

`NavDecoderPanel` registers an Android `GnssNavigationMessage.Callback` while the panel is composed and unregisters it on disposal. It keeps at most the most recent 500 callback entries in its local UI buffer. This is a bounded presentation/report window, not a complete or lossless receiver-message archive.

Each entry records the callback-reported constellation/type, SVID, message and submessage identifiers, Android receiver parity status, shallow decoded fields, and the callback receipt timestamp. The report labels this timestamp **Callback receipt (UTC)**. It is when Horizon received the Android callback, not the satellite message epoch or the time represented by decoded navigation fields.

The panel may be unavailable because of device/API support, permission, or callback registration failure. Many devices do not expose navigation messages consistently. No absence of callbacks is interpreted as absence of satellites.

## 5. Decoder coverage and explicit limitations

The decoder dispatches on Android `GnssNavigationMessage.type`. The current supported behavior is intentionally shallow:

| Android type | Displayed result | Local validation / limitation |
|---|---|---|
| GPS L1 C/A (`0x0101`) | TLM preamble, HOW subframe and TOW fields when the checks pass | TLM preamble and HOW parity only; this is a partial/local HOW check, not complete subframe parity validation |
| GPS L2 CNAV (`0x0102`) | Preamble, message type and TOW header fields | Header extraction only; no full CNAV decoding |
| GPS L5 CNAV (`0x0103`) | Preamble, message type and TOW header fields | Header extraction only; no full CNAV decoding |
| SBAS L1 (`0x0201`) | Preamble and message type | Header extraction only; synthetic fixture coverage is not official-ICD known-answer validation |
| GLONASS L1 (`0x0301`) | String header number | The full 85-bit string is not decoded |
| QZSS L1 C/A (`0x0401`) | Same limited TLM/HOW path as GPS L1 C/A | Partial/local check only |
| BeiDou D1 (`0x0501`) | Explicit unsupported status | D1 frame layout is not decoded |
| BeiDou D2 (`0x0502`) | Explicit unsupported status | D2 frame layout is not decoded; no shared D1/D2 layout is assumed |
| Galileo I/NAV (`0x0601`) | Word type; WN/TOW header fields for word type 5; alert-page indication | Page parts are not assembled across callbacks; extracted fields are not a validated navigation solution |
| Galileo F/NAV (`0x0602`) | Page type | Header-only extraction |
| NavIC legacy L5 C/A (`0x0701`, Android `TYPE_IRN_L5CA`) | Subframe and TOWC header fields | Header-only extraction; display label distinguishes it from newer NavIC L5 |
| GPS L1C CNAV-2 (`0x0104`), BeiDou CNAV-1 (`0x0503`), BeiDou CNAV-2 (`0x0504`), NavIC L5 (`0x0702`), NavIC L1 (`0x0703`), unknown types | Explicit unsupported status | No fields are inferred |

The built-in coverage notes additionally state that ephemeris, satellite clock corrections, health, almanac, ionosphere and UTC parameters are not decoded. Galileo I/NAV parts are not assembled across callbacks. Synthetic unit fixtures exercise GPS L1 C/A, GPS L2/L5 CNAV, SBAS, QZSS, GLONASS, Galileo I/NAV/F/NAV and NavIC L5 C/A header branches. They are code-path/bit-field tests, not official-ICD known-answer vectors or receiver-captured message conformance tests.

For exact Android type IDs, bit offsets, minimum byte guards, field scaling, parser statuses, bounds, privacy/export split and promotion gates, see [GNSS navigation-message decoder reference](GNSS_NAVIGATION_MESSAGE_DECODER_REFERENCE.md).

Short, empty, missing, malformed, oversized, and unsupported payloads are represented explicitly as unavailable, missing, malformed or unsupported. The decoder does not fill absent bits or silently promote incomplete frames into valid navigation data.

## 6. Receiver parity versus local decoder checks

Android's receiver parity status is preserved as receiver-reported metadata:

- `PASSED`: Android reported `STATUS_PARITY_PASSED`.
- `REBUILT`: Android reported `STATUS_PARITY_REBUILT`.
- `UNKNOWN`: the callback did not report either recognized status.

That status is not an independent Horizon parity validation. The GPS L1 C/A local check is a separate partial check of the TLM preamble and HOW parity. Other constellations do not inherit that check. UI labels, diagnostics, reports and documentation must keep receiver parity and Horizon's local decode status separate.

## 7. Navigation-state isolation and diagnostic persistence

For `GNSS_NAVIGATION_MESSAGE`, `ResilienceRuntime.accept` calls `ConstellationNavDecoder.diagnosePayload`, retains the resulting diagnostic assessment, and returns without creating a `ResilienceRuntimeUpdate`. It does not update the accepted PVT timestamp, produce a fix, or advance navigation decisions. Regression tests compare the subsequent navigation outputs with and without an intervening navigation-message observation.

The service can persist a bounded diagnostic detail event and a per-session summary. `NavigationMessageDiagnosticsLedger`:

- caps detailed decoder diagnostic events at 128 per session;
- continues counting observed messages and suppressed detail events;
- stores low-cardinality receiver-parity and local-validation counters;
- emits a session summary with `navigationImpact = NONE` and `influence = DIAGNOSTICS_ONLY`;
- does not copy raw navigation bytes, base64 payloads, coordinates or raw measurement values into diagnostic details.

The diagnostic detail record is an assessment of an acquisition row; the original observation remains the evidence record. Summary counters are not a signal-quality or navigation-integrity score.

## 8. Internal Log privacy and formatting

The in-app Internal Log is a bounded projection of selected persisted events, not a logcat mirror and not a raw-payload viewer. `InternalLogDetailsFormatter` has an 800-character output limit, up to 8 display fields, and a per-value limit of 120 characters. It uses event-specific allowlists for resilience transitions, decoder summaries and decoded header fields. Error messages and arbitrary event details are not echoed.

The log display intentionally excludes latitude/longitude/altitude and raw navigation bytes/base64. It may show public navigation metadata such as signal label and satellite SVID. This projection does not sanitize independent session archives or externally saved decoder reports; inspect the export path appropriate to the user's intended sharing boundary.

## 9. Portable Markdown navigation report

The navigation-message report is separate from the bounded session ZIP export:

- The UI report includes the entries retained in the panel's rolling buffer (maximum 500).
- Save uses Android's document picker and writes UTF-8 Markdown to the user-selected destination.
- Share writes a temporary Markdown file beneath the app cache share directory and grants read-only access through AndroidX `FileProvider`.
- The report includes generation time, message count, callback receipt time, constellation, SVID, Android type, message identifiers, receiver parity status, decoder status, decoded fields, raw navigation data as hexadecimal, and the decoder coverage/limitation notes.
- Missing metadata is printed as `NOT AVAILABLE`; it is not fabricated.
- Receiver parity is explicitly described as receiver-reported, not independent validation.

Raw navigation bytes are intentionally present in this user-requested portable diagnostic report when available. They are not copied into the in-app Internal Log diagnostic summaries. Users should treat a shared Markdown report as a raw navigation-data export and share it accordingly.

The normal session exporter has a different purpose: its LOGS section includes the bounded service decoder summary and permitted detail counts. It does not replace the standalone navigation report and does not upgrade the session archive into a complete receiver-message decode.

## 10. Emergency step dead reckoning

### 10.1 Ownership and phase transitions

`EmergencyDeadReckoningProcess` is owned by `ObservatoryService`. It is not a standalone UI tracker and is not the old PDR panel. Its phases are:

~~~mermaid
stateDiagram-v2
    [*] --> OFF
    OFF --> ARMED: emergency continuity enabled
    ARMED --> TRACKING: GNSS_LOST or COASTING_ESTIMATE + step sensor available
    ARMED --> STEP_SENSOR_UNAVAILABLE: GNSS loss + no usable step sensor
    TRACKING --> ARMED: GNSS recovers
    STEP_SENSOR_UNAVAILABLE --> ARMED: GNSS recovers
    ARMED --> OFF: emergency continuity disabled
    TRACKING --> OFF: emergency continuity disabled
    STEP_SENSOR_UNAVAILABLE --> OFF: emergency continuity disabled
~~~

Tracking requires both explicit emergency-continuity enablement and a runtime navigation state of GNSS loss/coasting, plus a supported step detector/counter. The service re-arms when the GNSS-loss condition ends. State transitions reset the relative track. A missing step sensor or missing permission does not disable ordinary GNSS continuity.

### 10.2 Sensors, heading and relative displacement

- Step input is Android `TYPE_STEP_DETECTOR` or `TYPE_STEP_COUNTER`; a step counter's first callback establishes a baseline.
- Android 10/API 29 and later requires `ACTIVITY_RECOGNITION` runtime permission for step-sensor access. The app requests it when the user enables emergency continuity. Denial or unavailable hardware is reported explicitly.
- Heading is derived from `TYPE_ROTATION_VECTOR` using `PoseMath`. The heading reference is magnetic north unless a separate explicit declination correction has been applied; this PDR path does not claim true-north calibration.
- A heading older than 2 seconds is considered stale. Steps with missing/invalid/stale heading are counted but left unlocated; no direction is guessed.
- The assumed default stride is 0.70 m and the configurable range is 0.40–1.20 m. This is an uncalibrated model parameter, not a measured personal stride or accuracy bound.
- The retained track history is capped at 600 points. Per-sample step deltas are capped to a maximum of 50 to reject implausible callback jumps.

The PDR output is relative ENU displacement from a reset origin. It has no latitude/longitude fields, does not update the location provider, does not publish a location fix, and does not feed a PVT solution. The displayed distance is not an accuracy estimate; stride, heading, sensor availability and accumulated drift are uncalibrated.

## 11. Verification mapping

| Contract | Representative tests |
|---|---|
| Decoder field extraction and constellation limitations | `NavDecoderPanelTest` |
| Receiver parity/local validation separation, event cap, privacy and state isolation | `NavigationMessageDiagnosticsTest` |
| Internal Log allowlists, size bounds and redaction | `InternalLogDetailsFormatterTest` |
| Portable report fields, unavailable data and Markdown escaping | `NavigationMessageDocumentExporterTest` |
| Relative ENU step behavior, missing heading, bounded track and stride validation | `PedestrianDeadReckoningTest` |
| Emergency enable/GNSS-loss gating, sensor handling, stale heading and reset behavior | `EmergencyDeadReckoningProcessTest` |
| LOGS session-report decoder summary | `ReportExporterTest.logsReportSummarizesBoundedNavigationDecoderDiagnostics` |

A passing unit test validates only the asserted code contract. It does not establish support across Android OEMs, complete callback delivery, official-ICD decoder conformance, calibrated heading/stride, indoor or outdoor position accuracy, dead-reckoning endurance, or a connected raw-GNSS-to-PVT solution.

## 12. Source and related references

- [System architecture](SYSTEM_ARCHITECTURE.md)
- [Data contracts](../DATA_CONTRACTS.md)
- [State machines and protocols](../STATE_MACHINES.md)
- [API reference](../API_REFERENCE.md)
- [Capability status and limitations](../STATUS_AND_LIMITATIONS.md)
- [Bounded session export](../EXPORT_PIPELINE.md)
- Android [GNSS measurement and navigation APIs](https://developer.android.com/develop/sensors-and-location/sensors/gnss)
- Android [ACTIVITY_RECOGNITION permission](https://developer.android.com/reference/android/Manifest.permission#ACTIVITY_RECOGNITION)
- Android [FileProvider](https://developer.android.com/reference/androidx/core/content/FileProvider)
