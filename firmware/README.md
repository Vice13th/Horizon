# Firmware targets

This directory contains two separate embedded targets. They are not interchangeable.

## ESP32 Horizon coprocessor

Path: `esp32-horizon-coprocessor/`

The current ESP32 sketch is a serial health/capability coprocessor. It does not yet expose a general peripheral-control command API.

### Runtime behavior

- UART: 115200 baud, 8 data bits, no parity, 1 stop bit (8-N-1).
- On startup: initialize serial and attempt SoftAP only when a local `secrets.h` defines a valid `HORIZON_WIFI_PASSWORD`.
- Without the local credential: Wi-Fi is set OFF.
- On `HELLO`: reset command sequence state and return `CAPABILITIES`.
- On `PING`: return `PONG` with the request payload.
- Periodically: emit a `HEARTBEAT` containing uptime, AP station count, free heap and minimum free heap.
- On `COMMAND`: return an error. Generic peripheral commands are intentionally disabled in this milestone.
- Unsupported message types and duplicate/stale sequence values are rejected.

### Protocol

The Android codec is in `app/src/main/kotlin/horizon/observatory/acquisition/microcontroller/MicrocontrollerProtocol.kt`. Firmware codec and message types are in `protocol/FrameCodec.h`, `protocol/FrameCodec.cpp` and `protocol/MessageTypes.h`.

- Protocol version: 1.
- Raw header: 11 bytes (version, type, flags, u16 sequence, u16 payload length, u32 device millis timestamp).
- Maximum payload: 128 bytes.
- CRC: CRC-16/CCITT-FALSE, initial value `0xFFFF`, polynomial `0x1021`, transmitted little-endian.
- Framing: COBS encoding; zero byte terminates a frame.
- Sequence numbers: 16-bit; duplicate and stale/out-of-order frames are rejected.
- Message types: HELLO, CAPABILITIES, HEARTBEAT, PING, PONG, COMMAND, ACK, TELEMETRY and ERROR. A defined message type is not proof that every operation is implemented.

The detailed Android transport, payload layouts and validation boundary are documented in [Android–ESP32 system architecture](../docs/architecture/ANDROID_ESP32_SYSTEM_ARCHITECTURE.md), [state machines and protocols](../docs/STATE_MACHINES.md), and the [developer guide](../docs/DEVELOPER_GUIDE.md). The current Android app does not auto-launch on USB attach; see the state-machine document for the manifest/permission boundary.

### Build

~~~shell
arduino-cli compile --fqbn esp32:esp32:esp32 esp32-horizon-coprocessor
~~~

The public example header is `secrets.example.h`. Keep any real `secrets.h` local and untracked. Do not commit credentials, credential-bearing binaries, NVS data or full flash dumps.

## Arduino Uno bridge

Path: `HorizonUnoBridge/`

This is a separate Arduino Uno firmware target. Its hardware pinout, sketch behavior and compatibility must be verified independently. Do not assume it implements the ESP32 protocol or ESP32 capability set.

## Tests and hardware evidence

Host codec tests are under `tests/host` and require CMake plus a C++ compiler. A successful Arduino compile validates the sketch build, not the host tests and not a board flash.

End-to-end acceptance requires a real target board and host to exchange valid framed messages, verify CRC/sequence handling, receive heartbeat counters and exercise disconnect/reconnect behavior. A compiled image does not prove that the image is installed or running.
