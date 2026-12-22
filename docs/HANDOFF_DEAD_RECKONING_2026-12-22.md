# Horizon | Dead reckoning and connected hardware | 2026-12-22

## Scope and reproducibility

Hive workspace `D:\HorizonBorn\Appsource`, branch `feature/gnss-gst-week-resolution`, parent `f9b8cf2ff2ea289ca866bf25a63241d066c81286`. Review the local changes with `git -c core.fsmonitor=false status -sb --untracked-files=all` and `git -c core.fsmonitor=false diff`. The two validation scripts and this record are new files. No push, device installation, training or firmware update.

The Samsung SM-A075F (API 37) had `horizon.observatory.v2.debug` 2.0.0-alpha.2, code 3. Installed APK SHA-256 `f821abae8ed30d7d1933e7f62799dcdf0a9836b32c705dcc87cfddb2d933da0c` was unchanged on recheck. Its exact source revision is unknown. Historical device observations and checks on the rebuilt code are separate evidence.

## What ran

The original Internal Log panel queries the 200 newest system and error records per session. This audit used all retained observation rows on temporary, local, read-only SQLite snapshots including WAL, checked file size and modification metadata during transfer, ran quick_check, then removed the copies. No raw tracks, coordinates, serials or session IDs are included here.

| Evidence | Result |
|---|---|
| HorizonResilienceRuntime updates | 2,102 across 10 sessions |
| GNSS_FIX rows | 5,450 |
| Events labelled COASTING_ESTIMATE | 198 |
| Explicit SHORT_HORIZON_ESTIMATE objects | 163 in 4 sessions, 73 distinct same-session anchors |
| Reason records | 5 MAX_AGE_EXCEEDED, deduplicated by the runtime |
| Age from original fix | 5.008 to 19.599 s, median 7.240 s |
| Reported horizontal uncertainty | 15.08 to 127.33 m, median 25.56 m |
| Time from measurement to writer ingress | Median 0.624 s, max 11.895 s, 273 over 5 s |
| FULL_GNSS updates before first time-admitted fix | 36 |
| Nearest same-session GPS fix within 500 ms recorded later | 155 of 163 |
| Horizontal separation on the 155 pairs | Median 9.92 m, maximum 191.28 m |

All 163 records identify CONSTANT_VELOCITY_COASTING_V1_PROVISIONAL. 158 had course, five held zero speed without course. For each, the reconstructed travel distance and growth formula agreed with stored results within 0.000001 m under the same spherical assumptions. All respected the 20 s and 150 m limits when generated. This checks internal consistency only. The comparison GPS comes from the same receiver, is offset by up to 500 ms and lacks independent truth. The separation cannot be used as absolute error or a calibrated confidence interval.

The triggering callback was acceleration for 122 estimates. The other triggers were GNSS fix (15), raw measurement (10), status (5), clock (4), light (3), navigation message (3), cellular info (1). These callbacks advance evaluation time. The algorithm projects the last admitted GNSS fix using speed and course, without integrating IMU or calling HMNE. Internal Log records a candidate before a separate publication gate. No count of successful external deliveries can be inferred.

## Engineering changes

- Shared source, freshness and ordering validation across observed publication and anchor admission. Explicit non-mock direct GNSS required. Retained raw evidence stays unchanged.
- Partial initial state, no full-fix claim from status alone. Healthy consecutive fixes and dwell drive recovery after loss. Startup status is distinct from active fixes.
- Finite policy and motion checks, nanosecond bounds and overflow prevention, heading requirements under acceleration, stable tangent projection near poles.
- New coasting snapshots carry the original anchor time. The v2 provider checks expiry from that anchor even when queried without a new callback. Legacy snapshots without the field still use snapshot age. Added expiry and redaction tests.
- Internal Log counts actual estimate objects and rejection records separately. It labels the method, reports uncertainty and shows original fix age on new events. The summary omits coordinates. Raw exports may contain location data.
- GNSS payload now captures callback time, and optional bearing and speed accuracies. The runtime still measures freshness at serialized ingress. See [Android Location](https://developer.android.com/reference/android/location/Location) for same-boot clocks and optional measurement flags.

## Build and verification

Run in PowerShell from the workspace with JDK 17 and the installed SDK.

```powershell
.\gradlew.bat --offline --console=plain --max-workers=3 :app:testPrimaryDebugUnitTest :app:assemblePrimaryDebug :app:lintPrimaryDebug :neural-lab:testDebugUnitTest :neural-lab-contracts:test :orbitcore-bridge:testDebugUnitTest
python -IB scripts/validation/smoke_coasting_a07.py
python -IB scripts/validation/audit_coasting.py <path-to-private-consistent-db-copy>
.\tools\CHECK_REPOSITORY_QUALITY.ps1
git -c core.fsmonitor=false diff --check
```

The first overlapping build compiled the old main classes and newer anchor tests. A full rerun after changes settled succeeded. App 805 (3 skipped in Sgp4ReferenceVectorTest), Neural Lab 15, contracts 4, OrbitCore bridge 13. Total 837, passed 834, failed 0, skipped 3. The 159 resilience and formatter cases passed. Android lint 0 errors, 42 warnings and 4 hints. Repository consistency and whitespace checks passed.

APK `app\build\outputs\apk\primary\debug\app-primary-debug.apk` is 12,975,164 bytes, debug v2 signature verified. SHA-256 `24cdd7a19dee7e9f728d28af888e0abad5d9e79bc79f6e2c9be5b8ebbd521a5d`. Standalone ART smoke used this APK temporarily on the handset. Synthetic startup, mock, stale, ten projections, range, expiry at 20 s plus 1 ns, log redaction and recovery passed. Temporary DEX and APK were removed. The installed UI and live acquisition path were not exercised with the new build.

## Parallel checks and remaining work

Six roles covered numerics, runtime, log presentation, hardware, host neural checks and Android API review. The lead performed the database audit, publication expiry, timing instrumentation, build, handset checks and integration.

On COM10 the CP210x link delivered four CRC-valid heartbeats five seconds apart. After one HELLO timeout, the next bounded probe drained old input and received CAPABILITIES and three correct PONG echoes. Reported firmware 1.0, CPU 240 MHz, flash 4,194,304 bytes, AP enabled and 128-byte payload. Only board to Hive serial is verified. Exact module, Android OTG, Wi-Fi and Bluetooth end-to-end remain open. No reset command or flash. The HMNE seed-1 fixture matched all 65,536 saved logits on Hive. The original FP32 and INT8 training sources were absent in inspected trees. The signed -128 input case exceeded the old 127-based layer bound by 99 without int32 overflow. Keep fixture evidence separate from board learning.

Next field run should compare source to callback and callback to serialized ingress with identical workloads and permissions, including screen-off and high sensor load. Re-run the aggregate audit, monitor queue drops and verify the in-app summary on a populated session. Do not equate delayed fixes with RF loss. Retain the five-second freshness limit during diagnosis. Compare against an independent time-aligned trajectory before any accuracy claims. Check session restart and reboot separately because monotonic clocks reset. Recovery should also be exercised with missing speed, poor accuracy and prolonged outages. A silent stream cannot drive new runtime state transitions.

For rollback preserve the device installation. Revert only this review's identified hunks after checking for subsequent edits. No database migration or firmware rollback is needed.

## Current checkpoint (2026-12-22)
Historical results above remain unchanged. Current deployment, wireless compile evidence, open gates and next actions: https://github.com/Vice13th/Horizon/tree/feature/independent-wireless/docs/HANDOFF_WIRELESS_STAGE1_2026-12-22.md (local file: D:\HorizonBorn\Appsource\docs\HANDOFF_WIRELESS_STAGE1_2026-12-22.md). Branch publication not yet performed; use local file. Wireless candidate compiled, not flashed; BLE/Android wireless pending.
