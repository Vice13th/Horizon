#include <jni.h>
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <numbers>

namespace {
constexpr int bins = 1024, rows = 18000, rate = 12000;
constexpr int block = rate / 10, block_bytes = 4 * block, max_blocks = 100;
constexpr double tau = 2 * std::numbers::pi;

struct IQ {
    double i, q;
    IQ operator*(IQ b) const { return {i*b.i - q*b.q, i*b.q + q*b.i}; }
};

IQ phasor(double angle) { return {std::cos(angle), std::sin(angle)}; }

// Integrals of the two Doppler curves. Anchor each block to absolute phase,
// then rotate by the mean frequency so adjacent blocks share a phase boundary.
IQ phases(double t) {
    return {3000 * 3600 * std::sin(tau * t / 3600),
            tau * (0.25 - 3900 * t) + 240 * 360 * (1 - std::cos(tau * t / 360))};
}

void store16(uint8_t* p, double value) {
    // The two tones and noise are bounded by 0.566 of full scale.
    const auto v = static_cast<uint16_t>(static_cast<int16_t>(value * 32768.0));
    p[0] = static_cast<uint8_t>(v);
    p[1] = static_cast<uint8_t>(v >> 8);
}

double load16(const uint8_t* p) {
    return static_cast<int16_t>(p[0] | (p[1] << 8)) / 32768.0;
}

// Always synthesize from the canonical block start, including for partial reads.
// This keeps arbitrary overlapping snapshots byte-identical.
[[gnu::noinline]] void synthesize(int row, uint8_t* out) {
    const double seconds = row * 0.1;
    const double z = (seconds - 900) / 25;
    const double amplitude = 0.5 * std::pow(10.0, -1.5 * std::exp(-0.5*z*z));
    const IQ start = phases(seconds), end = phases((row + 1) * 0.1);
    const IQ mainStep = phasor((end.i - start.i) / block);
    const IQ sideStep = phasor((end.q - start.q) / block);
    IQ main = phasor(start.i) * IQ{amplitude, 0};
    IQ side = phasor(start.q) * IQ{amplitude * 0.125, 0};
    uint32_t seed = 0x7219acbu + static_cast<uint32_t>(row) * 0x9e3779b9u;
    auto noise = [&seed]() {
        seed ^= seed << 13;
        seed ^= seed >> 17;
        seed ^= seed << 5;
        return (seed / 2147483648.0 - 1) * 0.003;
    };
    for (int i = 0; i < block; ++i, out += 4) {
        store16(out, main.i + side.i + noise());
        store16(out + 2, main.q + side.q + noise());
        main = main * mainStep;
        side = side * sideStep;
    }
}

// One worker-local plan for the entire fixture. No allocator in the FFT or row loop.
struct SpectrumPlan {
    IQ data[bins], roots[bins/2];
    int reversed[bins]{};
    double window[bins];

    SpectrumPlan() {
        for (int i = 0; i < bins/2; ++i) roots[i] = phasor(-tau * i / bins);
        for (int i = 0; i < bins; ++i) {
            reversed[i] = (reversed[i/2] >> 1) | ((i & 1) * (bins/2));
            // Periodic Hann divided by its sum. A bin-centred unit complex tone is 0 dBFS.
            window[i] = (1 - std::cos(tau * i / bins)) / bins;
        }
    }

    [[gnu::noinline]] void row(const uint8_t* in, uint8_t* out) {
        for (int i = 0; i < bins; ++i, in += 4) {
            data[reversed[i]] = {load16(in) * window[i], load16(in + 2) * window[i]};
        }
        for (int n = 2; n <= bins; n *= 2) {
            for (int start = 0; start < bins; start += n) {
                for (int k = 0; k < n/2; ++k) {
                    const IQ a = data[start+k];
                    const IQ b = data[start+k+n/2] * roots[k * (bins/n)];
                    data[start+k] = {a.i + b.i, a.q + b.q};
                    data[start+k+n/2] = {a.i - b.i, a.q - b.q};
                }
            }
        }
        for (int k = 0; k < bins; ++k) {
            const IQ v = data[k ^ (bins/2)];
            const double power = v.i*v.i + v.q*v.q;
            const double db = 10 * std::log10(std::clamp(power, 1e-12, 1.0));
            out[k] = static_cast<uint8_t>((db + 120) * (255.0 / 120) + 0.5);
        }
    }
};
}

extern "C" JNIEXPORT jboolean JNICALL
Java_horizon_satscope_Spectrum_fill(JNIEnv* env, jobject, jobject buffer) {
    auto* out = static_cast<uint8_t*>(env->GetDirectBufferAddress(buffer));
    if (!out || env->GetDirectBufferCapacity(buffer) != rows * bins) return JNI_FALSE;
    SpectrumPlan plan;
    uint8_t iq[block_bytes];
    for (int r = 0; r < rows; ++r) {
        synthesize(r, iq);
        plan.row(iq, out + r * bins);
    }
    return JNI_TRUE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_horizon_satscope_Spectrum_renderIq(JNIEnv* env, jobject, jlong start, jobject buffer) {
    auto* out = static_cast<uint8_t*>(env->GetDirectBufferAddress(buffer));
    const auto bytes = env->GetDirectBufferCapacity(buffer);
    if (!out || bytes <= 0 || bytes % 4 || bytes > max_blocks * block_bytes ||
        start < 0 || start > rows * block - bytes / 4) return JNI_FALSE;
    uint8_t iq[block_bytes];
    int left = static_cast<int>(bytes / 4);
    while (left > 0) {
        const int offset = static_cast<int>(start % block);
        const int count = std::min(left, block - offset);
        synthesize(static_cast<int>(start / block), iq);
        std::memcpy(out, iq + offset * 4, count * 4);
        out += count * 4;
        start += count;
        left -= count;
    }
    return JNI_TRUE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_horizon_satscope_Spectrum_transform(JNIEnv* env, jobject, jobject input, jobject output) {
    const auto* in = static_cast<const uint8_t*>(env->GetDirectBufferAddress(input));
    auto* out = static_cast<uint8_t*>(env->GetDirectBufferAddress(output));
    const auto bytes = env->GetDirectBufferCapacity(input);
    if (!in || !out || bytes <= 0 || bytes % block_bytes || bytes > max_blocks * block_bytes ||
        env->GetDirectBufferCapacity(output) != bytes / block_bytes * bins) return JNI_FALSE;
    SpectrumPlan plan;
    for (int r = 0; r < bytes / block_bytes; ++r) plan.row(in + r * block_bytes, out + r * bins);
    return JNI_TRUE;
}
