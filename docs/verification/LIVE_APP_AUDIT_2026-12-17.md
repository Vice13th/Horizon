# Live application audit — 2026-12-17

> **Historical scope:** this audit predates session-reliability commit `2a4b0570f10b6548ac4fd1658b04c765f08298f8`. It records the earlier global 512-row window and does not verify the later per-type panel projection, pending-STOP handling, or same-session empty-refresh retention. See [the post-change verification receipt](SESSION_RELIABILITY_FIX_2026-12-17.md).

## Result

A foreground session was started from Overview at 15:50:00 and explicitly stopped at 15:55:34 device-local time on a Samsung SM-A075F running Android 17 / API 37. The elapsed capture was **334 seconds** and the app reached `COMPLETED` with **44,171 persisted observations**. The Export Center subsequently reported the session package `READY`. No raw archive, coordinates, or measurement payloads were copied to this repository.

The user-reported GNSS Health naming defect was reproduced: constellation summaries showed labels such as `Android constellation 1`, and freshness rows used codes such as `C1/6`. Both now display human-readable constellation names. Unknown Android codes remain explicitly unmapped with their numeric code.

## Periodic UI data check

GNSS Health was sampled 21 times during a 258-second interval while the foreground session remained `RECORDING`. No sampled screen had empty signal and tracking data. Normal samples showed approximately 68–86 C/N0 measurements and 54–56 latest correlated satellite rows. One sample at elapsed 115 seconds fell to 23 C/N0 samples and 6 latest correlated rows, with 0 marked used-in-fix; the next sample 13 seconds later showed 72 C/N0 samples and 55 correlated rows. The displayed evidence therefore fluctuated and briefly shrank substantially, but the claim that all data disappears every few seconds was **not reproduced in the sampled UI**. Sampling overhead made intervals about 12–13 seconds; shorter flickers cannot be excluded. These observations do not identify whether the reduction came from receiver callback delivery, callback rejection, the bounded analysis window, or snapshot refresh.

## GNSS Health and control review

- Session controls: `CREATE SESSION` started acquisition; `STOP` stopped it; status advanced from `RECORDING` to `COMPLETED`.
- Final signal snapshot: C/N0 average 12.82 dB-Hz across 105 samples; AGC level 6.00 dB, min=max, 33 event-level samples.
- Tracking snapshot: 55 latest correlated rows, 8 marked used-in-fix, with the flag known for all 55.
- Constellations observed in the window: GPS, SBAS, GLONASS, BeiDou and Galileo. The UI showed numeric Android types instead of names before the fix.
- Latest candidate indicators: C/N0, AGC, clock drift and ADR all reported insufficient continuous history. The visible candidate window spanned only about 11 seconds and 12 epochs; ADR had 11 valid intervals against a 20-interval minimum. No integrity conclusion was established.
- Freshness alternated between `FRESH` and `STALE` around the source refresh interval during recording. Once closed, the UI correctly changed these to `RECORDED · AGE NOT VERIFIED`.
- Fusion telemetry was unavailable because Fusion was disabled and no committed result existed. No independent PVT or surveyed reference was used.

## Finalized callback accounting

| Stream | Callbacks / rows attempted | Accepted and enqueued | Rejected |
|---|---:|---:|---:|
| GNSS raw measurements | 331 callbacks / 3,522 rows | 1,948 | 1,574 (44.69%) |
| GNSS clock | 331 | 331 | 0 |
| GNSS status | 331 | 220 | 111 (33.53%) |
| GNSS navigation | 123 callbacks | Not shown in this counter view | Not shown |
| GNSS antenna | 0 callbacks | 0 | 0 |

The counters were finalized and complete. Rejections are material evidence loss before persistence; `countsComplete=true` means the counters were finalized, not that acquisition was lossless. The app-reported export `READY` status and completed lifecycle are not independent scientific validation.

At the time of this pre-fix capture, the post-close Export Center showed its latest 512-row global UI window as non-contiguous and not integrity-clean, as expected for a suffix whose sequence does not begin at one; that view explicitly distinguishes its bounded window from full-session verification. It reported 46 source-time regressions in that window. This describes the older global-suffix behavior and must not be read as the current per-type panel window. The package was not saved to shared storage or independently unpacked and re-verified outside the app, so no standalone ZIP/SQLite/hash result is claimed here.

## Section smoke audit

Primary routes were opened: Overview, GNSS Observatory, Fusion, Sessions and Engine Control Center. Available utility screens opened: System & Capabilities, Cellular, Sensors, Timeline, Diagnostics, Export, Internal Log, Antenna, GNSS Health & Controls, Tutorial & User Guide, Permissions & Battery, and Microcontroller Link. Science Hub, Neural Lab and Orbital Systems also rendered during navigation. No app crash was observed during this read-only screen audit.

| Area | Device observation |
|---|---|
| Overview | Completed state and recorded sky rendered; 55 satellites were shown after stop. Orientation was unavailable because this phone has no rotation-vector sensor. |
| GNSS | Current-window signal, tracking, pseudorange diagnostic and evidence-limit sections rendered. Values are window-bounded and are not independent accuracy evidence. |
| Fusion | Disabled / degraded; no committed snapshot. This is an explicit no-result state. |
| Sessions / export | Completed session and 44,171 persisted-row count displayed; export flow reported `READY`. |
| Engine Control Center | Dependency catalog rendered integrated/idle states and explained that validation does not execute engines. |
| Cellular | No serving-cell RSRP/history in the loaded window; shown as unavailable. |
| Sensors / timeline | Sensor view showed 423 rows in its 512-observation window; timeline capped its display at 100 rows. |
| Diagnostics / internal log | Diagnostics showed zero sequence gaps in the displayed window and 46 source-time regressions; internal log displayed four events. These are window-local counts. |
| Antenna | No `GnssAntennaInfo` observation; antenna hardware characteristics remain unavailable. |
| Permissions | Fine and coarse location were shown as granted. |
| Microcontroller Link | No supported CP210x device was found; no physical USB/ESP32 exchange was tested. |
| Orbit / Neural Lab | Orbit catalog displayed 32 stored element sets and stated that opening it does not access the network. Neural Lab showed local CSV intake; no file was selected or imported. |
| About / external links | External destinations were not tested. |

This is a live UI and capture smoke audit, not exhaustive interaction testing of every control, radio provider, external link, export destination, or hardware path. Cellular availability, antenna metadata, receiver orientation, Fusion output, and independent navigation truth remain unverified on this run. Raw measurements and location-bearing exports remain on the device.

## Change and focused verification

`SkyDomeStyle.constellationName` now maps Android constellation codes to GPS, SBAS, GLONASS, QZSS, BeiDou, Galileo, and IRNSS / NavIC; unknown codes return an explicit `Unmapped constellation (Android type N)` label. GNSS Health applies it to both summary labels and satellite freshness rows.

`SkyDomeStyleTest` passed: **4 tests, 0 failures, 0 errors, 0 skipped**. The app Kotlin compile completed. The Primary Debug APK was rebuilt and installed after the change; SHA-256 `47E6152168DED68BD739D08D90DC8606F07034C43F697F67E342B998D392BB3B`, package `horizon.observatory.v2.debug`, versionCode 3 / `2.0.0-alpha.2`. ADB UI inspection of the installed app displayed GPS, SBAS, GLONASS, BeiDou and Galileo names in the constellation summary and GPS labels in freshness rows. No second live capture was run after installation.
