# ADR-001: SGP4/SDP4 backend for orbit prediction

**Status:** Accepted for backend integration; production/scientific acceptance still open.
**Original decision date:** 2026-10-01
**Current policy review:** 2026-10-25

## Context

Predicted azimuth/elevation for GNSS/MEO satellites needs a validated SGP4/SDP4 implementation, including the deep-space branch. The app owns an `Sgp4Sdp4Backend` boundary and includes an OrbitCore bridge in the canonical `Horizon Observatory` application dependency graph. Predictions remain `ENGINE_UNAVAILABLE` wherever no verified runtime backend is available. Do not hand-write an unverified propagator or substitute a two-body model for SGP4/SDP4.

## Decision

Integrate OrbitCore behind `Sgp4Sdp4Backend` only when these gates are satisfied:

1. The selected dependency resolves and compiles on the current supported Kotlin/AGP toolchain.
2. The backend accepts the full OMM element set used by Horizon, including BSTAR and the documented mean-motion convention.
3. Authoritative Vallado SGP4/SDP4 reference vectors pass with documented tolerances, including near-Earth and deep-space cases and epoch-boundary tests.
4. Frame conversion and time-scale assumptions are independently reviewed and recorded.

Until then, the prediction boundary fails closed. No observed GNSS value is replaced with a prediction; no SVID is inferred to be a NORAD ID without an authoritative, time-valid mapping.

## Integration shape

The OrbitCore integration is a normal dependency of the single supported Horizon Observatory app. There are no TS or T1 products and no separate Parallel installation identity. The bridge isolates the library boundary and maps source OMM elements to TEME position/velocity results while keeping Horizon's backend contract unchanged.

The bridge being present or a smoke test passing does **not** verify propagation accuracy. The scientific gate remains open until real runtime tests against reference vectors pass.

## Validation record

The October 2026 historical integration checkpoint verified build compatibility and a limited bridge test only; it did not establish complete propagation accuracy. Current open gates are tracked in `../../ENGINEERING_STATUS.md`. Keep historic per-flavor results in the dated archive rather than using them as current commands.
