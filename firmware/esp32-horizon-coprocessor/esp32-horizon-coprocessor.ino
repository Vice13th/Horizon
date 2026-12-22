#include <Arduino.h>
#include <WiFi.h>
#include <string.h>

#if defined(__has_include)
#if __has_include("secrets.h")
#include "secrets.h"
#endif
#endif

#include "config/BoardConfig.h"
#include "HmnXor.h"
#include "protocol/FrameCodec.h"
#include "protocol/MessageTypes.h"

// Arduino CLI compiles sketch-root .cpp files; include this nested translation unit explicitly.
#include "protocol/FrameCodec.cpp"

using namespace horizon::protocol;

namespace {

FrameStreamDecoder decoder;
SequenceTracker commandSequence;
uint32_t lastHeartbeatMs = 0;
uint16_t heartbeatSequence = 1;
bool accessPointStarted = false;
uint32_t inferenceGridCrc = 0;

void writeU16(uint8_t* out, uint16_t value) {
    out[0] = static_cast<uint8_t>(value & 0xFF);
    out[1] = static_cast<uint8_t>((value >> 8) & 0xFF);
}

void writeU32(uint8_t* out, uint32_t value) {
    out[0] = static_cast<uint8_t>(value & 0xFF);
    out[1] = static_cast<uint8_t>((value >> 8) & 0xFF);
    out[2] = static_cast<uint8_t>((value >> 16) & 0xFF);
    out[3] = static_cast<uint8_t>((value >> 24) & 0xFF);
}

bool startConfiguredAccessPoint() {
#if defined(HORIZON_WIFI_PASSWORD)
    const char* password = HORIZON_WIFI_PASSWORD;
    if (password == nullptr || strlen(password) < 8) return false;
    WiFi.mode(WIFI_AP);
    return WiFi.softAP(
        horizon::board::kDefaultWifiSsid,
        password,
        horizon::board::kWifiChannel,
        false,
        horizon::board::kWifiMaxStations
    );
#else
    // Fail closed until a local build-time password is provided.
    WiFi.mode(WIFI_OFF);
    return false;
#endif
}

void sendFrame(uint8_t type, uint16_t sequence, const uint8_t* payload, uint16_t payloadLength) {
    Frame frame;
    frame.type = type;
    frame.sequence = sequence;
    frame.timestampMs = millis();
    frame.payloadLength = payloadLength;
    if (payloadLength > 0 && payload != nullptr && payloadLength <= kMaxPayloadBytes) {
        memcpy(frame.payload, payload, payloadLength);
    } else if (payloadLength > 0) {
        return;
    }

    uint8_t encoded[kMaxEncodedFrameBytes]{};
    size_t encodedLength = 0;
    if (encodeFrame(frame, encoded, sizeof(encoded), encodedLength)) {
        Serial.write(encoded, encodedLength);
    }
}

void sendCapabilities(uint16_t sequence) {
    uint8_t payload[17]{};
    payload[0] = kProtocolVersion;
    payload[1] = 1;  // Firmware major.
    payload[2] = 2;  // Firmware 1.2: v1 USB protocol plus fixed HNN8 fixture.
    payload[3] = static_cast<uint8_t>(ESP.getChipRevision());
    writeU16(payload + 4, static_cast<uint16_t>(ESP.getCpuFreqMHz()));
    writeU32(payload + 6, ESP.getFlashChipSize());
    payload[10] = accessPointStarted ? 1 : 0;
    if (accessPointStarted) {
        const IPAddress ip = WiFi.softAPIP();
        payload[11] = ip[0];
        payload[12] = ip[1];
        payload[13] = ip[2];
        payload[14] = ip[3];
    }
    payload[15] = static_cast<uint8_t>(kMaxPayloadBytes);
    payload[16] = accessPointStarted ? static_cast<uint8_t>(WiFi.softAPgetStationNum()) : 0;
    sendFrame(static_cast<uint8_t>(MessageType::Capabilities), sequence, payload, sizeof(payload));
}

void sendError(uint16_t sequence, uint8_t reason) {
    sendFrame(static_cast<uint8_t>(MessageType::Error), sequence, &reason, 1);
}

void processFrame(const Frame& frame) {
    if (frame.type == static_cast<uint8_t>(MessageType::Hello)) {
        // HELLO starts a fresh USB serial session and re-synchronizes host sequence state.
        commandSequence.reset();
        commandSequence.accept(frame.sequence);
        sendCapabilities(frame.sequence);
        return;
    }

    if (!commandSequence.accept(frame.sequence)) {
        sendError(frame.sequence, 1);  // Duplicate or out-of-order sequence.
        return;
    }

    switch (static_cast<MessageType>(frame.type)) {
        case MessageType::Ping:
            sendFrame(
                static_cast<uint8_t>(MessageType::Pong),
                frame.sequence,
                frame.payload,
                frame.payloadLength
            );
            break;

        case MessageType::Command:
            // No model upload or peripheral commands. Only read-only HNN8 requests.
            if ((frame.payloadLength != 4 && frame.payloadLength != 6) ||
                memcmp(frame.payload, "HNN8", 4) != 0) {
                sendError(frame.sequence, 2);
            } else if (frame.payloadLength == 4) {
                uint8_t status[9] = {'H', 'N', 'N', '8', 0};
                status[4] = inferenceGridCrc == horizon::hmne::kGridCrc;
                writeU32(status + 5, inferenceGridCrc);
                sendFrame(static_cast<uint8_t>(MessageType::Ack), frame.sequence, status, sizeof(status));
            } else if (inferenceGridCrc != horizon::hmne::kGridCrc) {
                sendError(frame.sequence, 4);
            } else {
                const int32_t logit = horizon::hmne::infer(static_cast<int8_t>(frame.payload[4]),
                                                         static_cast<int8_t>(frame.payload[5]));
                uint8_t result[11]{};
                memcpy(result, frame.payload, 6);
                writeU32(result + 6, static_cast<uint32_t>(logit));
                result[10] = logit >= 0 ? 1 : 0;
                sendFrame(static_cast<uint8_t>(MessageType::Ack), frame.sequence, result, sizeof(result));
            }
            break;

        default:
            sendError(frame.sequence, 3);  // Unsupported host-to-device message type.
            break;
    }
}

void serviceSerialInput() {
    Frame frame;
    while (Serial.available() > 0) {
        const int next = Serial.read();
        if (next < 0) break;
        if (decoder.feed(static_cast<uint8_t>(next), frame)) processFrame(frame);
    }
}

void serviceHeartbeat() {
    const uint32_t now = millis();
    if (static_cast<uint32_t>(now - lastHeartbeatMs) < horizon::board::kHeartbeatIntervalMs) return;
    lastHeartbeatMs = now;

    // Heartbeat v1 keeps the original 5-byte prefix (uptime + AP stations).
    // Appended little-endian heap counters make internal MCU health observable.
    uint8_t payload[13]{};
    writeU32(payload, now);
    payload[4] = accessPointStarted ? static_cast<uint8_t>(WiFi.softAPgetStationNum()) : 0;
    writeU32(payload + 5, ESP.getFreeHeap());
    writeU32(payload + 9, ESP.getMinFreeHeap());
    sendFrame(static_cast<uint8_t>(MessageType::Heartbeat), heartbeatSequence++, payload, sizeof(payload));
}

}  // namespace

void setup() {
    Serial.begin(horizon::board::kSerialBaud, SERIAL_8N1);
    inferenceGridCrc = horizon::hmne::gridCrc();
    accessPointStarted = startConfiguredAccessPoint();
    lastHeartbeatMs = millis();
}

void loop() {
    serviceSerialInput();
    serviceHeartbeat();
}
