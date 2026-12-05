## What and why

## Evidence and scope
Label each material claim: VERIFIED / OBSERVED / MEASURED / INFERRED / UNVERIFIED / OPEN / BLOCKED / FAILED.

- [ ] Relevant tests/build run with command, exit code, and log path:
- [ ] `:propagation-contract:test` result recorded accurately (`NO-SOURCE` is not a pass):
- [ ] `git diff --check` and `tools/CHECK_REPOSITORY_QUALITY.ps1` passed:
- [ ] `docs/VERIFICATION_MATRIX_CURRENT.md`, `ENGINEERING_STATUS.md`, and the relevant receipt updated only with evidence from the corresponding run:
- [ ] If an APK was rebuilt: package ID, launcher label, version, SDK levels, signature/signer, size and SHA-256 verified from the exact APK bytes:
- [ ] Device evidence records the exact APK SHA and current availability; prior ADB smoke is not reused as a fresh result:
- [ ] Scientific claims have authoritative inputs and independent ground truth; otherwise the scientific gate remains OPEN:
- [ ] Full diff reviewed; only intended paths staged; private archives/logs/secrets excluded:

## Data integrity and safety invariants
- [ ] Raw observations, derived analysis, predictions and dead reckoning remain distinct; missing data is not replaced with zero.
- [ ] Source and ingestion timestamps remain separate; no fabricated identities/positions/reference vectors.
- [ ] No destructive Room migration, silent raw-data rewrite, or weakened test.
- [ ] Wi-Fi/BLE capture remains explicit, permission-gated, bounded and redacted by default.
- [ ] No app data clear, uninstall, live GNSS recording, or RF transmission/injection without explicit authorization.

## Remaining limitations / next gates
