# Session reliability fix verification — 2026-12-17

## Source and change scope

- Repository: `Vice13th/Horizon`
- Branch: `vice666vice-repository-improvement`
- Source commit for the page-label follow-up build: `76ec7983ebd203ca47838040f36be046043f5c51`
- The reliability fix was introduced at `2a4b0570f10b6548ac4fd1658b04c765f08298f8`.
- Before this documentation follow-up, the worktree was clean and tracking `origin/vice666vice-repository-improvement`.

The change addresses STOP arriving during asynchronous session creation, START arriving during shutdown, bounded cross-type panel eviction, same-session refreshes that unexpectedly return no rows, and a Fusion page label that previously made the aggregate input count look like a global 512-row cap. The live UI snapshot now keeps up to 512 newest rows per persisted observation type; the aggregate can exceed 512 and remains a bounded projection, not full-session analysis. Empty-refresh retention applies only to the same session and does not recover or recreate persisted evidence.

## Verification

| Check | Result | Evidence boundary |
|---|---|---|
| Focused JVM tests | Passed, as reported by the issue worktree owner | Covers the start/stop policy, same-session snapshot retention, and panel scope. Exact aggregate test count and raw runner log were not retained in this documentation session. |
| Room instrumentation | 5 tests passed on Samsung SM-A075F / Android 17, as reported by the issue worktree owner | Exercises Room persistence/query behavior; it is not a long-running acquisition or full service lifecycle test. |
| Primary Debug APK | `:app:assemblePrimaryDebug` succeeded from the issue-branch worktree at the source commit above | Gradle reported `BUILD SUCCESSFUL` (98 actionable tasks, all up-to-date). |
| APK artifact | `app/build/outputs/apk/primary/debug/app-primary-debug.apk`, 12,884,314 bytes; SHA-256 `4D264557CE927EA7A00D0D3A2756411EB6B6B5AE139CB9ED690841F7271CDFEE` | Hash was calculated from the APK in the verified issue-branch worktree. Package/version are `horizon.observatory.v2.debug`, versionCode 3 / `2.0.0-alpha.2`. |
| Post-fix manual session | Not verified | ADB disconnected during the attempted >1-minute session; no finalized session or lifecycle trace was captured. A rapid start/stop/restart cycle was not confirmed. |
| APK installation and launch | Not verified for this artifact | No install, `pm path`, package dump, or post-fix MainActivity check is claimed here. |

The earlier [live application audit](LIVE_APP_AUDIT_2026-12-17.md) is historical evidence from before this reliability fix. It did not use this APK and does not validate the post-fix session lifecycle or panel behavior. That audit sampled the UI every 12–13 seconds; it did not reproduce complete panel erasure, but it cannot exclude shorter flickers.

The source and focused tests support the intended behavior. They do not establish that the reported long-session clearing or rapid start/stop/restart issue is resolved on a physical device. A fresh manual session and control-cycle verification remain open.

Machine-readable receipt: [`session-reliability-fix-2026-12-17.json`](../../artifacts/session-reliability-fix-2026-12-17.json).
