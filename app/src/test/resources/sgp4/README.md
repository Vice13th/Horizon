# SGP4/SDP4 reference vectors

These are copies of the published Vallado verification inputs/outputs (from the CelesTrak page for
AIAA 2006-6753 "Revisiting Spacetrack Report #3"):

- `SGP4-VER.TLE` (element sets, near-Earth and deep-space)
- `tcppver.out` (reference state vectors)

The app's `Sgp4ReferenceVectorTest` exercises representative near-Earth and deep-space vectors
through `Sgp4Sdp4PropagationEngine` and the real OrbitCore runtime backend. The bridge module runs
the complete reference grid and records fixture provenance and hashes in
`orbitcore-bridge/src/test/resources/sgp4/PROVENANCE.md`. The app-level comparison allows for the
millisecond resolution of `PropagationTime`; it is an integration check, not a replacement for the
bridge's full scientific conformance suite.
