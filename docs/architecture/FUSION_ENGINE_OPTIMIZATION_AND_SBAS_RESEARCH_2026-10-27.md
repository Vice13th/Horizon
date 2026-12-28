# Fusion Engine Optimization and Navigation Companion — Research & Engineering Record

**Date:** 2026-10-27
**Branch:** `feat/fusion-lab-2026-10-25`
**Status:** Implemented; JVM tests and debug assembly passed; device UI smoke passed. Overlay permission/runtime above a third-party navigation app remains unverified.

## Executive summary

The existing Fusion engine is a deterministic evidence-analysis stage, not yet a full physical-state sensor fusion estimator. It extracts allowlisted numeric features, checks event-time comparability, creates bounded temporal associations, and screens robust single-feature deviations. It intentionally abstains from causal claims and does not replace the platform GNSS fix. Its main performance protection is a sliding-window association sweep and a hard cap of 500 rendered associations. UI analysis runs on `Dispatchers.Default` and is only recomputed for the Fusion section; the screen reads a bounded recent-observation window instead of loading all history.

This change adds an explicit application-facing `FusionEnginePort`, a status-only optional overlay hosted by the existing location foreground service, a geodesic distance calculation for manually supplied reference coordinates, and an SBAS-visibility diagnostic that explicitly does not claim SBAS corrections were applied.

## Findings from code inspection

1. `FusionAnalysisEngine` is deterministic and pure with respect to Android services. It does not estimate a fused position or infer causal relations.
2. The service already supports an explicit user-requested Location Continuity mode. It starts a location foreground service with a persistent notification; it cannot force other apps to consume Horizon data or overcome RF interference.
3. GNSS status observations serialize satellite `constellationType`, `svid`, and `usedInFix`. Android's SBAS constellation code is 2. These fields can support a visibility/usage diagnostic, not a correction-application receipt.
4. `SppWlsBaseline` accepts pre-derived pseudoranges and satellite ECEF coordinates. The current pipeline has partial navigation-message header diagnostics, but still lacks full broadcast-frame decoding, qualified ephemeris, satellite-state propagation, an SBAS correction-message decoder/application path, and independent ground-truth replay. See [GNSS navigation-message decoder reference](GNSS_NAVIGATION_MESSAGE_DECODER_REFERENCE.md) for the diagnostic-only boundary.
5. The current UI supports manual/imported coordinate context. The app cannot inspect another app's private live location state. Google Maps coordinates must be supplied by the user (for example, by copying a displayed coordinate); this is a reference comparison, not a Google Maps API cross-check.
6. No coordinate telemetry is sent remotely. This pass does not introduce a remote monitoring endpoint, account, or automatic location sharing.

## Implemented change set

### Fusion core boundary

- Added `FusionEnginePort` and `DefaultFusionEnginePort`.
- The main UI now invokes the core through the port, giving future background workers or replay adapters a stable dependency boundary.
- The interface preserves the existing typed `FusionAnalysisSnapshot` contract.

### Status-only navigation overlay

- Added `NavigationStatusOverlay`, hosted by the existing `ObservatoryService`.
- Uses Android `TYPE_APPLICATION_OVERLAY` and the user-controlled `SYSTEM_ALERT_WINDOW` special-access setting.
- UI action is opt-in and requires Location Continuity to be enabled; the service only displays it for an active continuity session.
- Displays service/navigation state only, never latitude/longitude, and is dismissible by tapping.
- Overlay is removed when explicitly disabled or when the service is destroyed.
- Android applications can prevent third-party overlays; system policy, OEM battery management, permissions, and process death can still interrupt it. This is not guaranteed to appear above every navigation application.

### Reference-coordinate comparison

- Added a validated haversine distance helper and unit tests.
- Fusion Lab can compare the current observed GNSS coordinate with a manually supplied reference coordinate (such as a coordinate copied from Google Maps).
- The display labels the result as horizontal separation, retains the observed fix's reported uncertainty separately, and states that a manual reference is not independent truth.
- No direct access to Google Maps' private live fix is attempted. No remote transmission is implemented.

### SBAS visibility diagnostic

- Fusion analysis inspects the latest `GNSS_STATUS` payload for `constellationType=2`.
- Reports the number of SBAS satellites visible and how many the Android platform marks as used in its fix.
- The finding carries explicit limitations: it does not prove correction messages were decoded or applied, and the SBAS correction/integrity pipeline is not connected to the SPP solver.

## Research basis and constraints

### Android foreground services and overlay windows

- Android foreground-service location type documentation: https://developer.android.com/develop/background-work/services/fgs/service-types
- Background-start restrictions: https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start
- Foreground-service changes for recent Android versions: https://developer.android.com/develop/background-work/services/fgs/changes
- Overlay window API context: https://developer.android.com/reference/android/content/ContextWrapper
- Overlay security behavior: https://developer.android.com/security/fraud-prevention/activities

Design implications: start from an explicit visible user action; retain a foreground notification for long-running location; honor permission and system restrictions; do not promise process survival or universal overlay visibility. Overlay permission is sensitive and must be user-granted.

### GNSS / SBAS

- Android raw GNSS measurements: https://developer.android.com/develop/sensors-and-location/sensors/gnss
- Android `GnssStatus` reference: https://developer.android.com/reference/android/location/GnssStatus
- ESA GNSS Science Support Centre, SBAS fundamentals: https://gssc.esa.int/navipedia/index.php/SBAS_Fundamentals
- ICAO DFMC SBAS standards material: https://www.icao.int/sites/default/files/sp-files/airnavigation/Documents/NSP5_Report%20on%20Agenda%20Item%202.APPENDIX%20A2%20-%20DFMC%20SBAS%20SARPS%20Part%20B.pdf
- Google GNSSLogger reference format/code: https://github.com/google/gps-measurement-tools

SBAS is not a Boolean flag that can be switched on in the estimator. A defensible implementation needs supported SBAS signal/message decoding, message type and issue-of-data validation, satellite mask matching, time-valid fast corrections and long-term orbit/clock corrections, ionospheric grid interpolation and slant mapping where applicable, tropospheric modeling, correction uncertainty/integrity bounds (UDRE/GIVE or applicable modern equivalents), and a coverage/service-area policy. Stale, unavailable, or integrity-invalid corrections must cause explicit abstention. A satellite's presence in `GnssStatus` does not supply these correction values.

### Google Maps and reference validation

- Google Fused Location Provider overview: https://developers.google.com/location-context/fused-location-provider
- Google Smartphone Decimeter Challenge data: https://www.kaggle.com/competitions/google-smartphone-decimeter-challenge/data

A Google Maps visual fix is not independent ground truth, and the Maps app does not provide this app with a public API for reading its private live position. Suitable verification is a manually entered reference with known provenance or a published ground-truth trace with a documented datum/time alignment. Do not label platform-reported accuracy as actual position error.

## Wolfram computational check

Wolfram Language was used for a synthetic weighted least-squares sanity check of a four-state model. For a known synthetic state `{4.2, -2.1, 1.3, 25.0}`, a six-observation linearized design system recovered the same state to floating-point precision and residual RMS of approximately `1.1e-14` in the synthetic, noiseless example. The diagonal formal standard deviations for the chosen geometry/weights were approximately `{1.94, 2.79, 18.45, 12.65}` in model units. This illustrates that formal uncertainty depends strongly on geometry and weighting; the test is not a real satellite ephemeris solution and does not establish receiver accuracy. A symbolic condition-number expression was returned unevaluated in the first Wolfram result, so no numeric condition-number claim is made.

## Verification plan / release gates

1. Build and run Fusion unit tests, new coordinate-distance tests, and bridge tests.
2. Confirm SBAS finding count and limitation text on synthetic GNSS status input.
3. Run app debug assembly and `git diff --check`.
4. Inspect merged manifest and compiled APK permissions.
5. If all gates pass, install on the authorized test phone and perform UI smoke tests. Do not grant overlay permission or start live recording/scans without a separate explicit user action.
6. Treat actual device overlay behavior as unverified until a user explicitly enables it on-device. The app should remain idle after build validation.
7. Keep the intermittent SQLite connection-pool stall in `ExportEngineAgcRoundTripInstrumentedTest` from the prior checkpoint open; this pass does not resolve it.

## Not implemented / explicit limits

- No remote location monitoring, auto-upload, or silent coordinate transmission.
- No programmatic extraction of Google Maps' private location.
- No SBAS correction-message decoder or correction injection into WLS.
- No claim of improved horizontal accuracy, safety integrity, satellite lock guarantee, or immunity to interference.
- No live Wi-Fi/BLE scan or recording was started by this change.
- No commit, push, or merge was performed.


## Current continuation references — 2026-10-30

For current status, read `state.md` first. The active phase plan is `docs/HORIZON_EXECUTION_ROADMAP_2026-10-30.md`; source retrieval and re-read instructions are in `docs/research/HORIZON_RESEARCH_INDEX_2026-10-30.md`; the first proposed code correction is `docs/superpowers/specs/2026-10-30-gps-signal-identity-design.md`. Update `state.md`, `docs/verification/EXECUTION_LOG_2026-10-30.md` and `docs/VERIFICATION_MATRIX_CURRENT.md` after every task. Historical receipts in this file remain historical and must not be treated as fresh verification.



## Current state and research cross-reference — 2026-10-30
Read `../../state.md` first, then `../research/HORIZON_RESEARCH_INDEX.md` and the current execution roadmap. Fusion remains an evidence/diagnostics stage; do not feed its indicators into SPP weighting until target-device truth-backed calibration closes the relevant gate.
