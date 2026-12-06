# Horizon microcontroller sources

This directory is the dedicated embedded-source area, separate from the Android application and its Kotlin USB-host implementation. It contains one active MCU firmware target: the ESP32 coprocessor.

## ESP32 coprocessor

### Target and toolchain

- Sketch: `esp32-horizon-coprocessor/esp32-horizon-coprocessor.ino`
- Board FQBN: `esp32:esp32:esp32` (generic ESP32 Dev Module profile)
- Pinned core: Espressif `esp32:esp32` 4.0.0
- Arduino CLI: 1.5.1 (pinned in CI)
- Official package index: `https://espressif.github.io/arduino-esp32/package_esp32_index.json`
- Build profile: `esp32-horizon-coprocessor/sketch.yaml` (`ci`)

The generic FQBN is the verified compile target. The physical silicon previously identified is ESP32-D0WD-V3 revision 3.1 with 4 MiB flash, but the exact carrier-board model is not identified. Confirm the module, flash configuration and upload parameters before flashing any physical board; this documentation does not authorize or describe an automatic upload.

### Reproducible compile

From the repository root, install Arduino CLI 1.5.1 and run:

```sh
arduino-cli compile --clean --profile ci microcontrollers/esp32-horizon-coprocessor
```

The `sketch.yaml` profile pins the FQBN, core version and Espressif package index. Arduino CLI profile-based compilation resolves the declared platform in an isolated cache rather than relying on whichever core happens to be globally installed. The sketch has no external Arduino Library Index dependencies. If the default Arduino CLI data directory is on a volume with insufficient free space, pass `--config-dir <data-directory-on-another-volume>` before `compile`; the CLI uses that directory for its configuration and isolated profile cache.

### Host protocol tests

The C++ host test executable exercises the ESP32 COBS/CRC codec and shared Kotlin/C++ golden vectors. It does not execute on the ESP32 and does not test USB-OTG, RF behavior, physical wiring, or Android device permission flows. Use Debug because the current assert-based harness is not valid in Release configurations that define `NDEBUG`.

```sh
cmake -S microcontrollers/tests/host -B build/microcontrollers-host -DCMAKE_BUILD_TYPE=Debug
cmake --build build/microcontrollers-host --config Debug
ctest --test-dir build/microcontrollers-host -C Debug --output-on-failure
```

CTest currently registers one executable-level test; that executable reports eight internal test groups. Keep these counts distinct in reports.

### UART protocol contract

- UART: 115200 baud, 8 data bits, no parity, one stop bit (8-N-1).
- Protocol version 1 uses an 11-byte header, maximum 128-byte payload, COBS framing with a zero delimiter, and CRC-16/CCITT-FALSE (`init=0xFFFF`, `poly=0x1021`, little-endian CRC field).
- `HELLO` returns `CAPABILITIES`; `PING` returns `PONG` with the request payload; periodic `HEARTBEAT` reports uptime, AP station count, free heap and minimum free heap.
- `COMMAND` is intentionally rejected in this milestone. Defined message identifiers do not imply that peripheral-control operations are implemented.
- Android-side framing is implemented in `app/src/main/kotlin/horizon/observatory/acquisition/microcontroller/MicrocontrollerProtocol.kt`. See [Android–ESP32 architecture](../docs/architecture/ANDROID_ESP32_SYSTEM_ARCHITECTURE.md) and [state machines and protocols](../docs/STATE_MACHINES.md).

### Security and RF boundary

SoftAP is disabled unless a local, ignored `secrets.h` supplies a valid `HORIZON_WIFI_PASSWORD`. The checked-in `secrets.example.h` is a template only. Public CI builds do not inject credentials and therefore compile with SoftAP disabled. Never commit credentials, NVS dumps, full flash dumps, raw device logs, `.bin`/`.elf` firmware artifacts or binaries that may embed credentials.

### Hardware acceptance limits

A successful compile or host codec test is not evidence that firmware has been flashed or is running. Hardware acceptance must separately record the exact board/module, upload port and parameters, image SHA-256, boot/runtime logs, valid serial handshake and disconnect/reconnect behavior. PC-side UART acceptance does not establish phone-to-board USB-OTG acceptance. Android USB Host permission is user-granted; the app does not automatically launch merely because a board is attached.

## Source hygiene

Only source, public templates, tests and documentation belong here. Keep local `secrets.h`, signing material, private NVS data, full flash dumps, credential-bearing binaries, raw device logs and generated build output out of Git. The ESP32 target-local `.gitignore` excludes `secrets.h`; verify `git status` before every commit.
