# GST week resolution checkpoint - 2026-12-12

## Scope and evidence
Base: 1bc17455054ac56d43599b80555e7269a6f200d3, feature/galileo-inav-word-decoder, clean local and remote match. PR #4 is open, draft, mergeable, three successful checks at base. PR #3 head 100f4712bb10ae9f422ae97bf10b936720b0cbf4 is an ancestor of base; neither PR merged or closed. New isolated branch: feature/gnss-gst-week-resolution.
Seven referenced Notion records retrieved, including replay/CRC, assembly, decoder, backpressure, profile, audit and agent workflow. They document earlier revisions and are historical evidence. Protected worktrees not modified. Hive online; adb devices returned no devices.
JDK 17.0.20.1, Python 3.12.10, wrapper Gradle 8.11.1. No dependency changes.

## P0.1a: bounded absolute GST week resolver
Galileo OS SIS ICD issue 2.3 (December 2026), section 5.1.2, table 72, pp. 66-67, accessed 2026-12-12: https://www.gsc-europa.eu/sites/default/files/sites/all/files/Galileo_OS_SIS_ICD_in_force.pdf
WN is modulo 4096; TOW 0..604799 s. Epoch is 13 seconds before 1999-08-22 00:00 UTC. Era length 2,477,260,800 seconds. This is the broadcast integer epoch, not precise receiver time.
Given inclusive independently established GST bounds L,U and residue R = 604800*WN + TOW, choose C = L + ((R - L) mod era). Implementation reduces L before subtraction and checks range before addition to avoid overflow. No candidate if C>U; ambiguous if U-C>=era; otherwise exactly one candidate. Bounds carry explicit caller provenance; the resolver does not certify that provenance, derive the bounds from phone clock, or infer UTC or GPST.
Files: app/src/main/kotlin/horizon/observatory/analysis/gnss/GstWeekResolver.kt and corresponding GstWeekResolverTest.kt. Internal pure Kotlin; no runtime connection to acquisition or PVT. Existing Android time-offset convention untouched. No external runtime dependencies.

## JVM receipt
Command: gradlew.bat --offline :app:testPrimaryDebugUnitTest :propagation-contract:test :orbitcore-bridge:testDebugUnitTest :neural-lab-contracts:test :neural-lab:testDebugUnitTest --console=plain
Exit 0; BUILD SUCCESSFUL. App fresh XML 752 tests, 749 passed, 3 skipped, 0 failures/errors. Four new tests pass, including deterministic 2000-case direct era enumeration, rollover, absent/contradictory/ambiguous bounds, Long limit. Other module XML receipts UP-TO-DATE: bridge 13, neural contracts 4, neural lab 15; zero skipped/failures/errors. Total 784, passed 781, skipped 3. Propagation contract NO-SOURCE not counted.
Gradle deprecation and SDK XML compatibility warnings retained; no upgrades.

## CRC-qualified I/NAV word association

Added a bounded `GstNavigationAssembler` for historical Galileo I/NAV screening. It accepts only receiver parity-known page pairs whose 29-byte payload passes `GalileoCedDecoder.inspect` CRC qualification, then associates word 5 and word 6 by SVID, session and a 120-second monotonic window and requires matching TOW. Conflicting week values or conflicting/missing word 6 TOW values abstain. The assembler does not establish the UTC/GST epoch, GGTO, receiver uncertainty or PVT and is not wired to live PVT.

The focused decoder test suite verifies word 5/word 6 association, same-window matching, mismatched TOW, CRC rejection, session/SVID separation, expired windows and conflicting week values. Real-word replay remains open. A later ADB diagnostic found the app service recording, while the GNSS measurement callback delivered zero measurements and the selected GNSS analysis window contained no raw measurement rows. See the [2026-12-13 technical handoff](HANDOFF_GST_WEEK_RESOLUTION_2026-12-13.md); this is device observation evidence, not proof of receiver-time or scientific acceptance.

## Open scientific gates and next action
P0.1a LOCALLY_VERIFIED only. Word 5/6 extraction and a synthetic CRC-qualified association path now exist, but real-word capture, an independent GST epoch anchor, GGTO, receiver timing uncertainty and public/device replay are still required. P0.1 overall remains incomplete. Health/BGD, APC/CoM/SISRE, live PVT and other scopes remain open. The ADB observation on 2026-12-13 found zero raw GNSS measurement rows in the selected window and repeated Android `GnssMeasurements[0]` callbacks; it does not establish why the handset delivered no measurements. No fresh outdoor RF test or production qualification is claimed.
Native independent agent spawning not available in this chat; work packages executed directly, not fictitious agents. Remote Desktop Commander, Git/GitHub CLI, Notion, official ICD web retrieval used; Wolfram context request timed out; enumeration is local arithmetic verification only. Other research plugins deferred to distinct scientific questions; no redundant calls. No external computation service in runtime.

## Build and static quality receipt
The original branch APK build and lint completed successfully; lint reported 0 errors, 43 warnings and 4 hints. The 2026-12-13 continuation built and installed a debug APK, and launched the app. ADB then verified the foreground service and inspected the GNSS UI/logs; the run did not produce GNSS raw measurements in the sampled window. This is not an end-to-end GNSS acceptance test and is not release qualification. The APK digest and install/data-loss caveat for this continuation are recorded in the [technical handoff](HANDOFF_GST_WEEK_RESOLUTION_2026-12-13.md). The repository quality guard passed before the final handoff/docs additions; rerun it on the final state before publication.
