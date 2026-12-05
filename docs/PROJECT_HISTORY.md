# Horizon Observatory — project history and source provenance

**Evidence cut-off:** 2026-12-05  
**Purpose:** distinguish the product's traceable development history from the creation and publication dates of the current public GitHub repository.

## How to interpret this timeline

A repository creation timestamp proves when that GitHub repository was created; it does not prove when the product idea, first prototype or private development began. Likewise, a commit in a new public repository may be a source snapshot rather than a continuation of the historical Git graph.

The current public repository, `Vice13th/Horizon`, begins with a single root snapshot commit dated 2026-12-05. Its history therefore does not, by itself, represent the full development history described below.

## Dated milestones

### 2026-10-06 — initial Horizon Observatory repository baseline

The legacy `Vice13th/Horizon-Observatory` repository was created at 08:58:56 UTC. Its first commit, `5c9a3d0`, followed at 08:58:57 UTC and is titled **Initial commit**. The repository then recorded a clean baseline commit (`4235778`) and a master roadmap / execution ledger (`2795c7d`) on the same day.

These records establish the earliest verifiable GitHub baseline located in this audit. They do not establish the date on which the original concept was first conceived.

- [Legacy repository](https://github.com/Vice13th/Horizon-Observatory)
- [Initial commit](https://github.com/Vice13th/Horizon-Observatory/commit/5c9a3d0221cf06e3d928d46d7527e76c792ad848)
- [Initial clean baseline](https://github.com/Vice13th/Horizon-Observatory/commit/423577893094216aab6e4acc97bd600509ac94c3)
- [Master roadmap commit](https://github.com/Vice13th/Horizon-Observatory/commit/2795c7de92b8d43f7a9f814a737e382f9428a63e)

### 2026-10-24 — Horizon Parallel implementation enters the canonical repository

The legacy repository's README and merge history identify `Vice13th/Horizonparallell` as the source repository for the approved Horizon Parallel implementation. That implementation was integrated at the canonical repository root through migration PR #9. The merge commit is `e6dd76b`, dated 2026-10-24 20:26:05 UTC.

This is the verifiable transition from the earlier Horizon Observatory codebase to the canonicalized Horizon Parallel implementation. The merge record establishes a source-code integration milestone, not scientific release qualification.

- [Horizon Parallel source repository](https://github.com/Vice13th/Horizonparallell)
- [PR #9 — canonical migration (merged)](https://github.com/Vice13th/Horizon-Observatory/pull/9)
- [PR #9 merge commit](https://github.com/Vice13th/Horizon-Observatory/commit/e6dd76b1ee99e3767c08eed2ce7a41f65732d9a6)

### 2026-10-24 to 2026-10-25 — canonical product identity review

PR #10, **Canonicalize Horizon Observatory as the sole Android product**, was opened on 2026-10-24 at 22:55:29 UTC. Its stated scope included consolidating the Android implementation under one Horizon Observatory identity, removing the separate TS/T1/Parallel installation identities, retaining the OrbitCore bridge as a normal app dependency, and adding repository consistency checks.

The latest recorded PR head inspected for this history was `a2bec001df26540951905e4a813b8d847832e7ab`, dated 2026-10-25. PR #10 was still **open and unmerged** at the 2026-12-05 audit. It must not be described as a completed merge.

- [PR #10 — canonical product identity review (open)](https://github.com/Vice13th/Horizon-Observatory/pull/10)
- [PR #10 recorded head commit](https://github.com/Vice13th/Horizon-Observatory/commit/a2bec001df26540951905e4a813b8d847832e7ab)

### 2026-12-05 — new public Horizon source snapshot

The public `Vice13th/Horizon` repository was created on 2026-12-05 at 00:43:17 UTC. Its initial and, at the time of this audit, only commit was:

- `0672a07aec6096766ca9cdfebd27485de6a20fcc`
- Commit subject: `chore: publish Horizon Observatory 2 source snapshot`
- Commit timestamp: 2026-12-05 13:38:06 UTC
- Parent commits: none (new root snapshot)

The snapshot contains the Android application, Kotlin modules, OrbitCore integration, experimental Neural Lab modules, architecture documents, scripts and firmware source. The root README and module layout describe an Android alpha application with optional ESP32 coprocessor support.

The public snapshot is a new publication point. It is not a Git-history-preserving migration of every earlier private commit. PR #10 in the legacy repository remains a separate historical review record and was not closed or merged by creating this public repository.

- [Public repository](https://github.com/Vice13th/Horizon)
- [Public snapshot commit](https://github.com/Vice13th/Horizon/commit/0672a07aec6096766ca9cdfebd27485de6a20fcc)
- [Current architecture contract](architecture/ANDROID_ESP32_SYSTEM_ARCHITECTURE.md)

## Product state captured on 2026-12-05

The application source identifies version `2.0.0-alpha.1`, minSdk 26, targetSdk 36 and JVM 17. The source architecture includes:

- Android acquisition, session lifecycle, Room persistence, analysis and export.
- GNSS, sensor and location observation domains, plus Fusion analysis.
- OrbitCore SGP4/SDP4 propagation and coordinate/visibility calculations.
- Separate experimental Neural Lab implementation and contracts.
- Optional Android USB Host / CP210x serial transport and an ESP32 coprocessor firmware target.
- A separate Arduino Uno bridge firmware target.

The project record for 2026-12-05 documents ESP32 firmware flash/read-back verification and PC-side UART protocol checks. It also documents Android app installation/launch and opening the microcontroller screen. The **direct Android phone-to-board OTG handshake remained open** at the evidence cut-off. The app's current documented flow requires manual Refresh/Connect and Android USB permission; automatic USB-device-attach launch is not implemented.

These boundaries matter: board flash verification does not prove phone OTG; PC-side UART does not prove Android serial transport; a debug APK is not a production release; and algorithm reference tests are not independent GNSS ground-truth validation.

## What this history does not claim

- It does not claim that 2026-10-06 is the product's conceptual inception date.
- It does not claim that PR #10 was merged.
- It does not claim that the 2026-12-05 public repository contains the complete earlier Git history.
- It does not claim production readiness, scientifically validated GNSS accuracy, calibrated spoofing/integrity detection, or completed physical Android OTG acceptance.
- It does not publish private phone identifiers, location/session records, credentials, raw flash backups or credential-bearing firmware artifacts.

## Evidence sources

The timeline above is based on GitHub repository metadata, the legacy repository README, commit records, PR #9 and PR #10, the public snapshot commit and the architecture/source files in this repository. Hardware and application acceptance boundaries are drawn from the dated project verification record current on 2026-12-05.
