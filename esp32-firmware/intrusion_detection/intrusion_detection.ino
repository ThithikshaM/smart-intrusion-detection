/*
 * SMART INTRUSION DETECTION SYSTEM - ESP32-S3 N16R8 Firmware
 *
 * Features:
 *  - Continuous SW-420 vibration monitoring (GPIO 5) with ISR + polling
 *  - HC-SR04 ultrasonic intrusion monitoring (TRIG GPIO 4, ECHO GPIO 6)
 *  - Immediate local 3.3V buzzer activation (GPIO 7) independent of Wi-Fi/cloud
 *  - Debounce/cooldown (vibration) and hysteresis (ultrasonic) to prevent alert flooding
 *  - Edge-triggered alerts: one event per detection, cleared state sent via heartbeat
 *  - Wi-Fi captive provisioning portal (SSID: INTRUSION-SETUP) with NVS storage
 *  - Hold BOOT button (GPIO 0) for 3 seconds to re-enter Wi-Fi setup anytime
 *  - HTTPS POST to Spring Boot backend (/api/events and /api/heartbeat)
 *  - Offline ring-buffer queue for both sensor events during network outages
 *  - NTP time synchronization (UTC ISO-8601 timestamps)
 *  - Fully standalone after flashing: no PC/Arduino IDE required
 */

#include <Arduino.h>
#include <WiFi.h>
#include <WiFiClientSecure.h>
#include <HTTPClient.h>
#include <WebServer.h>
#include <DNSServer.h>
#include <Preferences.h>
#include <time.h>
#include "config.h"

// ----------------------------------------------------------------------------
// Global State & Configuration
// ----------------------------------------------------------------------------
Preferences preferences;
WebServer portalServer(80);
DNSServer dnsServer;

String wifiSsid = "";
String wifiPass = "";
String backendUrl = DEFAULT_BACKEND_URL;
String apiKey = DEFAULT_API_KEY;

bool portalActive = false;
bool ntpSynced = false;

// Vibration & Buzzer State
volatile bool isrVibrationTriggered = false;
unsigned long lastVibrationRawMs = 0;
unsigned long lastAlertSentMs = 0;
unsigned long buzzerOffAtMs = 0;
bool buzzerActive = false;

bool vibrationActive = false;
unsigned long vibrationActiveUntilMs = 0;

// Ultrasonic State
bool ultrasonicActive = false;
int lastDistanceCm = -1;
int ultrasonicNearStreak = 0;
int ultrasonicClearStreak = 0;
unsigned long lastUltrasonicSampleMs = 0;

// Heartbeat & State Reporting
unsigned long lastHeartbeatMs = 0;
unsigned long lastWifiReconnectAttemptMs = 0;
bool sensorStateDirty = false;

// BOOT Button Hold Detection
unsigned long bootPressStartMs = 0;
bool bootPressActive = false;

// Offline Event Ring Buffer
struct QueuedEvent {
  char eventType[32];
  char sensor[32];
  char message[96];
  char timestamp[32];
  bool hasTimestamp;
};

QueuedEvent offlineQueue[OFFLINE_QUEUE_CAPACITY];
int queueHead = 0;
int queueCount = 0;

// ----------------------------------------------------------------------------
// Helpers
// ----------------------------------------------------------------------------
void copyToBuffer(char* dest, size_t destLen, const char* src) {
  if (destLen == 0) return;
  strncpy(dest, src != nullptr ? src : "", destLen - 1);
  dest[destLen - 1] = '\0';
}

// ----------------------------------------------------------------------------
// Interrupt Service Routine (ISR) for SW-420
// ----------------------------------------------------------------------------
void IRAM_ATTR onVibrationISR() {
  isrVibrationTriggered = true;
}

// ----------------------------------------------------------------------------
// Time Helpers
// ----------------------------------------------------------------------------
bool getUtcIsoTimestamp(char* buf, size_t len) {
  struct tm timeinfo;
  if (!getLocalTime(&timeinfo, 50)) {
    return false;
  }
  if (timeinfo.tm_year + 1900 < 2024) {
    return false;
  }
  strftime(buf, len, "%Y-%m-%dT%H:%M:%SZ", &timeinfo);
  return true;
}

void initNtp() {
  configTime(0, 0, NTP_SERVER_1, NTP_SERVER_2);
  char tmp[32];
  if (getUtcIsoTimestamp(tmp, sizeof(tmp))) {
    ntpSynced = true;
    Serial.printf("[NTP] Synced: %s\n", tmp);
  } else {
    Serial.println("[NTP] Sync initiated (waiting for response)...");
  }
}

// ----------------------------------------------------------------------------
// Offline Queue Helpers
// ----------------------------------------------------------------------------
void enqueueOfflineEvent(const char* eventType, const char* sensor, const char* message) {
  int idx = (queueHead + queueCount) % OFFLINE_QUEUE_CAPACITY;
  if (queueCount == OFFLINE_QUEUE_CAPACITY) {
    // Overwrite oldest entry when full
    queueHead = (queueHead + 1) % OFFLINE_QUEUE_CAPACITY;
    idx = (queueHead + queueCount - 1) % OFFLINE_QUEUE_CAPACITY;
  } else {
    queueCount++;
  }
  copyToBuffer(offlineQueue[idx].eventType, sizeof(offlineQueue[idx].eventType), eventType);
  copyToBuffer(offlineQueue[idx].sensor, sizeof(offlineQueue[idx].sensor), sensor);
  copyToBuffer(offlineQueue[idx].message, sizeof(offlineQueue[idx].message), message);
  offlineQueue[idx].hasTimestamp = getUtcIsoTimestamp(
      offlineQueue[idx].timestamp, sizeof(offlineQueue[idx].timestamp));
  Serial.printf("[QUEUE] Buffered %s (count=%d)\n", eventType, queueCount);
}

// ----------------------------------------------------------------------------
// Local Buzzer Control (Independent of Network)
// ----------------------------------------------------------------------------
void triggerLocalBuzzer() {
  digitalWrite(PIN_BUZZER, BUZZER_ACTIVE_LEVEL);
  buzzerActive = true;
  buzzerOffAtMs = millis() + BUZZER_ALARM_MS;
}

void updateLocalBuzzer() {
  if (buzzerActive && (long)(millis() - buzzerOffAtMs) >= 0) {
    digitalWrite(PIN_BUZZER, BUZZER_IDLE_LEVEL);
    buzzerActive = false;
  }
}

// ----------------------------------------------------------------------------
// NVS Configuration Persistence
// ----------------------------------------------------------------------------
void loadConfig() {
  preferences.begin("intrusion-cfg", true);
  wifiSsid = preferences.getString("ssid", "");
  wifiPass = preferences.getString("pass", "");
  backendUrl = preferences.getString("backend", DEFAULT_BACKEND_URL);
  apiKey = preferences.getString("apikey", DEFAULT_API_KEY);
  preferences.end();

  backendUrl.trim();
  while (backendUrl.endsWith("/")) {
    backendUrl.remove(backendUrl.length() - 1);
  }

  Serial.printf("[CFG] Loaded SSID: '%s', Backend: '%s'\n",
                wifiSsid.c_str(), backendUrl.c_str());
}

void printConfigDiagnostics() {
  Serial.println("---------------- CONFIG ----------------");
  Serial.printf("[CFG] Firmware      : %s\n", FIRMWARE_VERSION);
  Serial.printf("[CFG] Device ID     : %s\n", DEVICE_ID);
  Serial.printf("[CFG] Backend URL   : %s\n", backendUrl.c_str());
  Serial.printf("[CFG] Wi-Fi SSID    : %s\n",
                wifiSsid.length() > 0 ? wifiSsid.c_str() : "<not configured>");
  Serial.print("[CFG] API key       : ");
  if (apiKey.length() == 0) {
    Serial.println("MISSING (heartbeats will be rejected with HTTP 401)");
  } else if (apiKey == "CHANGE_ME_DEVICE_API_KEY") {
    Serial.println("PLACEHOLDER (heartbeats will be rejected with HTTP 401)");
  } else {
    Serial.printf("configured (%u chars)\n", (unsigned)apiKey.length());
  }
  Serial.printf("[CFG] Heartbeat     : every %lu s\n",
                HEARTBEAT_INTERVAL_MS / 1000UL);
  if (!backendUrl.startsWith("https://")) {
    Serial.println("[CFG] WARNING: backend URL is not HTTPS - Render requires https://");
  }
  Serial.println("----------------------------------------");
}

void saveConfig(const String& ssid, const String& pass,
                const String& url, const String& key) {
  preferences.begin("intrusion-cfg", false);
  preferences.putString("ssid", ssid);
  preferences.putString("pass", pass);
  if (url.length() > 0) {
    preferences.putString("backend", url);
  }
  if (key.length() > 0) {
    preferences.putString("apikey", key);
  }
  preferences.end();
}

// ----------------------------------------------------------------------------
// Captive Portal HTML & Handlers
// ----------------------------------------------------------------------------
String htmlEscape(const String& input) {
  String out = input;
  out.replace("&", "&amp;");
  out.replace("<", "&lt;");
  out.replace(">", "&gt;");
  out.replace("\"", "&quot;");
  return out;
}

void handlePortalRoot() {
  String page = R"rawliteral(
<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="UTF-8">
  <meta name="viewport" content="width=device-width, initial-scale=1.0">
  <title>INTRUSION-SETUP | ESP32-S3 Wi-Fi Config</title>
  <style>
    body { font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
           background: #0b1120; color: #e2e8f0; margin: 0; padding: 20px; }
    .card { max-width: 440px; margin: 24px auto; background: #111827;
            border: 1px solid #1f2937; border-radius: 12px; padding: 24px;
            box-shadow: 0 12px 30px rgba(0,0,0,0.45); }
    h1 { font-size: 1.2rem; margin: 0 0 6px; color: #f8fafc; }
    p.sub { font-size: 0.85rem; color: #94a3b8; margin: 0 0 20px; }
    label { display: block; font-size: 0.82rem; color: #cbd5e1; margin: 12px 0 6px; }
    input { width: 100%; box-sizing: border-box; padding: 10px 12px; border-radius: 8px;
            border: 1px solid #334155; background: #0f172a; color: #f8fafc; font-size: 0.95rem; }
    button { width: 100%; margin-top: 20px; padding: 12px; border: none; border-radius: 8px;
             background: #ef4444; color: #fff; font-weight: 600; font-size: 0.95rem; cursor: pointer; }
    button:hover { background: #dc2626; }
    .badge { display: inline-block; background: #1e293b; color: #38bdf8;
             padding: 3px 8px; border-radius: 999px; font-size: 0.75rem; margin-bottom: 10px; }
  </style>
</head>
<body>
  <div class="card">
    <span class="badge">ESP32-S3 N16R8 &bull; )rawliteral";
  page += DEVICE_ID;
  page += R"rawliteral(</span>
    <h1>Smart Intrusion Detection Setup</h1>
    <p class="sub">Configure Wi-Fi and cloud backend credentials. Local buzzer protection remains active.</p>
    <form method="POST" action="/save">
      <label for="ssid">Wi-Fi Network (SSID)</label>
      <input id="ssid" name="ssid" type="text" required value=")rawliteral";
  page += htmlEscape(wifiSsid);
  page += R"rawliteral(">
      <label for="pass">Wi-Fi Password</label>
      <input id="pass" name="pass" type="password" placeholder="Enter Wi-Fi password">
      <label for="backend">Backend HTTPS URL</label>
      <input id="backend" name="backend" type="url" required value=")rawliteral";
  page += htmlEscape(backendUrl);
  page += R"rawliteral(">
      <label for="apikey">Device API Key</label>
      <input id="apikey" name="apikey" type="password" placeholder="Leave blank to keep existing">
      <button type="submit">Save &amp; Connect</button>
    </form>
  </div>
</body>
</html>
)rawliteral";
  portalServer.send(200, "text/html", page);
}

void handlePortalSave() {
  String newSsid = portalServer.arg("ssid");
  String newPass = portalServer.arg("pass");
  String newBackend = portalServer.arg("backend");
  String newKey = portalServer.arg("apikey");

  newSsid.trim();
  newBackend.trim();
  while (newBackend.endsWith("/")) {
    newBackend.remove(newBackend.length() - 1);
  }

  if (newSsid.length() == 0) {
    portalServer.send(400, "text/plain", "SSID is required.");
    return;
  }

  if (newPass.length() == 0 && newSsid == wifiSsid) {
    newPass = wifiPass;
  }
  if (newKey.length() == 0) {
    newKey = apiKey;
  }

  saveConfig(newSsid, newPass, newBackend, newKey);

  portalServer.send(200, "text/html",
    "<html><body style='background:#0b1120;color:#e2e8f0;font-family:sans-serif;text-align:center;padding:40px;'>"
    "<h2>Configuration Saved</h2><p>ESP32-S3 is restarting and connecting to <b>" +
    htmlEscape(newSsid) + "</b>...</p></body></html>");

  delay(1200);
  ESP.restart();
}

void startCaptivePortal() {
  if (portalActive) return;
  Serial.println("[PORTAL] Starting captive provisioning AP: " SETUP_AP_SSID);

  WiFi.disconnect(true);
  WiFi.mode(WIFI_AP_STA);
  WiFi.softAP(SETUP_AP_SSID, SETUP_AP_PASSWORD);
  delay(200);

  IPAddress apIP = WiFi.softAPIP();
  dnsServer.start(53, "*", apIP);

  portalServer.on("/", HTTP_GET, handlePortalRoot);
  portalServer.on("/save", HTTP_POST, handlePortalSave);
  portalServer.onNotFound(handlePortalRoot);
  portalServer.begin();

  portalActive = true;
  Serial.printf("[PORTAL] AP IP: %s\n", apIP.toString().c_str());
}

// ----------------------------------------------------------------------------
// Wi-Fi Connection Management
// ----------------------------------------------------------------------------
bool connectToWiFi() {
  if (wifiSsid.length() == 0) {
    return false;
  }

  Serial.printf("[WIFI] Connecting to '%s'...\n", wifiSsid.c_str());
  WiFi.mode(WIFI_STA);
  WiFi.begin(wifiSsid.c_str(), wifiPass.c_str());

  unsigned long startMs = millis();
  while (WiFi.status() != WL_CONNECTED &&
         (millis() - startMs) < WIFI_CONNECT_TIMEOUT_MS) {
    // Keep local sensor protection active even while connecting
    updateLocalBuzzer();
    if (isrVibrationTriggered || digitalRead(PIN_SW420_DO) == VIBRATION_TRIGGER_LEVEL) {
      unsigned long now = millis();
      if (now - lastVibrationRawMs >= VIBRATION_DEBOUNCE_MS) {
        isrVibrationTriggered = false;
        lastVibrationRawMs = now;
        triggerLocalBuzzer();
        if (now - lastAlertSentMs >= ALERT_COOLDOWN_MS) {
          lastAlertSentMs = now;
          enqueueOfflineEvent("VIBRATION_DETECTED", SENSOR_NAME, "Intrusion vibration detected");
        }
      }
    }
    delay(50);
  }

  if (WiFi.status() == WL_CONNECTED) {
    Serial.printf("[WIFI] Connected! IP: %s, RSSI: %d dBm\n",
                  WiFi.localIP().toString().c_str(), WiFi.RSSI());
    initNtp();
    return true;
  }

  Serial.println("[WIFI] Connection timed out.");
  return false;
}

// ----------------------------------------------------------------------------
// HTTPS Communication with Spring Boot Backend
// ----------------------------------------------------------------------------
bool postJson(const String& endpointPath, const String& jsonPayload) {
  if (WiFi.status() != WL_CONNECTED || backendUrl.length() == 0) {
    return false;
  }

  String fullUrl = backendUrl + endpointPath;

  for (int attempt = 1; attempt <= HTTP_MAX_RETRIES; attempt++) {
    WiFiClientSecure client;
    client.setInsecure(); // Render / cloud TLS certs rotate automatically

    HTTPClient http;
    http.setTimeout(HTTP_TIMEOUT_MS);

    if (!http.begin(client, fullUrl)) {
      Serial.printf("[HTTP] Begin failed for %s\n", fullUrl.c_str());
      return false;
    }

    http.addHeader("Content-Type", "application/json");
    http.addHeader("X-API-KEY", apiKey);

    int statusCode = http.POST(jsonPayload);
    String errorText = statusCode < 0 ? http.errorToString(statusCode) : "";
    String resp = http.getString();
    http.end();

    if (statusCode >= 200 && statusCode < 300) {
      Serial.printf("[HTTP] POST %s -> %d OK\n", endpointPath.c_str(), statusCode);
      return true;
    }

    if (statusCode == 401 || statusCode == 403) {
      Serial.printf("[HTTP] POST %s -> %d AUTH FAILED (not retrying)\n",
                    endpointPath.c_str(), statusCode);
      Serial.println("[HTTP] The backend rejected X-API-KEY.");
      Serial.println("[HTTP] Copy APP_API_KEY from the Render service Environment tab,");
      Serial.println("[HTTP] hold BOOT for 3s, enter it in the setup portal, then reboot.");
      Serial.printf("[HTTP] Backend said: %s\n", resp.c_str());
      return false;
    }

    if (statusCode == 400 || statusCode == 404) {
      Serial.printf("[HTTP] POST %s -> %d (not retrying)\n",
                    endpointPath.c_str(), statusCode);
      Serial.printf("[HTTP] Check backend URL and payload. Response: %s\n", resp.c_str());
      return false;
    }

    if (statusCode < 0) {
      Serial.printf("[HTTP] Attempt %d/%d connection error: %s\n",
                    attempt, HTTP_MAX_RETRIES, errorText.c_str());
      Serial.printf("[HTTP] URL: %s\n", fullUrl.c_str());
    } else {
      Serial.printf("[HTTP] Attempt %d/%d failed (%d): %s\n",
                    attempt, HTTP_MAX_RETRIES, statusCode, resp.c_str());
    }

    if (attempt < HTTP_MAX_RETRIES) {
      // Keep buzzer timer responsive between retries
      updateLocalBuzzer();
      delay(HTTP_RETRY_DELAY_MS);
    }
  }

  return false;
}

bool sendEvent(const char* sensor, const char* eventType, const char* message,
               const char* optionalIsoTimestamp) {
  String payload = "{";
  payload += "\"deviceId\":\"" + String(DEVICE_ID) + "\",";
  payload += "\"sensor\":\"" + String(sensor) + "\",";
  payload += "\"event\":\"" + String(eventType) + "\",";
  payload += "\"message\":\"" + String(message) + "\"";
  if (optionalIsoTimestamp != nullptr && strlen(optionalIsoTimestamp) > 0) {
    payload += ",\"eventTimestamp\":\"" + String(optionalIsoTimestamp) + "\"";
  }
  payload += "}";

  return postJson("/api/events", payload);
}

bool sendVibrationEvent(const char* optionalIsoTimestamp) {
  return sendEvent(SENSOR_NAME, "VIBRATION_DETECTED",
                   "Intrusion vibration detected", optionalIsoTimestamp);
}

bool sendUltrasonicEvent(int distanceCm, const char* optionalIsoTimestamp) {
  char message[96];
  snprintf(message, sizeof(message),
           "Ultrasonic proximity intrusion detected (%d cm)", distanceCm);
  return sendEvent(ULTRASONIC_SENSOR_NAME, "ULTRASONIC_DETECTED",
                   message, optionalIsoTimestamp);
}

bool sendHeartbeat() {
  String payload = "{";
  payload += "\"deviceId\":\"" + String(DEVICE_ID) + "\",";
  payload += "\"status\":\"ONLINE\",";
  payload += "\"vibrationActive\":" + String(vibrationActive ? "true" : "false") + ",";
  payload += "\"ultrasonicActive\":" + String(ultrasonicActive ? "true" : "false");
  if (lastDistanceCm >= 0) {
    payload += ",\"distanceCm\":" + String(lastDistanceCm);
  }
  payload += "}";

  Serial.printf("[HEARTBEAT] Sending to %s/api/heartbeat (vibration=%d, ultrasonic=%d, distance=%d)\n",
                backendUrl.c_str(), vibrationActive ? 1 : 0,
                ultrasonicActive ? 1 : 0, lastDistanceCm);
  bool ok = postJson("/api/heartbeat", payload);
  Serial.println(ok
      ? "[HEARTBEAT] Accepted - dashboard should show ONLINE"
      : "[HEARTBEAT] Failed - device remains OFFLINE until a heartbeat succeeds");
  return ok;
}

void reportSensorStateIfChanged() {
  if (!sensorStateDirty || portalActive || WiFi.status() != WL_CONNECTED) {
    return;
  }
  unsigned long now = millis();
  if (now - lastHeartbeatMs < SENSOR_STATE_REPORT_MIN_MS) {
    return;
  }
  if (sendHeartbeat()) {
    sensorStateDirty = false;
    lastHeartbeatMs = now;
  }
}

void flushOfflineQueue() {
  if (queueCount == 0 || WiFi.status() != WL_CONNECTED) {
    return;
  }

  while (queueCount > 0) {
    QueuedEvent& item = offlineQueue[queueHead];
    const char* ts = item.hasTimestamp ? item.timestamp : nullptr;
    if (sendEvent(item.sensor, item.eventType, item.message, ts)) {
      queueHead = (queueHead + 1) % OFFLINE_QUEUE_CAPACITY;
      queueCount--;
      Serial.printf("[QUEUE] Flushed event (remaining=%d)\n", queueCount);
    } else {
      break; // Stop flushing if backend is still unreachable
    }
  }
}

// ----------------------------------------------------------------------------
// Core Vibration Monitoring
// ----------------------------------------------------------------------------
void updateVibrationState() {
  if (vibrationActive && (long)(millis() - vibrationActiveUntilMs) >= 0) {
    vibrationActive = false;
    sensorStateDirty = true;
  }
}

void handleVibrationMonitoring() {
  bool rawHigh = (digitalRead(PIN_SW420_DO) == VIBRATION_TRIGGER_LEVEL);
  if (!isrVibrationTriggered && !rawHigh) {
    return;
  }

  isrVibrationTriggered = false;
  unsigned long now = millis();

  if (now - lastVibrationRawMs < VIBRATION_DEBOUNCE_MS) {
    return;
  }
  lastVibrationRawMs = now;

  // 1. IMMEDIATE local buzzer activation (never waits for Wi-Fi or HTTP)
  triggerLocalBuzzer();
  Serial.println("[ALARM] Vibration detected! Buzzer activated locally.");

  if (!vibrationActive) {
    vibrationActive = true;
    sensorStateDirty = true;
  }
  vibrationActiveUntilMs = now + VIBRATION_ACTIVE_MS;

  // 2. Cooldown check before generating a cloud alert
  if (now - lastAlertSentMs < ALERT_COOLDOWN_MS) {
    return;
  }
  lastAlertSentMs = now;

  // 3. Send event to cloud backend or buffer offline (one alert per trigger burst)
  if (!portalActive && WiFi.status() == WL_CONNECTED) {
    char ts[32];
    const char* tsPtr = getUtcIsoTimestamp(ts, sizeof(ts)) ? ts : nullptr;
    if (sendVibrationEvent(tsPtr)) {
      Serial.println("[EVENT] Vibration alert stored by backend");
    } else {
      Serial.println("[EVENT] Vibration alert send failed - queued offline");
      enqueueOfflineEvent("VIBRATION_DETECTED", SENSOR_NAME, "Intrusion vibration detected");
    }
  } else {
    Serial.println("[EVENT] Offline - vibration alert queued");
    enqueueOfflineEvent("VIBRATION_DETECTED", SENSOR_NAME, "Intrusion vibration detected");
  }
}

// ----------------------------------------------------------------------------
// Ultrasonic Monitoring (HC-SR04)
// ----------------------------------------------------------------------------
int measureDistanceCm() {
  digitalWrite(PIN_ULTRASONIC_TRIG, LOW);
  delayMicroseconds(2);
  digitalWrite(PIN_ULTRASONIC_TRIG, HIGH);
  delayMicroseconds(10);
  digitalWrite(PIN_ULTRASONIC_TRIG, LOW);

  unsigned long durationUs =
      pulseIn(PIN_ULTRASONIC_ECHO, HIGH, ULTRASONIC_ECHO_TIMEOUT_US);
  if (durationUs == 0) {
    return -1;
  }

  int distanceCm = (int)((durationUs * 0.0343f) / 2.0f);
  if (distanceCm <= 0 || distanceCm > 400) {
    return -1;
  }
  return distanceCm;
}

void handleUltrasonicMonitoring() {
  unsigned long now = millis();
  if (now - lastUltrasonicSampleMs < ULTRASONIC_SAMPLE_MS) {
    return;
  }
  lastUltrasonicSampleMs = now;

  int distance = measureDistanceCm();
  if (distance < 0) {
    return;
  }
  lastDistanceCm = distance;

  if (distance <= ULTRASONIC_TRIGGER_CM) {
    ultrasonicNearStreak++;
    ultrasonicClearStreak = 0;
  } else if (distance >= ULTRASONIC_CLEAR_CM) {
    ultrasonicClearStreak++;
    ultrasonicNearStreak = 0;
  } else {
    // Inside hysteresis band: hold current state, reset counters
    ultrasonicNearStreak = 0;
    ultrasonicClearStreak = 0;
  }

  if (!ultrasonicActive && ultrasonicNearStreak >= ULTRASONIC_CONSECUTIVE_TRIGGERS) {
    ultrasonicActive = true;
    sensorStateDirty = true;
    triggerLocalBuzzer();
    Serial.printf("[ALARM] Ultrasonic intrusion detected at %d cm\n", distance);

    char message[96];
    snprintf(message, sizeof(message),
             "Ultrasonic proximity intrusion detected (%d cm)", distance);

    if (!portalActive && WiFi.status() == WL_CONNECTED) {
      char ts[32];
      const char* tsPtr = getUtcIsoTimestamp(ts, sizeof(ts)) ? ts : nullptr;
      if (sendUltrasonicEvent(distance, tsPtr)) {
        Serial.println("[EVENT] Ultrasonic alert stored by backend");
      } else {
        Serial.println("[EVENT] Ultrasonic alert send failed - queued offline");
        enqueueOfflineEvent("ULTRASONIC_DETECTED", ULTRASONIC_SENSOR_NAME, message);
      }
    } else {
      Serial.println("[EVENT] Offline - ultrasonic alert queued");
      enqueueOfflineEvent("ULTRASONIC_DETECTED", ULTRASONIC_SENSOR_NAME, message);
    }
  } else if (ultrasonicActive && ultrasonicClearStreak >= ULTRASONIC_CONSECUTIVE_CLEARS) {
    ultrasonicActive = false;
    sensorStateDirty = true;
    Serial.printf("[CLEAR] Ultrasonic path clear at %d cm\n", distance);
  }
}

// ----------------------------------------------------------------------------
// BOOT Button (GPIO 0) 3-Second Hold Check for Wi-Fi Reconfiguration
// ----------------------------------------------------------------------------
void handleBootButton() {
  bool pressed = (digitalRead(PIN_BOOT_BUTTON) == LOW);
  if (pressed) {
    if (!bootPressActive) {
      bootPressActive = true;
      bootPressStartMs = millis();
    } else if (!portalActive && (millis() - bootPressStartMs >= BOOT_HOLD_RESET_MS)) {
      Serial.println("[BOOT] Held for 3s -> Entering INTRUSION-SETUP portal...");
      startCaptivePortal();
    }
  } else {
    bootPressActive = false;
  }
}

// ----------------------------------------------------------------------------
// Arduino Setup & Main Loop
// ----------------------------------------------------------------------------
void setup() {
  Serial.begin(115200);
  delay(300);
  Serial.println("\n=== SMART INTRUSION DETECTION SYSTEM (ESP32-S3 N16R8) ===");
  Serial.printf("[BOOT] Firmware %s starting...\n", FIRMWARE_VERSION);

  // Initialize GPIO pins
  pinMode(PIN_SW420_DO, INPUT);
  pinMode(PIN_BUZZER, OUTPUT);
  digitalWrite(PIN_BUZZER, BUZZER_IDLE_LEVEL);
  pinMode(PIN_BOOT_BUTTON, INPUT_PULLUP);

  pinMode(PIN_ULTRASONIC_TRIG, OUTPUT);
  pinMode(PIN_ULTRASONIC_ECHO, INPUT);
  digitalWrite(PIN_ULTRASONIC_TRIG, LOW);

  attachInterrupt(digitalPinToInterrupt(PIN_SW420_DO), onVibrationISR, RISING);

  loadConfig();
  printConfigDiagnostics();

  if (wifiSsid.length() == 0) {
    Serial.println("[BOOT] No saved Wi-Fi credentials. Launching setup portal...");
    startCaptivePortal();
  } else if (!connectToWiFi()) {
    Serial.println("[BOOT] Could not connect to saved Wi-Fi. Launching setup portal...");
    startCaptivePortal();
  } else {
    Serial.println("[BOOT] Sending initial heartbeat...");
    if (sendHeartbeat()) {
      Serial.println("[BOOT] Initial heartbeat accepted - device is ONLINE");
    } else {
      Serial.println("[BOOT] Initial heartbeat failed - fix the HTTP error above; periodic retries continue");
    }
    lastHeartbeatMs = millis();
  }
}

void loop() {
  // Always prioritize local sensors & buzzer
  handleVibrationMonitoring();
  handleUltrasonicMonitoring();
  updateVibrationState();
  updateLocalBuzzer();
  handleBootButton();

  if (portalActive) {
    dnsServer.processNextRequest();
    portalServer.handleClient();
    return;
  }

  unsigned long now = millis();

  // Wi-Fi auto-reconnect if dropped
  if (WiFi.status() != WL_CONNECTED) {
    if (now - lastWifiReconnectAttemptMs >= WIFI_RECONNECT_INTERVAL_MS) {
      lastWifiReconnectAttemptMs = now;
      Serial.println("[WIFI] Reconnecting...");
      WiFi.reconnect();
    }
    return;
  }

  // Retry NTP if not yet synced
  if (!ntpSynced) {
    char tmp[32];
    if (getUtcIsoTimestamp(tmp, sizeof(tmp))) {
      ntpSynced = true;
      Serial.printf("[NTP] Synced: %s\n", tmp);
    }
  }

  // Flush any buffered offline events
  flushOfflineQueue();

  // Push sensor state changes (vibration/ultrasonic start or clear) promptly
  reportSensorStateIfChanged();

  // Periodic 15-second heartbeat
  if (now - lastHeartbeatMs >= HEARTBEAT_INTERVAL_MS) {
    lastHeartbeatMs = now;
    if (sendHeartbeat()) {
      sensorStateDirty = false;
    }
  }
}
