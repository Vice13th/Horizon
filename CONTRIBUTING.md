# Contributing

Keep changes focused and preserve the app/firmware protocol contract. Run the relevant unit suites and Android debug assembly before proposing changes that affect the app or wire protocol. Do not commit credentials, local machine configuration, app databases, observation exports, or raw board flash images.

For protocol changes, update both the Kotlin implementation and ESP32 codec, add cross-implementation test vectors, and document compatibility behavior in `docs/architecture/ANDROID_ESP32_SYSTEM_ARCHITECTURE.md`.