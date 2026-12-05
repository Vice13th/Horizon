#pragma once

#include <stdint.h>

namespace horizon::protocol {

static constexpr uint8_t kProtocolVersion = 1;
static constexpr uint16_t kMaxPayloadBytes = 128;

enum class MessageType : uint8_t {
    Hello = 1,
    Capabilities = 2,
    Heartbeat = 3,
    Ping = 4,
    Pong = 5,
    Command = 6,
    Ack = 7,
    Telemetry = 8,
    Error = 9,
};

inline bool isSupportedMessageType(uint8_t value) {
    return value >= static_cast<uint8_t>(MessageType::Hello) &&
           value <= static_cast<uint8_t>(MessageType::Error);
}

}  // namespace horizon::protocol
