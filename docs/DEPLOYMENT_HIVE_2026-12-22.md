# Hive deployment receipt | 2026-12-22

This supersedes only the device installation status in HANDOFF_DEAD_RECKONING_2026-12-22.md. Sources and test files remain local in D:\HorizonBorn\Appsource.

## Samsung SM-A075F

Horizon debug 2.0.0-alpha.2 code 3 was updated in place via adb install -r after certificate comparison. The previous and new builds share a version number. Installed APK SHA-256 after launch matches the tested primaryDebug APK.

- Installed SHA-256 24cdd7a19dee7e9f728d28af888e0abad5d9e79bc79f6e2c9be5b8ebbd521a5d
- Old APK SHA-256 f821abae8ed30d7d1933e7f62799dcdf0a9836b32c705dcc87cfddb2d933da0c
- Database main file remained 200851456 bytes immediately after replacement. No uninstall or clear.
- MainActivity cold launch succeeded. Process still alive at the end. No fatal or ANR matches in the sampled process log. No live location session started.

## ESP32-D0WD-V3 rev 3.1

Built with Arduino CLI, esp32:esp32 4.0.0, default 4 MiB partition layout. The application uses the existing local AP configuration. No password is included here. The first 460800-baud backup attempt failed. At 115200 baud the 0x0 through 0x14ffff region was backed up and verified against flash. The backup includes the whole changed partition. No full-chip erase or write to bootloader, partition table, OTA selector or NVS was requested.

- Flashed only the app at 0x10000 using esptool 5.7.0. Size 948944 bytes, SHA-256 623fc8ce3987c5477c7b74f83896d4a5029a967b66dddef257c34fc8b1ed5fa8. Both post-write and standalone verify-flash checks passed.
- Firmware 1.2 uses protocol v1. The compiled INT8 2-8-1 HNN8 XOR seed-1 fixture is independent of the unavailable original trainer. No learning, production navigation model or Android neural command client was deployed.
- Two live serial checks passed. Each checked HELLO, PING echo, invalid payload rejection, 135 direct logit comparisons including XOR and signed extrema, and the boot-time CRC32 over all 65536 logits (0x3eb912d8).
- XOR outputs 0,1,1,0 with logits -19156,15689,16170,-15256. Heartbeats at uptime 5289 and 15289 ms. SoftAP active, then one station. Samsung reported Horizon-ESP32. This does not demonstrate inference over Wi-Fi.

Repeat from Appsource with the board on COM10 using the procedure in firmware/README.md. Recheck the port first.

## Local recovery

Hive only, D:\HorizonBorn\deploy-20261222. Keep binaries and backups private because they may contain network settings. Prior app Horizon-before.apk is suitable for a same-signature in-place reinstall. The private subfolder has the verified original-boot-and-app0.bin, verified.sha256, app0-rollback.bin and the release image. Verify chip, original partition map, identity and backup hash before recovery. To restore the original app partition only, use app0-rollback.bin at 0x10000 at 115200 baud and verify the result. Its SHA-256 is 986c725726187c7036b23b44e495a6ad9a1b670f9060315f5780458d3e08eb71. No rollback has been performed.
