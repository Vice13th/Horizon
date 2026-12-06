#pragma once

#include <stddef.h>
#include <stdint.h>

#include "MessageTypes.h"

namespace horizon::protocol {

static constexpr size_t kHeaderBytes = 11;
static constexpr size_t kCrcBytes = 2;
static constexpr size_t kMaxDecodedFrameBytes = kHeaderBytes + kMaxPayloadBytes + kCrcBytes;
static constexpr size_t kMaxEncodedFrameBytes = kMaxDecodedFrameBytes + 2;

struct Frame {
    uint8_t version = kProtocolVersion;
    uint8_t type = 0;
    uint8_t flags = 0;
    uint16_t sequence = 0;
    uint16_t payloadLength = 0;
    uint32_t timestampMs = 0;
    uint8_t payload[kMaxPayloadBytes]{};
};

uint16_t crc16CcittFalse(const uint8_t* data, size_t length);
bool encodeFrame(const Frame& frame, uint8_t* output, size_t outputCapacity, size_t& outputLength);
bool decodeFrame(const uint8_t* encoded, size_t encodedLength, Frame& output);

class FrameStreamDecoder {
public:
    bool feed(uint8_t value, Frame& output);
    uint32_t invalidFrameCount() const { return invalidFrameCount_; }
    uint32_t overflowCount() const { return overflowCount_; }
    void reset();

private:
    uint8_t encoded_[kMaxEncodedFrameBytes]{};
    size_t encodedLength_ = 0;
    bool dropping_ = false;
    uint32_t invalidFrameCount_ = 0;
    uint32_t overflowCount_ = 0;
};

class SequenceTracker {
public:
    bool accept(uint16_t sequence);
    void reset() { initialized_ = false; last_ = 0; }

private:
    bool initialized_ = false;
    uint16_t last_ = 0;
};

}  // namespace horizon::protocol
