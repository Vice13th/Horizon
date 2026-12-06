# Horizon Observatory 2 — Android and ESP32 architecture

This document describes contracts visible in the current source. It does not certify release readiness or hardware runtime behavior.

## Android application

`app` is a Kotlin Android application using Jetpack Compose/Material 3 for presentation, coroutines/Flow for asynchronous work and state, and Room for durable session, observation and catalog storage. Namespace is `horizon.observatory`; release application ID is `horizon.observatory.v2`, with `.debug` suffix for debug. Current build configuration targets Android SDK 36, supports API 26+, and uses JVM 17.

`HorizonApplication` creates the manual composition root `HorizonContainer`. `MainActivity` connects navigation and screens. `MicrocontrollerControlScreen` presents USB coprocessor controls. The app is organized by responsibility:

- `acquisition/`: observation source contract, GNSS/location/sensor/cellular/Wi-Fi/Bluetooth sources, foreground session service and microcontroller transport.
- `domain/`: session, sequencing, evidence/provenance and domain models.
- `storage/`: Room database (schema version 7 in this snapshot), DAOs, repositories, mappers and bounded persistence queue.
- `analysis/`: GNSS, integrity and fusion engines and data models.
- `astronomy/`: coordinate transforms, orbit catalog, visibility/pass calculations and propagation adapters.
- `export/`: report and session export code.
- `resilience/`: resilient location snapshot provider.
- `orbitcore-v2/` and `orbitcore-bridge/`: SGP4/SDP4 backend and app integration bridge.
- `neural-lab-contracts/` and `neural-lab/`: experimental parsing/model contracts and implementation, separate from core acquisition.

`HorizonContainer` is the explicit wiring boundary; UI screens call controllers/use cases rather than owning USB or database lifecycle logic. `ObservatoryService` owns long-running foreground acquisition lifecycle. `AppDatabase` declares entities and explicit migrations; Room schema and migrations remain compatibility boundaries that require dedicated tests when changed.

## USB and serial boundary

The app declares USB host as optional and uses Android `UsbManager` plus `usb-serial-for-android` 3.12.0. `UsbSerialTransport` enumerates supported Silicon Labs CP210x devices (VID `0x10C4`, PID `0xEA60`), requests Android per-device permission when needed, opens the serial driver port and performs I/O away from the UI thread. UART is configured to 115200 baud, 8 data bits, no parity, one stop bit. Input uses a bounded queue and counts dropped chunks; writes are serialized.

The serial driver yields bytes only. Horizon's Kotlin protocol decoder owns framing, integrity checks, message semantics and sequence validation. Android's generic USB host flow is documented at https://developer.android.com/develop/connectivity/usb/host. The serial library documentation/version is at https://github.com/mik3y/usb-serial-for-android/tree/3.12.0.

## Version 1 wire protocol

Android: `app/src/main/kotlin/horizon/observatory/acquisition/microcontroller/MicrocontrollerProtocol.kt`
Firmware: `microcontrollers/esp32-horizon-coprocessor/protocol/MessageTypes.h` and `FrameCodec.h/.cpp`

Each raw frame has an 11-byte header: protocol version (u8), type (u8), flags (u8), sequence (u16 little-endian), payload length (u16 little-endian), and device `millis()` timestamp (u32 little-endian). Payload is bounded at 128 bytes. CRC-16/CCITT-FALSE uses initial value `0xFFFF`, polynomial `0x1021`, transmitted little-endian. COBS encoding removes zero bytes; `0x00` terminates each frame on the UART stream.

The decoder rejects unsupported versions/types, invalid lengths, CRC errors and oversized frames. The sequence tracker rejects duplicate and stale/out-of-order 16-bit sequence numbers. Message values are 1–9: HELLO, CAPABILITIES, HEARTBEAT, PING, PONG, COMMAND, ACK, TELEMETRY and ERROR.

HELLO resets session sequence state and returns capabilities. PING echoes to PONG. Current firmware rejects generic COMMAND messages; no peripheral control command surface is enabled. CAPABILITIES has a 17-byte payload for protocol/firmware versions, chip revision, CPU frequency, flash size, access point status, IPv4, max payload and station count.

Heartbeat payloads preserve compatibility with the earlier five-byte format. Current 13-byte form contains uptime-ms (u32), access point station count (u8), free heap (u32), and minimum free heap (u32), little-endian. Android reports heap metrics when the payload is long enough and minimum-free-heap is not greater than current-free-heap.

## ESP32 firmware

`microcontrollers/esp32-horizon-coprocessor/esp32-horizon-coprocessor.ino` starts UART, decodes incoming frames, handles HELLO/PING/error, and periodically sends heartbeat. `config/BoardConfig.h` defines 115200 baud, a 5-second heartbeat interval, AP channel 6 and a maximum of two stations.

Wi-Fi SoftAP starts only when a local `secrets.h` provides a password meeting the firmware minimum-length check. Without it, Wi-Fi remains off. The credential file is local-only; only `secrets.example.h` belongs in version control. Never commit NVS data or a full raw flash dump.

## Diagnostics and data handling

`MicrocontrollerDiagnosticsRecorder` stores app-private JSONL events with a default 4 MiB bound, trims older entries, and can stream a ZIP containing a report and retained events. It excludes raw serial payload bytes and USB identifiers and redacts common credential strings, IP/MAC addresses and serial-device labels from free-text details. This policy applies to app diagnostic events only; it does not sanitize independent binary backups or other observations.

The app manifest disables Android app backup, declares location/radio permissions, and marks USB host support optional. These source-level declarations are not a complete security/privacy audit; device-specific permission, behavior and export review remain necessary.

## Validation boundary

Unit tests exercise codecs, controller state, diagnostics and analysis policies; instrumented tests cover Android/Room-specific behavior. Build/test success does not establish hardware behavior. End-to-end USB OTG requires the target Android device to enumerate the board, grant permission, complete framed RX/TX, and receive valid heartbeat metrics. A firmware source tree or successful compile alone does not prove which binary is flashed or running.