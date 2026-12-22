#include <Arduino.h>
#include <WiFi.h>
#include <lwip/sockets.h>
#include <string.h>

#if defined(__has_include)
#if __has_include("secrets.h")
#include "secrets.h"
#endif
#endif

#include "config/BoardConfig.h"
#include "HmnXor.h"
#include "TrainerFp32.h"
#include "BoardBle.h"
#include "protocol/FrameCodec.h"
#include "protocol/MessageTypes.h"

// Arduino CLI compiles sketch-root .cpp files; include this nested translation unit explicitly.
#include "protocol/FrameCodec.cpp"

using namespace horizon::protocol;

namespace {

FrameStreamDecoder bleDecoder;
SequenceTracker bleSequence;
bool bleReply=false, bleHello=false;
FrameStreamDecoder decoder;
SequenceTracker commandSequence;
FrameStreamDecoder tcpDecoder;
SequenceTracker tcpSequence;
WiFiServer tcpServer(3333);
WiFiClient tcpClient;
constexpr uint32_t kTcpHelloTimeoutMs = 5000;
constexpr uint32_t kTcpIdleTimeoutMs = 30000;
uint32_t tcpActivityMs = 0;
bool tcpHello = false;
bool tcpReply = false;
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

void closeTcpSession() {
    tcpClient.stop();
    tcpHello = false;
    tcpActivityMs = 0;
    tcpDecoder.reset();
    tcpSequence.reset();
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
        if (bleReply) {
            boardBleSend(encoded, encodedLength);
        } else if (tcpReply) {
            // NetworkClient inherits Print::availableForWrite (always zero).
            // Never wait behind a stalled peer or append to a partial frame.
            const int fd = tcpClient.fd();
            if (fd < 0 || ::send(fd, encoded, encodedLength, MSG_DONTWAIT) != static_cast<int>(encodedLength)) {
                closeTcpSession();
            }
        } else Serial.write(encoded, encodedLength);
    }
}

void sendCapabilities(uint16_t sequence) {
    uint8_t payload[17]{};
    payload[0] = kProtocolVersion;
    payload[1] = 1;  // Firmware major.
    payload[2] = 3;  // 1.3: read-only training telemetry, TCP and BLE.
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

// Single writer on loopTask. The immutable HNN8 weights cannot be replaced by a trial.
struct TrainingRun {
    hmne::Trial trial{1};
    uint8_t seed=1, passed=0, state=0;
    float initial=0;
    uint32_t started=0, elapsed=0, workUs=0, baselineHeap=0, minHeap=0;
    uint8_t records[20][28]{};

    void begin() {
        started=millis();
        baselineHeap=minHeap=ESP.getFreeHeap();
    }
    void tick() {
        if (state) return;
        const uint32_t start=micros();
        if (trial.epoch==0) {
            hmne::Model grad{};
            unsigned n;
            initial=hmne::evaluate(trial.model,grad,n);
        }
        minHeap=min(minHeap,ESP.getFreeHeap());
        if (millis()-started>=60000u || minHeap<16384u) {
            trial.cancel();
            state=2;
        }
        for (int i=0;i<8 && trial.state==hmne::State::Running;i++) trial.step();
        workUs+=micros()-start;
        elapsed=millis()-started;
        if (trial.state==hmne::State::Running) return;
        if (trial.state==hmne::State::Passed) ++passed;
        auto r=records[seed-1];
        r[0]=seed; r[1]=uint8_t(trial.state); r[2]=trial.correct;
        hmne::Model original=hmne::init(seed);
        r[3]=memcmp(original.w,trial.model.w,sizeof(original.w))!=0;
        writeU32(r+4,trial.epoch);
        memcpy(r+8,&initial,4);
        memcpy(r+12,&trial.loss,4);
        writeU32(r+16,elapsed);
        writeU32(r+20,baselineHeap);
        writeU32(r+24,minHeap);
        if (state || trial.state==hmne::State::Invalid) { state=2; return; }
        if (seed==20) { state=passed>=19 ? 1 : 2; return; }
        trial=hmne::Trial(++seed);
        trial.loss=initial=0;
    }
    void report(uint16_t seq) {
        uint8_t b[40]={'T','R','N','1',state,seed,passed,uint8_t(trial.correct)};
        writeU32(b+8,trial.epoch);
        memcpy(b+12,&initial,4);
        memcpy(b+16,&trial.loss,4);
        writeU32(b+20,elapsed);
        writeU32(b+24,ESP.getFreeHeap());
        writeU32(b+28,ESP.getMinFreeHeap());
        writeU32(b+32,uxTaskGetStackHighWaterMark(nullptr));
        writeU32(b+36,workUs);
        sendFrame(uint8_t(MessageType::Ack),seq,b,sizeof(b));
    }
};
TrainingRun training;

void processFrame(const Frame& frame) {
    SequenceTracker& sequence = bleReply ? bleSequence : tcpReply ? tcpSequence : commandSequence;
    if (frame.type == static_cast<uint8_t>(MessageType::Hello)) {
        // HELLO resets only the requesting link.
        if ((tcpReply || bleReply) && frame.payloadLength != 0) {
            sendError(frame.sequence, 2);
            return;
        }
        sequence.reset();
        if (bleReply) bleHello=true;
        if (tcpReply) {
            tcpHello = true;
            tcpActivityMs = millis();
        }
        sequence.accept(frame.sequence);
        sendCapabilities(frame.sequence);
        return;
    }

    if ((bleReply && !bleHello) || (tcpReply && !tcpHello) || !sequence.accept(frame.sequence)) {
        sendError(frame.sequence, 1);  // Duplicate or out-of-order sequence.
        return;
    }

    switch (static_cast<MessageType>(frame.type)) {
        case MessageType::Ping:
            if (tcpReply) tcpActivityMs = millis();
            sendFrame(
                static_cast<uint8_t>(MessageType::Pong),
                frame.sequence,
                frame.payload,
                frame.payloadLength
            );
            break;

        case MessageType::Command:
            // Read-only diagnostics. Trial records are serial-only.
            if (frame.payloadLength==4 && !memcmp(frame.payload,"TRN1",4)) {
                if (tcpReply) tcpActivityMs=millis();
                training.report(frame.sequence);
                break;
            }
            if (!tcpReply && !bleReply && frame.payloadLength==5 &&
                !memcmp(frame.payload,"TRN1",4) && frame.payload[4]>=1 && frame.payload[4]<=20) {
                sendFrame(uint8_t(MessageType::Ack),frame.sequence,training.records[frame.payload[4]-1],28);
                break;
            }
            if ((frame.payloadLength != 4 && frame.payloadLength != 6) ||
                memcmp(frame.payload, "HNN8", 4) != 0) {
                sendError(frame.sequence, 2);
            } else if (frame.payloadLength == 4) {
                if (tcpReply) tcpActivityMs = millis();
                uint8_t status[9] = {'H', 'N', 'N', '8', 0};
                status[4] = inferenceGridCrc == horizon::hmne::kGridCrc;
                writeU32(status + 5, inferenceGridCrc);
                sendFrame(static_cast<uint8_t>(MessageType::Ack), frame.sequence, status, sizeof(status));
            } else if (inferenceGridCrc != horizon::hmne::kGridCrc) {
                sendError(frame.sequence, 4);
            } else {
                if (tcpReply) tcpActivityMs = millis();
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
    for (unsigned budget = 0; budget < 512 && Serial.available() > 0; ++budget) {
        const int next = Serial.read();
        if (next < 0) break;
        if (decoder.feed(static_cast<uint8_t>(next), frame)) processFrame(frame);
    }
}

void serviceTcpInput() {
    if (!accessPointStarted) return;
    // Only valid inbound requests extend the lease. A partial HELLO,
    // malformed traffic and outbound heartbeats cannot monopolize the slot.
    if (tcpClient.fd() >= 0) {
        const uint32_t limit = tcpHello ? kTcpIdleTimeoutMs : kTcpHelloTimeoutMs;
        if (!tcpClient.connected() || static_cast<uint32_t>(millis() - tcpActivityMs) >= limit) {
            closeTcpSession();
        }
    }
    if (tcpClient.fd() < 0) {
        tcpClient = tcpServer.accept();
        if (tcpClient.fd() < 0) return;
        tcpActivityMs = millis();
        tcpClient.setNoDelay(true);
    }
    Frame frame;
    tcpReply = true;
    for (unsigned budget = 0; budget < 512 && tcpClient.available() > 0; ++budget) {
        const int next = tcpClient.read();
        if (next < 0) break;
        if (tcpDecoder.feed(static_cast<uint8_t>(next), frame)) {
            processFrame(frame);
            if (tcpClient.fd() < 0) break;
        }
    }
    tcpReply = false;
    // NetworkClient may stop itself on a socket read error.
    if (tcpClient.fd() < 0) closeTcpSession();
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
    const uint16_t seq = heartbeatSequence++;
    sendFrame(static_cast<uint8_t>(MessageType::Heartbeat), seq, payload, sizeof(payload));
    if (tcpHello && tcpClient.connected()) {
        tcpReply = true;
        sendFrame(static_cast<uint8_t>(MessageType::Heartbeat), seq, payload, sizeof(payload));
        tcpReply = false;
    }
}

}  // namespace

void boardBleReceive(int value) {
    if (value<0) {
        bleDecoder.reset();
        bleSequence.reset();
        bleHello=false;
        return;
    }
    Frame f;
    if (bleDecoder.feed(uint8_t(value),f)) {
        bleReply=true;
        processFrame(f);
        bleReply=false;
    }
}

void setup() {
    Serial.begin(horizon::board::kSerialBaud, SERIAL_8N1);
    inferenceGridCrc = horizon::hmne::gridCrc();
    accessPointStarted = startConfiguredAccessPoint();
    if (accessPointStarted) tcpServer.begin();
    boardBleBegin();
    training.begin();
    lastHeartbeatMs = millis();
}

void loop() {
    serviceSerialInput();
    serviceTcpInput();
    boardBlePoll();
    serviceHeartbeat();
    training.tick();
    delay(1);
}
