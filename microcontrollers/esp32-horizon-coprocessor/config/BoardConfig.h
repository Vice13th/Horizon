#pragma once

#include <stdint.h>

#ifndef HORIZON_WIFI_SSID
#define HORIZON_WIFI_SSID "Horizon-ESP32"
#endif

namespace horizon::board {

static constexpr uint32_t kSerialBaud = 115200;
static constexpr uint32_t kHeartbeatIntervalMs = 5000;
static constexpr uint8_t kWifiChannel = 6;
static constexpr uint8_t kWifiMaxStations = 2;
static constexpr char kDefaultWifiSsid[] = HORIZON_WIFI_SSID;

}  // namespace horizon::board
