#pragma once
#include <Arduino.h>
#include <NimBLEDevice.h>

// One read-only NUS peer. Parsing and responses stay on the Arduino loop.
extern void boardBleReceive(int value);
namespace board_ble {
constexpr char kName[] = "Horizon-HMNE";
constexpr char kService[] = "6e400001-b5a3-f393-e0a9-e50e24dcca9e";
constexpr uint16_t kNone = BLE_HS_CONN_HANDLE_NONE;
constexpr size_t kChunk = 20;
struct Ring {
    uint8_t bytes[512];
    size_t head = 0, count = 0;
    bool push(const uint8_t* src, size_t n) {
        if (n > sizeof(bytes) - count) return false;
        while (n--) {
            bytes[(head + count) % sizeof(bytes)] = *src++;
            ++count;
        }
        return true;
    }
    size_t pop(uint8_t* dst) {
        size_t n = 0;
        while (count && n < kChunk) {
            dst[n++] = bytes[head];
            head = (head + 1) % sizeof(bytes);
            --count;
        }
        return n;
    }
};
static Ring rx, tx;
static NimBLEServer* server = nullptr;
static NimBLECharacteristic* output = nullptr;
static portMUX_TYPE mux = portMUX_INITIALIZER_UNLOCKED;
static uint16_t peer = kNone;
static bool subscribed = false, reset = false, fault = false;
static uint32_t generation = 0;

// Caller holds mux. A truncated COBS stream requires a new HELLO.
inline void clear(bool overflow = false) {
    rx.count = tx.count = 0;
    reset = true;
    subscribed = false;
    fault = overflow;
    ++generation;
}

struct Events final : NimBLEServerCallbacks, NimBLECharacteristicCallbacks {
    void onConnect(NimBLEServer* s, NimBLEConnInfo& info) override {
        portENTER_CRITICAL(&mux);
        const bool busy = peer != kNone;
        if (!busy) {
            clear();
            peer = info.getConnHandle();
        }
        portEXIT_CRITICAL(&mux);
        if (busy) s->disconnect(info);
    }
    void onDisconnect(NimBLEServer*, NimBLEConnInfo& info, int) override {
        portENTER_CRITICAL(&mux);
        if (info.getConnHandle() == peer) {
            clear();
            peer = kNone;
        }
        portEXIT_CRITICAL(&mux);
    }
    void onSubscribe(NimBLECharacteristic*, NimBLEConnInfo& info, uint16_t flags) override {
        portENTER_CRITICAL(&mux);
        if (info.getConnHandle() == peer && !fault) {
            if (flags & 1) subscribed = true;
            else clear();
        }
        portEXIT_CRITICAL(&mux);
    }
    void onWrite(NimBLECharacteristic* c, NimBLEConnInfo& info) override {
        const auto data = c->getValue();
        portENTER_CRITICAL(&mux);
        if (peer == info.getConnHandle() && subscribed &&
            (data.size() > kChunk || !rx.push(data.data(), data.size()))) clear(true);
        portEXIT_CRITICAL(&mux);
    }
};
}  // namespace board_ble

inline bool boardBleBegin() {
    using namespace board_ble;
    static Events events;
    if (!NimBLEDevice::init(kName)) return false;
    server = NimBLEDevice::createServer();
    if (!server) return false;
    server->setCallbacks(&events, false);
    server->advertiseOnDisconnect(true);
    auto* service = server->createService(kService);
    if (!service) return false;
    auto* input = service->createCharacteristic("6e400002-b5a3-f393-e0a9-e50e24dcca9e", NIMBLE_PROPERTY::WRITE, kChunk);
    output = service->createCharacteristic("6e400003-b5a3-f393-e0a9-e50e24dcca9e", NIMBLE_PROPERTY::NOTIFY, kChunk);
    if (!input || !output) return false;
    input->setCallbacks(&events);
    output->setCallbacks(&events);
    if (!server->start()) return false;
    auto* adv = NimBLEDevice::getAdvertising();
    if (!adv) return false;
    adv->enableScanResponse(true);
    return adv->addServiceUUID(kService) && adv->setName(kName) && adv->start();
}

inline bool boardBleSend(const uint8_t* data, size_t len) {
    using namespace board_ble;
    portENTER_CRITICAL(&mux);
    bool ok = subscribed && !reset && data && len;
    if (ok && !tx.push(data, len)) {
        clear(true);
        ok = false;
    }
    portEXIT_CRITICAL(&mux);
    return ok;
}

inline void boardBlePoll() {
    using namespace board_ble;
    uint8_t buf[kChunk];
    portENTER_CRITICAL(&mux);
    const bool flush = reset;
    reset = false;
    const bool drop = fault;
    const uint16_t handle = peer;
    const uint32_t epoch = generation;
    const size_t n = rx.pop(buf);
    portEXIT_CRITICAL(&mux);
    if (flush) boardBleReceive(-1);
    if (drop) {
        if (handle != kNone && server) server->disconnect(handle);
        return;
    }
    for (size_t i = 0; i < n; ++i) boardBleReceive(buf[i]);
    portENTER_CRITICAL(&mux);
    const size_t size = (epoch == generation && subscribed) ? tx.pop(buf) : 0;
    portEXIT_CRITICAL(&mux);
    if (size && !output->notify(buf, size, handle)) {
        portENTER_CRITICAL(&mux);
        if (epoch == generation) clear(true);
        portEXIT_CRITICAL(&mux);
    }
}
