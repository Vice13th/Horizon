# GNSS workstream and handset validation receipt - 2026-12-13

## Snapshot identity

| Item | Value |
|---|---|
| Repository | `Vice13th/Horizon` |
| Published PR | [#5 - Resolve Galileo broadcast week using explicit GST epoch bounds](https://github.com/Vice13th/Horizon/pull/5) |
| PR state | Open, draft, not merged |
| Verified runtime source commit | `c706b00b03e3ad51c0e6470625b2b68ee062bbf0` |
| Topic branch | `feature/gnss-gst-week-resolution` |
| Runtime package | `horizon.observatory.v2.debug`, version `2.0.0-alpha.2` / versionCode 3 |
| APK path | `app/build/outputs/apk/primary/debug/app-primary-debug.apk` |
| APK SHA-256 | `6675D0CDECC02AD932635AB48F6B845197AD3DB1530AF42BA40CD869799D0F78` |

This receipt supersedes earlier publication/device-state statements in the GST handoff for the source revision above. The dated GST resolver and handset investigation records remain historical evidence and are not rewritten.

## Work delivered

- **Raw identity discovery:** added a pure Android constellation/SVID registry, stable unknown labels, conservative unverified GLONASS frequency-channel hints, activity classification and immutable unknown-signal summaries. No mapping is inferred from carrier frequency.
- **Navigation callback telemetry:** added session/type/SVID aggregates, observed word-type counts and arrival-rate summaries. Receiver-reported parity and calculated Galileo CRC remain separate; this is not a completeness or authentication result.
- **Diagnostic SPP input seam:** added explicit frame, time-scale, epoch-age, source-provenance, uncertainty and duplicate checks before numerical solving. The bridge currently accepts one constellation and returns diagnostic/unverified results; it is not connected to live session analysis.
- **Galileo geometry and sequence diagnostics:** added reference-week broadcast-derived ECEF-to-ENU geometry, range/angles, unavailable range-rate, and callback-order IOD/time discontinuity findings. No absolute GST conversion, real-capture validation, or PVT integration is claimed.
- **Multi-constellation WLS:** the numerical solver now estimates three position states plus one receiver-clock state per raw constellation code, with `3 + K` minimum observations and explicit redundancy reporting. This does not convert time systems or prove mixed-system physical compatibility.
- Updated API, data-contract, numerical, status/limitations, traceability, execution-plan, glossary, build/validation and project documentation. The A07 verifier now accepts the target model on API 36 or newer.

## Automated verification

| Gate | Result |
|---|---|
| App JVM unit tests | 776 tests; 773 passed, 3 skipped, 0 failures |
| OrbitCore bridge tests | 13 tests; 13 passed |
| Neural Lab contracts tests | 4 tests; 4 passed |
| Neural Lab module tests | 15 tests; 15 passed |
| Combined JVM total | 808 tests; 805 passed, 3 skipped, 0 failures |
| `:propagation-contract:test` | `NO-SOURCE`; excluded from the test total |
| `:app:assemblePrimaryDebug` | Passed |
| `:app:lintPrimaryDebug` | Passed; 53 warnings, 4 hints, 0 errors |
| Repository quality | Passed; 0 failures and 0 warnings |
| `git diff --check` | Passed |
| GitHub Actions | Both `canonical-app` checks passed for the code-bearing PR revision; check the linked PR for the latest documentation-only head |

Gradle 8.11.1 deprecation and Android SDK XML compatibility warnings were non-fatal. The lint warnings/hints are counts for this repository snapshot, not an assertion that all findings were introduced by this change.

## Physical-device acquisition smoke test

| Item | Evidence |
|---|---|
| Device | Samsung SM-A075F / Galaxy A07 |
| Android | 17 / API 37 |
| Install | `adb install -r`; no uninstall and no app-data clear |
| Session interval | 2026-12-13 04:25:19 to 04:26:06 device-local log/UI time |
| Session result | Entered `RECORDING`, then finalized as `COMPLETED` |
| App acquisition health | `gnss=AVAILABLE`, `cellular=AVAILABLE`, `acquisitionRunning=true`; sampled HorizonHealth observation count increased from 2,546 to 2,892 before stop |
| Android GNSS provider | 11 SVs reported across GPS, GLONASS, Galileo and BeiDou; 10 reported used in the sampled provider event |
| Crash/race scan | No app fatal exception, low-memory signature, or illegal/concurrent session-transition signature observed in the sampled logs |

The observation count in `HorizonHealth` is not a GNSS-only count or an exact persisted-row total for this session. This was a short acquisition/lifecycle smoke test, not an outdoor controlled RF test, positioning-accuracy test, or validation of the newly isolated diagnostic modules on-device. A successful provider fix is not asserted.

## Limits and remaining gates

- Identity registry, navigation telemetry, diagnostic SPP bridge and Galileo ECEF/ENU calculator remain isolated from live UI, session persistence, fusion and export.
- The diagnostic SPP bridge does not convert GST/GPST/BDT/UTC or derive pseudoranges. Multi-clock WLS remains a numerical model only; it does not qualify input timing or signal biases.
- Real distributable Galileo captures, independent decoder/reference comparison, absolute GST epoch bounds, GGTO and receiver timing uncertainty remain open.
- RINEX serialization, ESP32 summary framing, surveyed truth, raw-GNSS-to-PVT integration, and operational positioning qualification remain open.
- The handset smoke test verifies acquisition availability and session lifecycle only. It does not establish accuracy, integrity, RF coverage or universal device behavior.

## Related documentation

- [GST technical handoff](HANDOFF_GST_WEEK_RESOLUTION_2026-12-13.md)
- [Five-workstream execution plan](HORIZON_MASTER_PROMPT_EXECUTION_PLAN.md)
- [Capability status and limitations](STATUS_AND_LIMITATIONS.md)
- [Build and validation guide](BUILD_AND_VALIDATION.md)
- [API reference](API_REFERENCE.md)

## Follow-up standalone handset acquisition

A separate UI-started session was run on the Samsung SM-A075F / Android 17 (API 37) with no external board connected. The debug app reached `RECORDING`, reported GNSS acquisition available, and finalized as `COMPLETED` after approximately 73 seconds. The persisted session contained 947 `GNSS_RAW_MEASUREMENT`, 71 `GNSS_CLOCK`, 71 `GNSS_STATUS`, 99 `GNSS_NAVIGATION_MESSAGE`, and 58 `GNSS_FIX` rows. The last sampled Android status row carried 55 SV entries, of which 17 were marked used by the provider.

Raw measurement rows in this sample represented GPS L1 C/A, SBAS L1, GLONASS L1, BeiDou B1, and Galileo E1 signals. Carrier/code observations and average C/N0 varied by system and signal, and are retained as receiver-reported evidence rather than calibrated signal quality. These counts establish that this phone/build produced persisted multi-constellation callbacks during this sample; they do not establish navigation-message completeness, independently verified GST, a valid app-computed PVT, accuracy, integrity, or surveyed truth. The session identifier and ADB serial are intentionally omitted.

The connected Android instrumentation suite completed 42 test cases on this handset with 0 failures and 2 migration cases skipped. The added exporter cleanup fault-injection tests also passed when run as a focused two-test instrumentation task. These tests cover app persistence/export behavior, not RF completeness or physical USB/board behavior; the latter remains deferred from the current standalone-app scope.

## Final UI and decision-log handset validation

The final debug APK was installed over the existing package without clearing app data. A 76-second phone-native session was started from the app and finalized as `COMPLETED`; no external board was connected. Room contained 6,240 observations: 1,382 raw GNSS measurements, 76 clock rows, 76 status rows, 122 navigation messages, 72 fixes, 37 system events, and sensor/cellular rows. Raw measurement rows covered GPS (335), GLONASS (255), BeiDou (579), and Galileo (213). Receiver-reported AGC was present on all 1,382 raw measurement rows; median reported C/N0 was 20.01 dB-Hz. These are capture-specific observations, not calibrated RF quality or positioning-accuracy results.

The revised Internal Log displayed all 37 persisted system/error events independently of the 512-row analysis window. Its bounded summary contained 35 resilience updates (25 `FULL_GNSS`, 10 `GNSS_DEGRADED`; 25 `NORMAL`, 10 `DEGRADED`), four recorded transitions, and trust actions (`DOWN_WEIGHT` 25, `REJECT` 2) with the top persisted reasons `LOW_FRESHNESS`, `LOW_SIGNALSTABILITY`, and `LOW_TEMPORALCONTINUITY` (two occurrences each). These are counts of recorded decisions and do not establish why a state changed or prove a causal relationship.

On-device UI checks confirmed the 2D observed azimuth/elevation plot and the expanded 3D observed-sky dialog open successfully. The focused Room instrumentation class passed all five tests, including retention of decision events outside the latest-512 observation window and the event-count cap. Focused formatter/GNSS-model JVM tests, Android test compilation, debug APK assembly, and `git diff --check` passed. No fatal app exception appeared in the sampled runtime log. This remains a short acquisition/UI smoke test, not a controlled RF, PVT, or accuracy validation.

## Follow-up Fusion/Neural Observatory build and install (2026-12-13)

The follow-up integrated build passed the combined JVM gate: 821 tests total (818 passed, 3 skipped, 0 failures/errors) across the app (789), OrbitCore bridge (13), Neural Lab contracts (4), and Neural Lab (15). `:propagation-contract:test` was `NO-SOURCE`. The debug APK assembled successfully.

| Item | Result |
|---|---|
| APK path | `app/build/outputs/apk/primary/debug/app-primary-debug.apk` |
| Package/version | `horizon.observatory.v2.debug`, `2.0.0-alpha.2` / versionCode 3 |
| APK size | 12,875,931 bytes |
| SHA-256 | `DE7489CBF6CB3A2E243069BCA7455FB3B4ADB35711B322F712A050CB9A4C8491` |
| Target | Samsung SM-A075F, Android 17 / API 37 |
| Install | `adb install -r` succeeded; existing app data was preserved |
| Launch | `MainActivity` resumed and the app process remained present |
| Process logs | No `FATAL EXCEPTION`, fatal signal, or `AndroidRuntime` signature for the launched process |
| Removed permission | `ACCESS_LOCATION_EXTRA_COMMANDS` absent from APK manifest and installed package |
| Focused instrumentation | `ExportEngineFailureCleanupInstrumentedTest`: 2 tests passed on SM-A075F / Android 17 |

For a final-build acquisition smoke check, foreground fine/coarse location permissions were granted on the handset for the requested test. A short phone-native session showed 115 raw GNSS rows, 115 exact clock matches, 30 derived GPS L1 C/A pseudoranges and 85 abstentions; six clock events were observed, and stopping finalized the session as `COMPLETED`. The session identifier and ADB serial are omitted.

This is bounded acquisition/finalization evidence only. It does not establish callback completeness, RF performance, independent truth, PVT accuracy, GST qualification, or neural inference. The APK remains a development build. See the [Fusion/Neural handoff](HANDOFF_FUSION_NEURAL_OBSERVATORY_2026-12-13.md) for prioritized remaining work.

## Final-build Fusion workspace smoke

On the same handset and installed debug build, the operator manually connected the in-process Fusion engine with no external board. The dashboard committed a `PARTIAL` result for its 512-observation analysis window, with three source summaries, 386 features and three findings. The finding inspector showed evidence/limitation explanations; an integrity finding reported the temporal-association output cap and 6,299 omitted pairs. The Neural Lab intake panel explicitly labels CSV import as local/read-only and says imported aggregates are kept separate from the live Fusion window. No CSV was selected or imported because no user-provided test file was available.

This confirms the on-device route and bounded committed-result display only. It does not validate association quality, model readiness/accuracy, positioning or scientific correctness. The app UI and handoff require a follow-up check that large association output leaves the rest of the workspace usable.

## Latest bounded-topology source and install receipt

The topology implementation is commit `99ce85807356f3b49cf57f7a13101a22a1ff0c64`; the latest published PR #5 head at this receipt is the later documentation-only snapshot `f655efecc5be675d39b7345e521ca812a3816382` on `feature/gnss-gst-week-resolution` (PR remains draft). Both `canonical-app` checks passed for the implementation and documentation snapshot. Fusion topology presentation uses the existing 12-edge display limit and reports total retained edges, omitted-for-display edges, and engine-capped edges separately. Model tests verify that limiting the topology projection does not truncate multimodal evidence or alter export input.

| Item | Result |
|---|---|
| Focused suite | `FusionDashboardPanelModelsTest`: 10 tests, 0 failures/errors |
| Debug assembly | `:app:assemblePrimaryDebug` passed |
| Android lint | `:app:lintPrimaryDebug` passed; 52 warnings, 4 hints, 0 errors |
| APK size / SHA-256 | 12,875,931 bytes / `D2B3A42424104F872708BA1B7FB34AEEA221440B4EE4FCB35EC6F5BA6F5FC6C7` |
| Install and launch | `adb install -r` and app launch succeeded on SM-A075F / Android 17 (API 37); existing app data preserved and process present |
| Populated topology UI | Not re-verified on device after this change: the latest launch had no committed Fusion snapshot. The preceding 6,299 engine-omission observation is from the earlier build and is not evidence for the updated rendering. |
| CI | Both `canonical-app` checks passed for code commit `99ce858` and documentation-only snapshot `f655efe` |

This follow-up is a presentation bound, not a reduction in retained evidence, an analysis-engine cap change, or scientific qualification.

## Complete handoff

For the full feature inventory, verification boundary, local package expectations, remaining gates and continuation checklist, see [Complete engineering handoff](HANDOFF_COMPLETE_2026-12-13.md).
