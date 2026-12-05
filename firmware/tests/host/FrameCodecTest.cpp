#include "FrameCodec.h"

#include <array>
#include <cassert>
#include <cstdint>
#include <cstring>
#include <iostream>
#include <vector>

using horizon::protocol::Frame;
using horizon::protocol::FrameStreamDecoder;
using horizon::protocol::MessageType;
using horizon::protocol::SequenceTracker;
using namespace horizon::protocol;

namespace {

std::vector<uint8_t> cobsDecodeForTest(const uint8_t* input, size_t length) {
    std::vector<uint8_t> output;
    size_t index = 0;
    while (index < length) {
        const uint8_t code = input[index++];
        assert(code != 0);
        const size_t count = static_cast<size_t>(code - 1);
        assert(index + count <= length);
        output.insert(output.end(), input + index, input + index + count);
        index += count;
        if (code != 0xFF && index < length) output.push_back(0);
    }
    return output;
}

std::vector<uint8_t> cobsEncodeForTest(const uint8_t* input, size_t length) {
    std::vector<uint8_t> output(length + length / 254 + 2, 0);
    size_t readIndex = 0;
    size_t writeIndex = 1;
    size_t codeIndex = 0;
    uint8_t code = 1;
    while (readIndex < length) {
        if (input[readIndex] == 0) {
            output[codeIndex] = code;
            code = 1;
            codeIndex = writeIndex++;
            ++readIndex;
        } else {
            output[writeIndex++] = input[readIndex++];
            ++code;
            if (code == 0xFF) {
                output[codeIndex] = code;
                code = 1;
                codeIndex = writeIndex++;
            }
        }
    }
    output[codeIndex] = code;
    output.resize(writeIndex);
    return output;
}

void appendFrame(const Frame& frame, std::vector<uint8_t>& stream) {
    std::array<uint8_t, kMaxEncodedFrameBytes> encoded{};
    size_t length = 0;
    assert(encodeFrame(frame, encoded.data(), encoded.size(), length));
    stream.insert(stream.end(), encoded.begin(), encoded.begin() + static_cast<std::ptrdiff_t>(length));
}

Frame sampleFrame(uint16_t sequence, MessageType type = MessageType::Ping) {
    Frame frame;
    frame.type = static_cast<uint8_t>(type);
    frame.sequence = sequence;
    frame.timestampMs = 0x78563412;
    const uint8_t payload[] = {0x41, 0x00, 0x42, 0x7E, 0x00};
    frame.payloadLength = sizeof(payload);
    std::memcpy(frame.payload, payload, sizeof(payload));
    return frame;
}

void testCrcKnownAnswer() {
    const uint8_t input[] = "123456789";
    assert(crc16CcittFalse(input, 9) == 0x29B1);
}

void testSharedGoldenVector() {
    Frame frame;
    frame.type = static_cast<uint8_t>(MessageType::Ping);
    frame.sequence = 0x1234;
    frame.timestampMs = 0x78563412;
    frame.payloadLength = 3;
    frame.payload[0] = 0x41;
    frame.payload[1] = 0x00;
    frame.payload[2] = 0x42;

    const std::array<uint8_t, 18> expected = {
        0x03, 0x01, 0x04, 0x04, 0x34, 0x12, 0x03, 0x06,
        0x12, 0x34, 0x56, 0x78, 0x41, 0x04, 0x42, 0x51,
        0x3D, 0x00
    };
    std::array<uint8_t, kMaxEncodedFrameBytes> encoded{};
    size_t length = 0;
    assert(encodeFrame(frame, encoded.data(), encoded.size(), length));
    assert(length == expected.size());
    assert(std::memcmp(encoded.data(), expected.data(), expected.size()) == 0);
}

void testFrameRoundTripAndLittleEndianFields() {
    const Frame input = sampleFrame(0x1234);
    std::array<uint8_t, kMaxEncodedFrameBytes> encoded{};
    size_t encodedLength = 0;
    assert(encodeFrame(input, encoded.data(), encoded.size(), encodedLength));
    assert(encodedLength > 1 && encoded[encodedLength - 1] == 0);

    Frame decoded;
    assert(decodeFrame(encoded.data(), encodedLength - 1, decoded));
    assert(decoded.version == kProtocolVersion);
    assert(decoded.type == static_cast<uint8_t>(MessageType::Ping));
    assert(decoded.sequence == 0x1234);
    assert(decoded.timestampMs == 0x78563412);
    assert(decoded.payloadLength == input.payloadLength);
    assert(std::memcmp(decoded.payload, input.payload, input.payloadLength) == 0);
}

void testRejectInvalidInputs() {
    Frame invalid = sampleFrame(1);
    invalid.version = 2;
    std::array<uint8_t, kMaxEncodedFrameBytes> output{};
    size_t outputLength = 0;
    assert(!encodeFrame(invalid, output.data(), output.size(), outputLength));

    invalid = sampleFrame(1);
    invalid.type = 0xFE;
    assert(!encodeFrame(invalid, output.data(), output.size(), outputLength));

    invalid = sampleFrame(1);
    invalid.payloadLength = kMaxPayloadBytes + 1;
    assert(!encodeFrame(invalid, output.data(), output.size(), outputLength));

    invalid = sampleFrame(1);
    assert(!encodeFrame(invalid, output.data(), 1, outputLength));
    assert(!decodeFrame(nullptr, 1, invalid));
    assert(!decodeFrame(output.data(), 0, invalid));
}

void testRejectCrcAndMalformedCobs() {
    Frame input = sampleFrame(2);
    std::array<uint8_t, kMaxEncodedFrameBytes> encoded{};
    size_t length = 0;
    assert(encodeFrame(input, encoded.data(), encoded.size(), length));

    std::vector<uint8_t> raw = cobsDecodeForTest(encoded.data(), length - 1);
    raw.back() ^= 0x01;  // Corrupt the stored CRC, not the COBS envelope.
    const std::vector<uint8_t> corrupted = cobsEncodeForTest(raw.data(), raw.size());
    Frame decoded;
    assert(!decodeFrame(corrupted.data(), corrupted.size(), decoded));

    const uint8_t malformed[] = {0x05, 0x01};
    assert(!decodeFrame(malformed, sizeof(malformed), decoded));
}

void testStreamSplitConcatenatedNoiseAndRecovery() {
    Frame first = sampleFrame(10);
    Frame second = sampleFrame(11, MessageType::Hello);
    std::vector<uint8_t> stream = {0xAA, 0xBB, 0x00};  // Arbitrary prefix noise, terminated.
    appendFrame(first, stream);
    appendFrame(second, stream);

    FrameStreamDecoder decoder;
    Frame output;
    unsigned received = 0;
    for (uint8_t byte : stream) {
        if (decoder.feed(byte, output)) {
            ++received;
            if (received == 1) assert(output.sequence == 10);
            if (received == 2) assert(output.sequence == 11);
        }
    }
    assert(received == 2);
    assert(decoder.invalidFrameCount() == 1);
}

void testSequenceOrderingAndWrap() {
    SequenceTracker tracker;
    assert(tracker.accept(65534));
    assert(tracker.accept(65535));
    assert(tracker.accept(0));
    assert(!tracker.accept(0));
    assert(!tracker.accept(65535));
    assert(tracker.accept(1));
}

void testSustainedBoundedInput() {
    FrameStreamDecoder decoder;
    Frame output;
    for (size_t i = 0; i < 200000; ++i) {
        const uint8_t value = static_cast<uint8_t>((i % 251) + 1);
        decoder.feed(value, output);
        if (i % 317 == 0) decoder.feed(0, output);
    }
    assert(decoder.invalidFrameCount() <= 1000);
    assert(decoder.overflowCount() > 0);
}

}  // namespace

int main() {
    testCrcKnownAnswer();
    testSharedGoldenVector();
    testFrameRoundTripAndLittleEndianFields();
    testRejectInvalidInputs();
    testRejectCrcAndMalformedCobs();
    testStreamSplitConcatenatedNoiseAndRecovery();
    testSequenceOrderingAndWrap();
    testSustainedBoundedInput();
    std::cout << "FrameCodecTest: 8 test groups passed\n";
    return 0;
}
