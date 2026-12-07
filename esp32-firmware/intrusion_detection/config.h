#ifndef INTRUSION_CONFIG_H
#define INTRUSION_CONFIG_H

// ============================================================================
// SMART INTRUSION DETECTION SYSTEM - ESP32-S3 N16R8 Configuration
// ============================================================================
// Board: ESP32-S3 N16R8 (16MB Flash, 8MB OPI PSRAM, 3.3V Logic)
//
// CONFIRMED HARDWARE GPIO MAPPING:
// - GPIO 5 : SW-420 Vibration Sensor Digital Output (DO)
// - GPIO 4 : HC-SR04 / JSN-SR04T ultrasonic TRIGGER
// - GPIO 6 : Existing ultrasonic ECHO connection (preserved wiring)
// - GPIO 7 : 3.3V Active Buzzer Control
// - GPIO 0 : Built-in BOOT button (hold 3 seconds to enter Wi-Fi setup portal)
//
// IMPORTANT: GPIOs are 3.3V logic. If your ultrasonic module outputs a 5V ECHO,
// use a voltage divider (e.g. 1k/2k) or a 3.3V-compatible module on GPIO 6.
// ============================================================================

// Firmware Identification
#define FIRMWARE_VERSION        "1.1.0"

// Device Identification
#define DEVICE_ID               "ESP32S3_INTRUSION_01"
#define SENSOR_NAME             "SW-420"
#define ULTRASONIC_SENSOR_NAME  "HC-SR04"

// GPIO Pin Assignments
#define PIN_SW420_DO            5
#define PIN_ULTRASONIC_TRIG     4
#define PIN_ULTRASONIC_ECHO     6
#define PIN_BUZZER              7
#define PIN_BOOT_BUTTON         0   // Built-in BOOT button for Wi-Fi reconfiguration

// Buzzer Logic Level (HIGH = active for standard 3.3V active buzzer)
#define BUZZER_ACTIVE_LEVEL     HIGH
#define BUZZER_IDLE_LEVEL       LOW

// Vibration Detection & Alarm Timing
#define VIBRATION_TRIGGER_LEVEL HIGH
#define VIBRATION_DEBOUNCE_MS   150UL   // Ignore micro-bounces shorter than 150ms
#define VIBRATION_ACTIVE_MS     3000UL  // Keep "vibration active" state for 3s after a trigger
#define ALERT_COOLDOWN_MS       5000UL  // Minimum 5s between cloud alerts for sustained vibration

// Ultrasonic Detection (HC-SR04 / JSN-SR04T)
#define ULTRASONIC_TRIGGER_CM           50     // Intrusion when an object is closer than 50 cm
#define ULTRASONIC_CLEAR_CM             70     // Clear only after distance rises above 70 cm (hysteresis)
#define ULTRASONIC_SAMPLE_MS            200UL  // Measure every 200ms
#define ULTRASONIC_CONSECUTIVE_TRIGGERS 3      // Require 3 close readings (~600ms) before alerting
#define ULTRASONIC_CONSECUTIVE_CLEARS   3      // Require 3 clear readings before clearing status
#define ULTRASONIC_ECHO_TIMEOUT_US      25000UL

// Shared Alarm
#define BUZZER_ALARM_MS         2000UL  // Sound buzzer for 2 seconds per trigger

// Wi-Fi Provisioning Portal (Captive Portal)
#define SETUP_AP_SSID           "INTRUSION-SETUP"
#define SETUP_AP_PASSWORD       ""      // Open AP for easy mobile/laptop setup
#define BOOT_HOLD_RESET_MS      3000UL  // Hold BOOT (GPIO 0) for 3s to enter setup mode
#define WIFI_CONNECT_TIMEOUT_MS 20000UL // 20s timeout before falling back / retrying
#define WIFI_RECONNECT_INTERVAL_MS 15000UL

// Cloud Backend Configuration (Defaults - can also be updated via Setup Portal)
// Replace with your deployed Render HTTPS URL (no trailing slash)
#define DEFAULT_BACKEND_URL     "https://smart-intrusion-backend.onrender.com"
// Replace with your production API key before flashing, or enter in Setup Portal
#define DEFAULT_API_KEY         "CHANGE_ME_DEVICE_API_KEY"

// HTTP & Retry Configuration
#define HTTP_TIMEOUT_MS         8000
#define HTTP_MAX_RETRIES        3
#define HTTP_RETRY_DELAY_MS     400UL

// Heartbeat, Sensor State & Offline Queue
#define HEARTBEAT_INTERVAL_MS       15000UL // Send heartbeat every 15 seconds
#define SENSOR_STATE_REPORT_MIN_MS  1000UL  // Min gap before pushing a sensor-state change
#define OFFLINE_QUEUE_CAPACITY      20      // Buffer up to 20 events when offline

// NTP Time Synchronization (UTC)
#define NTP_SERVER_1            "pool.ntp.org"
#define NTP_SERVER_2            "time.nist.gov"

#endif // INTRUSION_CONFIG_H
