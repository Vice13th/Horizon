#include <jni.h>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <limits>
#include <numbers>
#include <new>

// Synchronous BPSK reference receiver for the offline continuity fixture.
// Integrate and dump at 12 kHz, then slice ten baseband values per bit.
// One receiver per stream. Changing sample duration cannot reset a partial bit.
namespace {
constexpr int clock_hz = 14'400'000;
constexpr int base_ticks = clock_hz / 12'000;

struct Receiver {
    double phase = 0, step = 0, sum = 0, symbol = 0;
    int sample_ticks = 0, remaining = base_ticks, base_count = 0, bits = 0;
    uint32_t word = 0;

    void configure(int hz, int offset) {
        sample_ticks = clock_hz / hz;
        step = 2.0 * std::numbers::pi * offset / hz;
    }

    bool sample(int16_t i, int16_t q) {
        const double mixed = i * std::cos(phase) + q * std::sin(phase);
        phase += step;
        if (phase >= std::numbers::pi) phase -= 2 * std::numbers::pi;
        if (phase < -std::numbers::pi) phase += 2 * std::numbers::pi;
        int ticks = sample_ticks;
        // Split a sample straddling a decimation boundary after a rate change.
        bool ready = false;
        while (ticks > 0) {
            const int n = ticks < remaining ? ticks : remaining;
            sum += mixed * n;
            ticks -= n;
            remaining -= n;
            if (remaining != 0) break;
            remaining = base_ticks;
            symbol += sum;
            sum = 0;
            if (++base_count == 10) {
                base_count = 0;
                word = (word << 1) | (symbol > 0);
                symbol = 0;
                if (++bits == 32) {
                    bits = 0;
                    ready = true;
                }
            }
        }
        return ready;
    }
};

int16_t le16(const uint8_t* p) {
    return static_cast<int16_t>(p[0] | (p[1] << 8));
}
}

extern "C" JNIEXPORT jlong JNICALL
Java_horizon_satscope_NativeReceiver_create(JNIEnv*, jobject) {
    return reinterpret_cast<jlong>(new (std::nothrow) Receiver{});
}

extern "C" JNIEXPORT void JNICALL
Java_horizon_satscope_NativeReceiver_destroy(JNIEnv*, jobject, jlong address) {
    delete reinterpret_cast<Receiver*>(address);
}

// Read only at replay checkpoints. Hard decisions alone can hide a sub-quarter-cycle reset.
extern "C" JNIEXPORT jdouble JNICALL
Java_horizon_satscope_NativeReceiver_phase(JNIEnv*, jobject, jlong address) {
    const auto* rx = reinterpret_cast<const Receiver*>(address);
    return rx ? rx->phase : std::numeric_limits<double>::quiet_NaN();
}

extern "C" JNIEXPORT jint JNICALL
Java_horizon_satscope_NativeReceiver_consume(JNIEnv* env, jobject, jlong address,
        jobject input, jint count, jint hz, jint offset, jobject output) {
    auto* rx = reinterpret_cast<Receiver*>(address);
    const auto* in = static_cast<const uint8_t*>(env->GetDirectBufferAddress(input));
    auto* out = static_cast<uint8_t*>(env->GetDirectBufferAddress(output));
    if (!rx || !in || !out || count < 1 || count > 4096 ||
        env->GetDirectBufferCapacity(input) < count * 4 ||
        env->GetDirectBufferCapacity(output) < count * 4 ||
        hz < 12000 || clock_hz % hz != 0 || offset <= -hz/2 || offset >= hz/2) return -1;
    rx->configure(hz, offset);
    int frames = 0;
    for (int k = 0; k < count; ++k, in += 4) {
        if (rx->sample(le16(in), le16(in + 2))) {
            std::memcpy(out + frames * 4, &rx->word, 4);
            ++frames;
        }
    }
    return frames;
}
