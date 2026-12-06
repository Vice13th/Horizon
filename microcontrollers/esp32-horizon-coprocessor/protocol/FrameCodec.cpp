#include "FrameCodec.h"

#include <string.h>
#include <stddef.h>

namespace horizon::protocol {
namespace {

bool cobsEncode(const uint8_t* input, size_t length, uint8_t* output, size_t capacity, size_t& outputLength) {
    if (output == nullptr || capacity == 0 || (input == nullptr && length != 0)) return false;
    size_t readIndex = 0;
    size_t writeIndex = 1;
    size_t codeIndex = 0;
    uint8_t code = 1;

    while (readIndex < length) {
        if (input[readIndex] == 0) {
            if (codeIndex >= capacity) return false;
            output[codeIndex] = code;
            code = 1;
            codeIndex = writeIndex++;
            if (writeIndex > capacity) return false;
            ++readIndex;
        } else {
            if (writeIndex >= capacity) return false;
            output[writeIndex++] = input[readIndex++];
            ++code;
            if (code == 0xFF) {
                output[codeIndex] = code;
                code = 1;
                codeIndex = writeIndex++;
                if (writeIndex > capacity) return false;
            }
        }
    }

    if (codeIndex >= capacity || writeIndex > capacity) return false;
    output[codeIndex] = code;
    outputLength = writeIndex;
    return true;
}

bool cobsDecode(const uint8_t* input, size_t length, uint8_t* output, size_t capacity, size_t& outputLength) {
    if (input == nullptr || output == nullptr || length == 0) return false;
    size_t readIndex = 0;
    size_t writeIndex = 0;

    while (readIndex < length) {
        const uint8_t code = input[readIndex++];
        if (code == 0) return false;
        const size_t copyLength = static_cast<size_t>(code - 1);
        if (readIndex + copyLength > length || writeIndex + copyLength > capacity) return false;
        for (size_t i = 0; i < copyLength; ++i) output[writeIndex++] = input[readIndex++];
        if (code != 0xFF && readIndex < length) {
            if (writeIndex >= capacity) return false;
            output[writeIndex++] = 0;
        }
    }

    outputLength = writeIndex;
    return true;
}

uint16_t readU16(const uint8_t* data) {
    return static_cast<uint16_t>(data[0]) |
           static_cast<uint16_t>(static_cast<uint16_t>(data[1]) << 8);
}

uint32_t readU32(const uint8_t* data) {
    return static_cast<uint32_t>(data[0]) |
           (static_cast<uint32_t>(data[1]) << 8) |
           (static_cast<uint32_t>(data[2]) << 16) |
           (static_cast<uint32_t>(data[3]) << 24);
}

void writeU16(uint8_t* data, uint16_t value) {
    data[0] = static_cast<uint8_t>(value & 0xFF);
    data[1] = static_cast<uint8_t>((value >> 8) & 0xFF);
}

void writeU32(uint8_t* data, uint32_t value) {
    data[0] = static_cast<uint8_t>(value & 0xFF);
    data[1] = static_cast<uint8_t>((value >> 8) & 0xFF);
    data[2] = static_cast<uint8_t>((value >> 16) & 0xFF);
    data[3] = static_cast<uint8_t>((value >> 24) & 0xFF);
}

}  // namespace

uint16_t crc16CcittFalse(const uint8_t* data, size_t length) {
    uint16_t crc = 0xFFFF;
    for (size_t i = 0; i < length; ++i) {
        crc ^= static_cast<uint16_t>(data[i]) << 8;
        for (uint8_t bit = 0; bit < 8; ++bit) {
            crc = (crc & 0x8000) != 0
                ? static_cast<uint16_t>((crc << 1) ^ 0x1021)
                : static_cast<uint16_t>(crc << 1);
        }
    }
    return crc;
}

bool encodeFrame(const Frame& frame, uint8_t* output, size_t outputCapacity, size_t& outputLength) {
    outputLength = 0;
    if (output == nullptr || frame.version != kProtocolVersion ||
        !isSupportedMessageType(frame.type) || frame.payloadLength > kMaxPayloadBytes) return false;

    uint8_t raw[kMaxDecodedFrameBytes]{};
    raw[0] = frame.version;
    raw[1] = frame.type;
    raw[2] = frame.flags;
    writeU16(raw + 3, frame.sequence);
    writeU16(raw + 5, frame.payloadLength);
    writeU32(raw + 7, frame.timestampMs);
    if (frame.payloadLength > 0) memcpy(raw + kHeaderBytes, frame.payload, frame.payloadLength);
    const size_t contentLength = kHeaderBytes + frame.payloadLength;
    writeU16(raw + contentLength, crc16CcittFalse(raw, contentLength));

    size_t encodedLength = 0;
    if (outputCapacity < 2 || !cobsEncode(raw, contentLength + kCrcBytes, output,
                                          outputCapacity - 1, encodedLength)) return false;
    if (encodedLength >= outputCapacity) return false;
    output[encodedLength] = 0;
    outputLength = encodedLength + 1;
    return true;
}

bool decodeFrame(const uint8_t* encoded, size_t encodedLength, Frame& output) {
    if (encoded == nullptr || encodedLength == 0 || encodedLength > kMaxEncodedFrameBytes - 1) return false;
    uint8_t raw[kMaxDecodedFrameBytes]{};
    size_t rawLength = 0;
    if (!cobsDecode(encoded, encodedLength, raw, sizeof(raw), rawLength)) return false;
    if (rawLength < kHeaderBytes + kCrcBytes) return false;
    if (raw[0] != kProtocolVersion || !isSupportedMessageType(raw[1])) return false;

    const uint16_t payloadLength = readU16(raw + 5);
    if (payloadLength > kMaxPayloadBytes || rawLength != kHeaderBytes + payloadLength + kCrcBytes) return false;
    const uint16_t receivedCrc = readU16(raw + rawLength - kCrcBytes);
    if (crc16CcittFalse(raw, rawLength - kCrcBytes) != receivedCrc) return false;

    output.version = raw[0];
    output.type = raw[1];
    output.flags = raw[2];
    output.sequence = readU16(raw + 3);
    output.payloadLength = payloadLength;
    output.timestampMs = readU32(raw + 7);
    if (payloadLength > 0) memcpy(output.payload, raw + kHeaderBytes, payloadLength);
    return true;
}

bool FrameStreamDecoder::feed(uint8_t value, Frame& output) {
    if (value == 0) {
        if (dropping_) {
            dropping_ = false;
            encodedLength_ = 0;
            return false;
        }
        if (encodedLength_ == 0) return false;
        const bool valid = decodeFrame(encoded_, encodedLength_, output);
        encodedLength_ = 0;
        if (!valid) ++invalidFrameCount_;
        return valid;
    }

    if (dropping_) return false;
    if (encodedLength_ >= sizeof(encoded_)) {
        encodedLength_ = 0;
        dropping_ = true;
        ++overflowCount_;
        return false;
    }
    encoded_[encodedLength_++] = value;
    return false;
}

void FrameStreamDecoder::reset() {
    encodedLength_ = 0;
    dropping_ = false;
    invalidFrameCount_ = 0;
    overflowCount_ = 0;
}

bool SequenceTracker::accept(uint16_t sequence) {
    if (!initialized_) {
        initialized_ = true;
        last_ = sequence;
        return true;
    }
    const uint16_t delta = static_cast<uint16_t>(sequence - last_);
    if (delta == 0 || delta >= 0x8000) return false;
    last_ = sequence;
    return true;
}

}  // namespace horizon::protocol
