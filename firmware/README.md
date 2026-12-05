# ESP32 Horizon coprocessor

Arduino sketch for an ESP32 serial coprocessor. It exposes a bounded framed UART protocol, capabilities, ping/pong, and periodic heartbeat health counters. The current firmware intentionally rejects generic peripheral commands.

The serial line is 115200 baud, 8-N-1. Protocol framing is defined in `protocol/`; Android's matching codec is under `app/src/main/kotlin/horizon/observatory/acquisition/microcontroller/`.

Wi-Fi SoftAP starts only when a local `secrets.h` supplies a valid `HORIZON_WIFI_PASSWORD`. Keep the local file out of Git; use `secrets.example.h` as a template. Never store or publish a full flash readback in this source repository.