# A01 safety increment — reject ambiguous Fusion bundle ZIPs

## Baseline and isolation

Appsource HEAD at work start: `64de0a49bd6aa887c7b151496e3e44cfc49b96f4` on `feature/gnss-gst-week-resolution`. The overall worktree already contained unrelated GNSS, microcontroller, Fusion UI and handoff changes (including partially staged `MASTER_ENGINEERING_HANDOFF_2026-12-22.md`); those were left intact. This increment changes only `FusionAnalysisBundleExporter.kt`, its existing exporter test, and this receipt. It remains uncommitted.

## Why this change

A Fusion analysis ZIP may be re-validated after external transfer. ZIP archives can contain duplicate entry names; the previous validator loaded entries into a name-keyed map, so a later duplicate silently replaced the first copy. That makes validation depend on archive iteration order and obscures ambiguity even if the current integrity hashes happen to match the last copy.

## Change

`FusionAnalysisBundleExporter.validateZip` now records a validation error for every repeated entry name and retains the first occurrence for the remaining checks. It does not alter the exporter schema or bundle contents. A regression test builds a normal bundle, copies all entries into a second archive while duplicating `features.csv` byte-for-byte, and asserts rejection specifically due to the duplicate entry (without relying on a hash mismatch).

## Validation

The focused offline Gradle command passed: `:app:testPrimaryDebugUnitTest --tests horizon.observatory.analysis.fusion.FusionAnalysisBundleExporterTest --offline --console=plain`. JUnit XML reports 6 tests, 0 failures, 0 errors and 0 skipped. A subsequent full `:app:testPrimaryDebugUnitTest --offline --console=plain` also passed: 821 tests across 123 suites, 0 failures/errors and 3 skipped. The focused run compiles the changed app source and executes all existing exporter tests plus the duplicate-name regression.

## Limits

This guards duplicate-name ambiguity only. It does not authenticate a bundle's origin: SHA-256 hashes stored inside the same archive are integrity checks against accidental/tampered content relative to the manifest, not signatures. ZIP expansion limits and maliciously huge archives are separate hardening work. No Android document-provider or device UI run is claimed.
