#include <Wire.h>
#include <Adafruit_GFX.h>
#include <Adafruit_SSD1306.h>
#include <string.h>
#include <limits.h>
#include <stdint.h>

static const uint8_t LED_PIN = LED_BUILTIN;
static const uint8_t OLED_ADDRESS = 0x3C;
static const uint8_t SCREEN_WIDTH = 128;
static const uint8_t SCREEN_HEIGHT = 64;
static const unsigned long SERIAL_BAUD = 115200UL;
static const unsigned long PAGE_INTERVAL_MS = 5000UL;
static const unsigned long RENDER_INTERVAL_MS = 220UL;
static const unsigned long PHONE_WAIT_TIMEOUT_MS = 7000UL;
static const unsigned long LINK_TIMEOUT_MS = 10000UL;

Adafruit_SSD1306 display(SCREEN_WIDTH, SCREEN_HEIGHT, &Wire, -1);
static char commandBuffer[48];
static uint8_t commandLength = 0;
static uint16_t lastBlinkMs = 0;
static uint16_t lastRenderMs = 0;
static uint16_t lastPageChangeMs = 0;
static uint16_t lastHostActivityMs = 0;
static bool ledState = false;
static bool oledReady = false;
static bool phoneSeen = false;
static bool horizonLinked = false;
static bool pageHeld = false;
static bool autoRotate = true;
static uint8_t currentPage = 0;
static uint8_t i2cDeviceCount = 0;
static bool gpsTelemetryReceived = false;
static uint16_t gpsLastSequence = 0;
static uint8_t gpsMode = 2;
static uint8_t gpsVisibleSatellites = 255;
static uint8_t gpsUsedSatellites = 255;
static long gpsLatitudeE7 = 0;
static long gpsLongitudeE7 = 0;
static long gpsAltitudeCm = LONG_MIN;
static uint16_t gpsAccuracyCm = 65535;
static uint16_t gpsSpeedCms = 65535;
static uint8_t gpsAgeSeconds = 255;
static uint16_t gpsLastReceivedMs = 0;

static bool i2cProbe(uint8_t address) {
  Wire.beginTransmission(address);
  return Wire.endTransmission() == 0;
}

static void clearGpsTelemetry() {
  gpsTelemetryReceived = false;
  gpsLastSequence = 0;
  gpsMode = 2;
  gpsVisibleSatellites = 255;
  gpsUsedSatellites = 255;
  gpsLatitudeE7 = 0;
  gpsLongitudeE7 = 0;
  gpsAltitudeCm = LONG_MIN;
  gpsAccuracyCm = 65535;
  gpsSpeedCms = 65535;
  gpsAgeSeconds = 255;
  gpsLastReceivedMs = 0;
}

static uint16_t crc16Ccitt(const uint8_t *data, size_t length) {
  uint16_t crc = 0xFFFF;
  for (size_t i = 0; i < length; ++i) {
    crc ^= static_cast<uint16_t>(data[i]) << 8;
    for (uint8_t bit = 0; bit < 8; ++bit) {
      const uint32_t shifted = static_cast<uint32_t>(crc) << 1;
      crc = static_cast<uint16_t>((crc & 0x8000U) ? (shifted ^ 0x1021U) : shifted);
    }
  }
  return crc;
}

static int8_t base64Value(char value) {
  if (value >= 'A' && value <= 'Z') return static_cast<int8_t>(value - 'A');
  if (value >= 'a' && value <= 'z') return static_cast<int8_t>(value - 'a' + 26);
  if (value >= '0' && value <= '9') return static_cast<int8_t>(value - '0' + 52);
  if (value == '+') return 62;
  if (value == '/') return 63;
  return -1;
}

static bool decodeGpsBase64(const char *encoded, uint8_t *output) {
  if (encoded == NULL || strlen(encoded) != 40) return false;
  uint8_t outputIndex = 0;
  for (uint8_t i = 0; i < 40; i += 4) {
    const int8_t a = base64Value(encoded[i]);
    const int8_t b = base64Value(encoded[i + 1]);
    const int8_t c = base64Value(encoded[i + 2]);
    const int8_t d = base64Value(encoded[i + 3]);
    if (a < 0 || b < 0 || c < 0 || d < 0) return false;
    const uint32_t block = (static_cast<uint32_t>(a) << 18) |
                           (static_cast<uint32_t>(b) << 12) |
                           (static_cast<uint32_t>(c) << 6) |
                           static_cast<uint32_t>(d);
    output[outputIndex++] = static_cast<uint8_t>((block >> 16) & 0xFF);
    output[outputIndex++] = static_cast<uint8_t>((block >> 8) & 0xFF);
    output[outputIndex++] = static_cast<uint8_t>(block & 0xFF);
  }
  return outputIndex == 30;
}

static uint16_t readU16LE(const uint8_t *data) {
  return static_cast<uint16_t>(data[0]) |
         (static_cast<uint16_t>(data[1]) << 8);
}

static uint32_t readU32LE(const uint8_t *data) {
  return static_cast<uint32_t>(data[0]) |
         (static_cast<uint32_t>(data[1]) << 8) |
         (static_cast<uint32_t>(data[2]) << 16) |
         (static_cast<uint32_t>(data[3]) << 24);
}

static int32_t readI32LE(const uint8_t *data) {
  return static_cast<int32_t>(readU32LE(data));
}

static void reportGpsAck(uint16_t sequence, bool accepted) {
  Serial.print(F("GPS_ACK,"));
  Serial.print(sequence);
  Serial.println(accepted ? F(",OK") : F(",ERR"));
}

/*
 * Compact binary payload (28 data bytes + CRC16), Base64 framed as:
 * !<40 Base64 characters>\n
 * Data: version:u8, sequence:u16, mode:u8, visible:u8, used:u8,
 * latitudeE7:i32, longitudeE7:i32, altitudeCm:i32,
 * accuracyCm:u16, speedCms:u16, ageSeconds:u16, elapsedRealtimeSeconds:u32.
 * CRC16-CCITT-FALSE covers the first 28 bytes and is stored little-endian.
 */
static void processGpsBinaryFrame(const char *encoded) {
  uint8_t payload[30];
  if (!decodeGpsBase64(encoded, payload)) {
    reportGpsAck(0, false);
    return;
  }
  if (payload[0] != 1) {
    reportGpsAck(0, false);
    return;
  }

  const uint16_t sequence = readU16LE(payload + 1);
  const uint8_t mode = payload[3];
  const uint8_t visible = payload[4];
  const uint8_t used = payload[5];
  const long latitude = readI32LE(payload + 6);
  const long longitude = readI32LE(payload + 10);
  const long altitude = readI32LE(payload + 14);
  const uint16_t accuracy = readU16LE(payload + 18);
  const uint16_t speed = readU16LE(payload + 20);
  const uint16_t age = readU16LE(payload + 22);
  const uint32_t elapsedRealtimeSeconds = readU32LE(payload + 24);
  const uint16_t suppliedCrc = readU16LE(payload + 28);
  (void)elapsedRealtimeSeconds;

  if (crc16Ccitt(payload, 28) != suppliedCrc || !horizonLinked || mode > 3) {
    reportGpsAck(sequence, false);
    return;
  }
  if (gpsTelemetryReceived &&
      static_cast<int16_t>(static_cast<uint16_t>(sequence - gpsLastSequence)) <= 0) {
    reportGpsAck(sequence, false);
    return;
  }

  const bool carriesFix = mode <= 1;
  if (carriesFix) {
    if (latitude < -900000000L || latitude > 900000000L ||
        longitude < -1800000000L || longitude > 1800000000L) {
      reportGpsAck(sequence, false);
      return;
    }
  } else if (latitude != 0L || longitude != 0L || altitude != LONG_MIN ||
             accuracy != 65535U || speed != 65535U) {
    reportGpsAck(sequence, false);
    return;
  }
  if (used != 255U && (visible == 255U || used > visible)) {
    reportGpsAck(sequence, false);
    return;
  }

  gpsLastSequence = sequence;
  gpsMode = mode;
  gpsVisibleSatellites = visible;
  gpsUsedSatellites = used;
  gpsLatitudeE7 = latitude;
  gpsLongitudeE7 = longitude;
  gpsAltitudeCm = altitude;
  gpsAccuracyCm = accuracy;
  gpsSpeedCms = speed;
  gpsAgeSeconds = age <= 254U ? static_cast<uint8_t>(age) : 255U;
  gpsLastReceivedMs = static_cast<uint16_t>(millis());
  lastHostActivityMs = gpsLastReceivedMs;
  gpsTelemetryReceived = true;
  reportGpsAck(sequence, true);
}
static void printHexAddress(uint8_t address) {
  if (address < 0x10) Serial.print('0');
  Serial.print(address, HEX);
}

static void scanI2c() {
  uint8_t found = 0;
  for (uint8_t address = 0x03; address <= 0x77; ++address) {
    if (i2cProbe(address)) {
      Serial.print(F("I2C,0x"));
      printHexAddress(address);
      Serial.println();
      ++found;
    }
  }
  i2cDeviceCount = found;
  Serial.print(F("SCAN_DONE,"));
  Serial.println(found);
}

static void setText() {
  display.setTextSize(1);
  display.setTextColor(SSD1306_WHITE);
  display.setTextWrap(false);
}

static void drawHeader(const __FlashStringHelper *title) {
  setText();
  display.setCursor(0, 0);
  display.print(F("HZN//"));
  display.print(title);
  display.drawLine(0, 10, 127, 10, SSD1306_WHITE);
  display.drawPixel(123, 4, SSD1306_WHITE);
  display.drawPixel(126, 4, SSD1306_WHITE);
}

static void drawBootScreen() {
  display.clearDisplay();
  setText();
  display.drawRect(0, 0, 128, 64, SSD1306_WHITE);
  display.setTextSize(2);
  display.setCursor(13, 9);
  display.print(F("HORIZON"));
  display.setTextSize(1);
  display.setCursor(18, 31);
  display.print(F("TACTICAL DISPLAY"));
  display.drawLine(8, 42, 119, 42, SSD1306_WHITE);
  display.setCursor(10, 49);
  display.print(F("UNO R3 / BOOT"));
  uint8_t progress = (millis() / 120UL) % 100UL;
  display.drawRect(88, 51, 30, 7, SSD1306_WHITE);
  display.fillRect(90, 53, (progress * 26UL) / 100UL, 3, SSD1306_WHITE);
  display.display();
}

static void drawStandaloneScreen() {
  display.clearDisplay();
  drawHeader(F("STANDALONE"));
  display.setCursor(0, 15);
  display.setTextSize(2);
  display.print(F("READY"));
  display.setTextSize(1);
  display.setCursor(76, 18);
  display.print(F("UNO R3"));
  display.drawLine(0, 35, 127, 35, SSD1306_WHITE);
  display.setCursor(0, 40);
  display.print(F("USB LINK : WAITING"));
  display.setCursor(0, 50);
  display.print(F("OLED 0x3C: "));
  display.print(oledReady ? F("ONLINE") : F("FAULT"));
  display.setCursor(0, 59);
  display.print(F("UP "));
  display.print(millis() / 1000UL);
  display.print(F("s  PROTO V1"));
  display.display();
}

static void drawPhoneWaitScreen() {
  display.clearDisplay();
  drawHeader(F("PHONE LINK"));
  display.setTextSize(1);
  display.setCursor(0, 16);
  display.print(F("USB HOST DETECTED"));
  display.setTextSize(2);
  display.setCursor(0, 27);
  display.print(F("LINK WAIT"));
  display.setTextSize(1);
  display.setCursor(0, 49);
  display.print(F("WAITING FOR HORIZON"));
  uint8_t phase = (millis() / 110UL) % 8;
  display.drawRect(0, 58, 128, 6, SSD1306_WHITE);
  display.fillRect(2 + phase * 15, 60, 10, 2, SSD1306_WHITE);
  display.display();
}

static void drawCommandPage() {
  drawHeader(F("COMMAND"));
  display.setCursor(0, 14);
  display.setTextSize(2);
  display.print(F("ONLINE"));
  display.setTextSize(1);
  display.setCursor(80, 18);
  display.print(F("HZN LINK"));
  display.drawLine(0, 34, 127, 34, SSD1306_WHITE);
  display.setCursor(0, 39);
  display.print(F("USB  : CONNECTED"));
  display.setCursor(0, 49);
  display.print(F("OLED : 0x3C READY"));
  display.setCursor(0, 59);
  display.print(F("UP "));
  display.print(millis() / 1000UL);
  display.print(F("s  "));
  display.print(pageHeld ? F("HOLD") : (autoRotate ? F("AUTO") : F("MAN")));
}

static void drawTelemetryPage() {
  drawHeader(F("TELEMETRY"));
  display.setCursor(0, 12);
  display.print(F("RAW ADC / 10-BIT"));
  for (uint8_t i = 0; i < 4; ++i) {
    const uint16_t raw = static_cast<uint16_t>(analogRead(i));
    const uint8_t y = 23 + i * 10;
    display.setCursor(0, y);
    display.print('A');
    display.print(i);
    display.setCursor(18, y);
    if (raw < 1000) display.print(' ');
    if (raw < 100) display.print(' ');
    display.print(raw);
    display.drawRect(48, y + 1, 77, 6, SSD1306_WHITE);
    const uint8_t bar = (static_cast<uint32_t>(raw) * 73UL) / 1023UL;
    if (bar > 0) display.fillRect(50, y + 3, bar, 2, SSD1306_WHITE);
  }
  display.setCursor(0, 59);
  display.print(F("RAW COUNTS - NO UNITS"));
}

static void drawDiagnosticsPage() {
  drawHeader(F("DIAGNOSTICS"));
  display.setCursor(0, 14);
  display.print(F("I2C DEVICES: "));
  display.print(i2cDeviceCount);
  display.setCursor(0, 25);
  display.print(F("OLED 0x3C : "));
  display.print(oledReady ? F("ACK") : F("FAULT"));
  display.setCursor(0, 36);
  display.print(F("SERIAL   : 115200"));
  display.setCursor(0, 47);
  display.print(F("LED D13  : "));
  display.print(ledState ? F("HIGH") : F("LOW"));
  display.setCursor(0, 58);
  display.print(F("LINK     : ACTIVE"));
}

static void drawSystemPage() {
  drawHeader(F("SYSTEM INFO"));
  display.setCursor(0, 14);
  display.print(F("BOARD: ARDUINO UNO R3"));
  display.setCursor(0, 25);
  display.print(F("MCU  : ATMEGA328P"));
  display.setCursor(0, 36);
  display.print(F("CPU  : 16 MHz"));
  display.setCursor(0, 47);
  display.print(F("ADC  : 10-BIT / 4 CH"));
  display.setCursor(0, 58);
  display.print(F("UPTIME: "));
  display.print(millis() / 1000UL);
  display.print(F("s"));
}

static void drawGpsPage() {
  drawHeader(F("GPS TELEMETRY"));
  if (!gpsTelemetryReceived) {
    display.setCursor(0, 16);
    display.print(F("NO LIVE DATA"));
    display.setCursor(0, 29);
    display.print(F("Start GNSS session"));
    display.setCursor(0, 40);
    display.print(F("in Horizon app"));
    display.setCursor(0, 54);
    display.print(F("GPS TELEMETRY V1"));
    return;
  }

  const uint16_t packetAgeMs = static_cast<uint16_t>(static_cast<uint16_t>(millis()) - gpsLastReceivedMs);
  if (packetAgeMs > 5000UL) {
    display.setCursor(0, 16);
    display.print(F("DATA STALE"));
    display.setCursor(0, 29);
    display.print(F("LAST RX "));
    display.print(packetAgeMs / 1000UL);
    display.print(F("s AGO"));
    display.setCursor(0, 45);
    display.print(F("NO CURRENT GPS DATA"));
    return;
  }

  display.setCursor(0, 12);
  if (gpsMode == 0) display.print(F("LIVE FIX"));
  else if (gpsMode == 1) display.print(F("TEST FIX"));
  else if (gpsMode == 3) display.print(F("MOCK FIX BLOCKED"));
  else display.print(F("NO GNSS FIX"));
  display.setCursor(78, 12);
  display.print(F("SV "));
  if (gpsVisibleSatellites == 255) display.print(F("--"));
  else display.print(gpsVisibleSatellites);
  display.print('/');
  if (gpsUsedSatellites == 255) display.print(F("--"));
  else display.print(gpsUsedSatellites);

  if (gpsMode >= 2) {
    display.setCursor(0, 27);
    display.print(F("WAITING FOR LIVE FIX"));
    display.setCursor(0, 42);
    display.print(F("Coordinates withheld"));
    display.setCursor(0, 55);
    display.print(F("AGE "));
    if (gpsAgeSeconds == 255) display.print(F("--"));
    else { display.print(gpsAgeSeconds + packetAgeMs / 1000UL); display.print('s'); }
    return;
  }

  display.setCursor(0, 21);
  display.print(F("LAT "));
  display.print(gpsLatitudeE7 / 10000000.0, 5);
  display.setCursor(0, 30);
  display.print(F("LON "));
  display.print(gpsLongitudeE7 / 10000000.0, 5);
  display.setCursor(0, 39);
  display.print(F("ALT "));
  if (gpsAltitudeCm == LONG_MIN) display.print(F("--"));
  else display.print(gpsAltitudeCm / 100.0, 1);
  display.print(F("m"));
  display.setCursor(0, 48);
  display.print(F("ACC "));
  if (gpsAccuracyCm == 65535) display.print(F("--"));
  else display.print(gpsAccuracyCm / 100.0, 1);
  display.print(F("m"));
  display.setCursor(0, 57);
  display.print(F("SPD "));
  if (gpsSpeedCms == 65535) display.print(F("--"));
  else display.print(gpsSpeedCms / 100.0, 1);
  display.print(F("m/s AGE "));
  if (gpsAgeSeconds == 255) display.print(F("--"));
  else { display.print(gpsAgeSeconds + packetAgeMs / 1000UL); display.print('s'); }
}

static const __FlashStringHelper *pageName(uint8_t page) {
  switch (page) {
    case 0: return F("COMMAND");
    case 1: return F("TELEMETRY");
    case 2: return F("DIAGNOSTICS");
    case 3: return F("SYSTEM");
    default: return F("GPS");
  }
}

static void reportDisplayState() {
  Serial.print(F("DISPLAY_STATE,"));
  if (horizonLinked) Serial.println(F("ADVANCED"));
  else if (phoneSeen) Serial.println(F("PHONE_WAIT"));
  else Serial.println(F("STANDALONE"));
}

static void reportPage() {
  Serial.print(F("DISPLAY_PAGE,"));
  Serial.print(currentPage);
  Serial.print(',');
  Serial.println(pageName(currentPage));
}

static void setPage(uint8_t page) {
  currentPage = page % 5;
  lastPageChangeMs = static_cast<uint16_t>(millis());
  reportPage();
}

static void processCommand(char *command) {
  if (command[0] == '!') {
    processGpsBinaryFrame(command + 1);
  } else if (strcmp(command, "GPS_CLEAR") == 0 && horizonLinked) {
    clearGpsTelemetry();
    Serial.println(F("GPS_CLEAR,OK"));
  } else if (strcmp(command, "HELLO") == 0) {
    phoneSeen = true;
    horizonLinked = false;
    clearGpsTelemetry();
    lastHostActivityMs = static_cast<uint16_t>(millis());
    Serial.println(F("HELLO,HORIZON_UNO,1,ATMEGA328P"));
    reportDisplayState();
  } else if (strcmp(command, "HORIZON,LINK") == 0) {
    phoneSeen = true;
    horizonLinked = true;
    pageHeld = false;
    autoRotate = true;
    clearGpsTelemetry();
    lastHostActivityMs = static_cast<uint16_t>(millis());
    currentPage = 0;
    lastPageChangeMs = static_cast<uint16_t>(millis());
    Serial.println(F("HORIZON_LINK,ACTIVE,1"));
    reportDisplayState();
    reportPage();
  } else if (strcmp(command, "HORIZON,UNLINK") == 0) {
    phoneSeen = false;
    horizonLinked = false;
    pageHeld = false;
    autoRotate = true;
    clearGpsTelemetry();
    Serial.println(F("HORIZON_LINK,INACTIVE,1"));
    reportDisplayState();
  } else if (strcmp(command, "PING") == 0) {
    if (phoneSeen) lastHostActivityMs = static_cast<uint16_t>(millis());
    Serial.print(F("PONG,"));
    Serial.println(millis());
  } else if (strcmp(command, "INFO") == 0) {
    Serial.println(F("INFO,BOARD=UNO_R3,MCU=ATMEGA328P,F_CPU=16000000,ADC_BITS=10,ANALOG=6,DIGITAL=14,I2C_SDA=A4,I2C_SCL=A5,SERIAL_BAUD=115200,OLED=SSD1306_128X64"));
  } else if (strcmp(command, "SCAN_I2C") == 0) {
    scanI2c();
  } else if (strcmp(command, "DISPLAY_TEST") == 0) {
    const bool found = i2cProbe(OLED_ADDRESS);
    Serial.print(F("DISPLAY,0x3C,"));
    Serial.println(found && oledReady ? F("READY,SSD1306_128X64") : F("NOT_READY,INIT_OR_I2C_FAILED"));
    if (found && oledReady) {
      display.clearDisplay();
      drawHeader(F("OLED TEST"));
      display.setCursor(0, 20);
      display.setTextSize(2);
      display.print(F("DISPLAY OK"));
      display.setTextSize(1);
      display.setCursor(0, 48);
      display.print(F("SSD1306 / 128x64"));
      display.display();
    }
  } else if (strcmp(command, "LED_TEST") == 0) {
    for (uint8_t i = 0; i < 3; ++i) {
      digitalWrite(LED_PIN, HIGH);
      delay(150);
      digitalWrite(LED_PIN, LOW);
      delay(150);
    }
    Serial.println(F("LED_TEST,DONE,3_PULSES"));
  } else if (strncmp(command, "ANALOG A", 8) == 0 &&
             command[8] >= '0' && command[8] <= '3' && command[9] == '\0') {
    const uint8_t channel = static_cast<uint8_t>(command[8] - '0');
    const int raw = analogRead(channel);
    Serial.print(F("ANALOG,A"));
    Serial.print(channel);
    Serial.print(',');
    Serial.println(raw);
  } else if (strcmp(command, "PAGE,NEXT") == 0 && horizonLinked) {
    setPage((currentPage + 1) % 5);
    Serial.println(F("DISPLAY_CONTROL,OK,NEXT"));
  } else if (strcmp(command, "PAGE,PREV") == 0 && horizonLinked) {
    setPage((currentPage + 4) % 5);
    Serial.println(F("DISPLAY_CONTROL,OK,PREV"));
  } else if (strcmp(command, "PAGE,HOLD") == 0 && horizonLinked) {
    pageHeld = true;
    Serial.println(F("DISPLAY_HOLD,1"));
  } else if (strcmp(command, "PAGE,AUTO") == 0 && horizonLinked) {
    pageHeld = false;
    autoRotate = true;
    lastPageChangeMs = static_cast<uint16_t>(millis());
    Serial.println(F("DISPLAY_HOLD,0"));
  } else if (strcmp(command, "HELP") == 0) {
    Serial.println(F("COMMANDS,HELLO|HORIZON,LINK|HORIZON,UNLINK|PING|INFO|SCAN_I2C|DISPLAY_TEST|LED_TEST|ANALOG A0..A3|PAGE,NEXT|PAGE,PREV|PAGE,HOLD|PAGE,AUTO|GPS_CLEAR|!BASE64_GPS_V1"));
  } else {
    Serial.println(F("ERR,UNKNOWN_COMMAND"));
  }
}

static void renderDisplay() {
  if (!oledReady) return;
  const uint16_t now = static_cast<uint16_t>(millis());
  if (static_cast<uint16_t>(now - lastRenderMs) < RENDER_INTERVAL_MS) return;
  lastRenderMs = now;

  if (horizonLinked && autoRotate && !pageHeld &&
      static_cast<uint16_t>(now - lastPageChangeMs) >= PAGE_INTERVAL_MS) {
    currentPage = (currentPage + 1) % 5;
    lastPageChangeMs = now;
    reportPage();
  }

  if (millis() < 1400UL) {
    drawBootScreen();
  } else if (horizonLinked) {
    display.clearDisplay();
    switch (currentPage) {
      case 0: drawCommandPage(); break;
      case 1: drawTelemetryPage(); break;
      case 2: drawDiagnosticsPage(); break;
      case 3: drawSystemPage(); break;
      default: drawGpsPage(); break;
    }
    display.display();
  } else if (phoneSeen) {
    drawPhoneWaitScreen();
  } else {
    drawStandaloneScreen();
  }
}

void setup() {
  pinMode(LED_PIN, OUTPUT);
  digitalWrite(LED_PIN, LOW);
  Serial.begin(SERIAL_BAUD);
  Wire.begin();
  Wire.setClock(100000UL);
  lastPageChangeMs = static_cast<uint16_t>(millis());
  delay(40);

  oledReady = display.begin(SSD1306_SWITCHCAPVCC, OLED_ADDRESS);
  if (oledReady) {
    display.clearDisplay();
    display.display();
    i2cDeviceCount = 1;
  }
  Serial.println(F("READY,HORIZON_UNO,1"));
  Serial.print(F("OLED_BOOT,0x3C,"));
  Serial.println(i2cProbe(OLED_ADDRESS) && oledReady ? F("ACK") : F("NOT_READY"));
  if (!oledReady) Serial.println(F("ERR,OLED_INIT_FAILED"));
  else Serial.println(F("DISPLAY_DRIVER,SSD1306,128X64"));
}

void loop() {
  const uint16_t now = static_cast<uint16_t>(millis());
  if (static_cast<uint16_t>(now - lastBlinkMs) >= 1000U) {
    lastBlinkMs = now;
    ledState = !ledState;
    digitalWrite(LED_PIN, ledState ? HIGH : LOW);
  }

  if (phoneSeen && !horizonLinked &&
      static_cast<uint16_t>(now - lastHostActivityMs) > PHONE_WAIT_TIMEOUT_MS) {
    phoneSeen = false;
    reportDisplayState();
  }
  if (horizonLinked && static_cast<uint16_t>(now - lastHostActivityMs) > LINK_TIMEOUT_MS) {
    horizonLinked = false;
    phoneSeen = false;
    pageHeld = false;
    autoRotate = true;
    clearGpsTelemetry();
    Serial.println(F("HORIZON_LINK,TIMEOUT,1"));
    reportDisplayState();
  }

  renderDisplay();

  while (Serial.available() > 0) {
    const char value = static_cast<char>(Serial.read());
    if (value == '\r') continue;
    if (value == '\n') {
      commandBuffer[commandLength] = '\0';
      if (commandLength > 0) processCommand(commandBuffer);
      commandLength = 0;
    } else if (commandLength < sizeof(commandBuffer) - 1) {
      commandBuffer[commandLength++] = value;
    } else {
      commandLength = 0;
      Serial.println(F("ERR,COMMAND_TOO_LONG"));
    }
  }
}
