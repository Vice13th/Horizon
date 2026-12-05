# V2 Application Identity

**Current product:** Horizon Observatory 2. This is an isolated V2 install that shares source/Kotlin namespace with the imported V1 implementation while using a distinct Android application ID.

| Property | V2 value |
|---|---|
| Product / launcher label | `Horizon Observatory 2` |
| Kotlin namespace | `horizon.observatory` |
| Release application ID | `horizon.observatory.v2` |
| Debug application ID | `horizon.observatory.v2.debug` |
| Version code | `2` |
| Version name | `2.0.0-alpha.1` |
| Gradle flavor | `primary` only |
| Launcher adaptive icon | `@mipmap/ic_launcher`, `@mipmap/ic_launcher_round` |
| Splash theme | `Theme.Horizon.Starting` |
| Min / compile / target SDK | `26 / 36 / 36` |
| Release signing | Not configured / verified |
| Debug signing | Android Debug key; verify every artifact |

## Package isolation rationale

Keep `namespace = "horizon.observatory"` for the existing code and Room generated package identity. The app's `applicationId` is what makes the installed product unique, so use `horizon.observatory.v2` and the inherited debug suffix `.debug`. The effective debug provider authority and permission therefore derive from `horizon.observatory.v2.debug`, isolating the V2 provider registration from V1's.

Do not rename Room schema packages as a side effect of application ID isolation. Conversely, package separation does not prove Room migration compatibility; old schemas and lifecycle behavior have separate gates.

## Product policy

Only one app flavor is supported: `primary`. Do not create TS/T1 variants or a standalone Parallel app. V2 is a separate application identity for engineering continuity, not a second claim of scientific accuracy. Debug signing does not establish production provenance.

## Verification rule

For each produced APK, inspect package ID, label, version code/name, min/target/compile SDK, signer and SHA-256 from the actual APK bytes. Recompute after every rebuild. The source configuration alone is not proof of the generated APK's identity.



## GNSS signal identity continuation pointer — 2026-10-30
Read `STATE.md` and `docs/research/HORIZON_RESEARCH_INDEX.md` before changing signal keys or band handling. For GPS C/A observations, constellation + SVID + code type C is not enough to uniquely identify L1 because Android also maps C to GPS L2 C/A. Preserve carrier frequency and code type together; do not infer a missing band.
