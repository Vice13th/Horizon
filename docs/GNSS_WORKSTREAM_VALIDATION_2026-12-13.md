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
| Smoke session | `68eeca77-41be-4dfc-91b6-d3a821e3b0b7` |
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
