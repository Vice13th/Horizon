# External GNSS validation checkpoint ? 2026-12-09

Parent f1f362ed1f5475ccddbd760bb94e78db4ade96a5; isolated Galileo worktree. Scope: external orbit comparison, synthetic device stress, public nonzero timing regression. No production source changes or PVT activation.

## Device stress
Galaxy A07 Android instrumentation, file-backed test-only Room database, 512-row channel, production collectGnssBatches and durable queue, separate competing writer serialized by mutex. 40 bursts of 40 raw rows at 500 ms target cadence (20 s scheduled, 24.025 s actual including drain); 800 competing status rows. 1600 attempted/accepted/received/persisted, 0 rejected, 2400 total, 0 pending; exact FIFO payload and contiguous sequence assertions passed. Android runner OK (1 test), 24.24 s. Test database closed and deleted by test, NavLab relaunched successfully. Not actual HAL or full ObservatoryService; not a controlled comparison with the old implementation.

## External orbit/clock
IGS RINEX and GFZ public SP3 mirror, 2023-02-18, week 2249, 4616 matched states, 24 satellites, 288 epochs. Actual Kotlin propagator executed; full data hashes and reproducible script in scripts/validation/galileo.
- 3D uncorrected residual median 0.8588917512 m, RMS 1.0172067336 m, p95 1.1157075582 m, maximum 15.0774496731 m (E10, GPS SOW 529500).
- Absolute clock difference median 2.0421244968 ns, RMS 2.3399213743 ns, p95 3.8151894601 ns, max 4.8459742988 ns.
- Epoch median removed absolute residual median 0.6538514979 ns, RMS 1.0057628627 ns, p95 2.0823079956 ns, max 2.7892092192 ns.
- Outliers not discarded. No exact ANTEX version or authenticated original GFZ archive acquired; no APC/CoM, frame, BGD or clock datum conversion. No full SISRE or scientific release claim. Historical RINEX bypasses phone decoder, so it is complementary to the earlier handset replay.

## TimeOffset
Seven public logs screened; per-file counts in timeoffset_scan.json. Google Pixel 10 header, 382 nonzero rows; 117 GPS rows with TOW known/decoded used as regression fixture, 10 epochs. Offsets 417.5235595703125 to 3000.255615234375 ns; all positive and identical across GPS rows within each epoch. BigDecimal contract test passed for actual values, subtractive sign mutation separation 250.3408283929868 to 1798.9080110388309 m (Wolfram independent computation). Not a physical sign calibration: epoch-common offset is indistinguishable from free receiver clock bias without a separately calibrated time reference. Negative synthetic tests retained; Android additive contract unchanged.

## Verification
Full app JVM suite: 748 total, 745 passed, 3 skipped, zero failures/errors. New real-device stress passed; previous seven Android Room tests remain prior evidence. Test APK updated only, production/NavLab application bytes not reinstalled. No remote push, no schema, hardware or global settings changes. Remaining gates: calibrated nonzero timing reference, precise reference-point/clock alignment and investigation of outliers, full-service/HAL matched high-load test, absolute GST/health/BGD and qualified live PVT. Prior two live zero-loss trials retained as separate evidence.
