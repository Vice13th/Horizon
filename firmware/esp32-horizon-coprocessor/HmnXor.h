#pragma once

// Independent HNN8 v1 seed-1 XOR fixture, 2-8-1. Inference only.
// hnn8_int8_seed1.bin SHA256 9819dc0a1ab854316e918a47e98cf7f52a2f4e333a0ccc19e0af36519a5fe596
#include <stdint.h>

namespace horizon::hmne {
constexpr int8_t kW1[] = {
    127, -99, -50, -51, -3, -1, 29, 26, -52, 80, 15, 11, 82, -114, -79, -81,
};
constexpr int32_t kB1[] = {
    5475, -1237, -1830, -5394, 2949, -2242, -4613, 1860,
};
constexpr int8_t kTanh[] = {
    -127, -127, -127, -127, -127, -127, -127, -127, -127, -127, -127, -127, -127, -127, -127, -127,
    -127, -127, -127, -127, -127, -127, -127, -127, -127, -127, -127, -127, -127, -127, -127, -127,
    -127, -127, -127, -127, -127, -127, -127, -127, -126, -126, -126, -126, -126, -126, -126, -126,
    -126, -126, -126, -126, -126, -126, -126, -125, -125, -125, -125, -125, -125, -125, -125, -124,
    -124, -124, -124, -124, -123, -123, -123, -122, -122, -122, -121, -121, -121, -120, -120, -119,
    -119, -118, -117, -117, -116, -115, -114, -113, -113, -112, -110, -109, -108, -107, -106, -104,
    -103, -101, -99, -98, -96, -94, -92, -89, -87, -85, -82, -80, -77, -74, -71, -68,
    -65, -61, -58, -54, -50, -47, -43, -39, -35, -31, -26, -22, -18, -13, -9, -4,
    0, 4, 9, 13, 18, 22, 26, 31, 35, 39, 43, 47, 50, 54, 58, 61,
    65, 68, 71, 74, 77, 80, 82, 85, 87, 89, 92, 94, 96, 98, 99, 101,
    103, 104, 106, 107, 108, 109, 110, 112, 113, 113, 114, 115, 116, 117, 117, 118,
    119, 119, 120, 120, 121, 121, 121, 122, 122, 122, 123, 123, 123, 124, 124, 124,
    124, 124, 125, 125, 125, 125, 125, 125, 125, 125, 126, 126, 126, 126, 126, 126,
    126, 126, 126, 126, 126, 126, 126, 126, 126, 127, 127, 127, 127, 127, 127, 127,
    127, 127, 127, 127, 127, 127, 127, 127, 127, 127, 127, 127, 127, 127, 127, 127,
    127, 127, 127, 127, 127, 127, 127, 127, 127, 127, 127, 127, 127, 127, 127, 127,
};
constexpr int8_t kW2[] = {
    -127, -44, -14, -37, -48, -19, 95, -77,
};
constexpr int32_t kB2 = 2331;
constexpr int64_t kMultiplier = 1538957652;
constexpr int kShift = 38;

constexpr uint32_t kGridCrc = 0x3eb912d8U;

// Signed input includes -128. Products are widened before requantization.
inline int32_t infer(int8_t x, int8_t y) {
    int32_t logit = kB2;
    for (int j = 0; j < 8; ++j) {
        const int32_t sum = kB1[j] + x * kW1[2 * j] + y * kW1[2 * j + 1];
        const int64_t rounded = sum * kMultiplier + (INT64_C(1) << (kShift - 1));
        // Explicit floor division by 2^shift, including negative values.
        const int64_t q = rounded >= 0 ? rounded >> kShift : -1 - ((-1 - rounded) >> kShift);
        const int index = static_cast<int>(q < -127 ? -127 : q > 127 ? 127 : q) + 128;
        logit += kTanh[index] * kW2[j];
    }
    return logit;
}

// CRC32 of all signed int32 little-endian logits, in acc_grid_seed1.bin order.
inline uint32_t gridCrc() {
    uint32_t crc = 0xffffffffU;
    for (int y = -128; y < 128; ++y) {
        for (int x = -128; x < 128; ++x) {
            uint32_t word = static_cast<uint32_t>(infer(static_cast<int8_t>(x), static_cast<int8_t>(y)));
            for (int i = 0; i < 4; ++i) {
                crc ^= word & 0xffU;
                word >>= 8;
                for (int bit = 0; bit < 8; ++bit) {
                    crc = (crc >> 1) ^ ((crc & 1U) ? 0xedb88320U : 0U);
                }
            }
        }
    }
    return ~crc;
}
}  // namespace horizon::hmne
