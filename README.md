# Horizon Observatory 2

Horizon Observatory 2 is an Android observatory application with an optional ESP32 coprocessor interface. This repository contains the Android application, Kotlin modules, tests, build configuration, technical architecture documents, and board firmware source.

## Project structure

- `app/` — Android application, Compose UI, acquisition, analysis, persistence, export and tests.
- `orbitcore-v2/`, `orbitcore-bridge/`, `propagation-contract/` — orbital propagation and integration contracts.
- `neural-lab/`, `neural-lab-contracts/` — experimental model and data contracts.
- `firmware/esp32-horizon-coprocessor/` — Arduino ESP32 source and shared serial protocol codec.
- `docs/architecture/ANDROID_ESP32_SYSTEM_ARCHITECTURE.md` — current app/board architecture and wire protocol.

## Android build and tests

Requirements: JDK 17, Android SDK platform/build tools 36, and internet access to resolve dependencies. Use the checked-in Gradle Wrapper.

```shell
./gradlew :app:testPrimaryDebugUnitTest :propagation-contract:test :orbitcore-bridge:testDebugUnitTest --no-daemon --max-workers=1 --no-parallel
./gradlew :app:assemblePrimaryDebug --no-daemon --max-workers=1 --no-parallel
```

On Windows, use `gradlew.bat` instead of `./gradlew`.

## ESP32 firmware

The sketch uses UART 115200 baud, 8-N-1. Its frame codec and message types are mirrored by the Android implementation under `app/src/main/kotlin/horizon/observatory/acquisition/microcontroller/`. The access point is disabled unless a local `secrets.h` defines a valid `HORIZON_WIFI_PASSWORD`; create it from `secrets.example.h` and keep it out of version control. The repository does not contain a board flash dump or production credentials.

Source code does not prove which firmware image is installed or running on hardware. Check hardware acceptance evidence before relying on device behavior.

## License

MIT. See [LICENSE](LICENSE).