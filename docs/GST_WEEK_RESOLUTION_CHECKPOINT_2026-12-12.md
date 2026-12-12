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

## Open scientific gates and next action
P0.1a LOCALLY_VERIFIED only. Next inspect CRC-qualified Galileo word 5 and word 0 time extraction; design source/epoch association with explicit timing and uncertainty, independently establish GST bounds and GGTO; then public and device replay. P0.1 overall remains incomplete. Health/BGD, APC/CoM/SISRE, live PVT and other scopes remain open. No physical timing reference, fresh handset evidence, or new production qualification.
Native independent agent spawning not available in this chat; work packages executed directly, not fictitious agents. Remote Desktop Commander, Git/GitHub CLI, Notion, official ICD web retrieval used; Wolfram context request timed out; enumeration is local arithmetic verification only. Other research plugins deferred to distinct scientific questions; no redundant calls. No external computation service in runtime.

## Build and static quality receipt
Fresh :app:assemblePrimaryDebug and :app:lintPrimaryDebug exit 0, BUILD SUCCESSFUL. Lint: 0 errors, 43 warnings, 4 hints. Canonical debug APK SHA-256 63dbf5c66d51bbf7543d7b71093daccdc289b618aec89a72e0ea972ad51927d2. Not handset-tested or release-qualified. Repository quality guard PASS (499 tracked files, 45 active Markdown files, 0 failures/warnings); staged diff check passed. Preserve this local debug artifact separately from historical NavLab publication.
