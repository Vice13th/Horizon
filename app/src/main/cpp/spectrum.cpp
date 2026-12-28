#include <jni.h>
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <numbers>

namespace {
constexpr int bins = 1024, rows = 18000, rate = 12000;
constexpr double tau = 2 * std::numbers::pi;

struct IQ {
    double i, q;
    IQ operator*(IQ b) const { return {i*b.i - q*b.q, i*b.q + q*b.i}; }
};

IQ phasor(double angle) { return {std::cos(angle), std::sin(angle)}; }

// One worker-local plan for the entire fixture. No allocator in the FFT or row loop.
struct SpectrumPlan {
    IQ data[bins], roots[bins/2];
    int reversed[bins]{};
    double window[bins];
    uint32_t seed = 0x7219acbu;

    SpectrumPlan() {
        for (int i = 0; i < bins/2; ++i) roots[i] = phasor(-tau * i / bins);
        for (int i = 0; i < bins; ++i) {
            reversed[i] = (reversed[i/2] >> 1) | ((i & 1) * (bins/2));
            // Periodic Hann divided by its sum. A bin-centred unit complex tone is 0 dBFS.
            window[i] = (1 - std::cos(tau * i / bins)) / bins;
        }
    }

    double noise() {
        seed ^= seed << 13;
        seed ^= seed >> 17;
        seed ^= seed << 5;
        return (seed / 2147483648.0 - 1) * 0.003;
    }

    void row(double seconds, uint8_t* out) {
        // Independent, locally stationary 85.33 ms snapshots every 100 ms.
        const double z = (seconds - 900) / 25;
        const double amplitude = 0.5 * std::pow(10.0, -1.5 * std::exp(-0.5*z*z));
        const IQ mainStep = phasor(tau * 3000 * std::cos(tau * seconds / 3600) / rate);
        const IQ sideStep = phasor(tau * (-3900 + 240 * std::sin(tau * seconds / 360)) / rate);
        IQ main{amplitude, 0}, side{0, amplitude * 0.125};
        for (int i = 0; i < bins; ++i) {
            data[reversed[i]] = {(main.i + side.i + noise()) * window[i],
                                 (main.q + side.q + noise()) * window[i]};
            main = main * mainStep;
            side = side * sideStep;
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
    for (int r = 0; r < rows; ++r) plan.row(r * 0.1, out + r * bins);
    return JNI_TRUE;
}
