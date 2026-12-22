# Engineering checkpoint — 2026-12-22

Workspace: D:\HorizonBorn\Appsource
Branch: feature/gnss-gst-week-resolution
Baseline: f9b8cf2

See HANDOFF_DEAD_RECKONING_2026-12-22.md and DEPLOYMENT_HIVE_2026-12-22.md for measured evidence, limitations and reproduction procedures.

Wireless work in progress: Android BLE fragmentation codec and tests are preserved as preliminary source. No integrated BLE/TCP transport, failover, wireless inference or 60-minute stability test has been verified. Firmware 1.2 remains the deployed serial HNN8 fixture. The AP association alone is not proof of wireless application connectivity.

The release APK is the previously built and handset-verified debug artifact, not a rebuild of this checkpoint with preliminary BLE files. SHA256: 24cdd7a19dee7e9f728d28af888e0abad5d9e79bc79f6e2c9be5b8ebbd521a5d. Prior verification: 834 passed, 3 skipped, 0 failed out of 837 tests. The new BLE codec tests are not included in that count.

Do not publish raw location databases, Wi-Fi credentials, flash backups or firmware binaries containing local secrets. Local recovery files remain under D:\HorizonBorn\deploy-20261222.
