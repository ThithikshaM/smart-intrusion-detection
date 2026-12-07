/**
 * Smart Intrusion Detection System - Frontend Configuration
 *
 * Relative paths are used everywhere so the site works on GitHub Pages
 * under https://<username>.github.io/<repo-name>/ as well as locally.
 */
window.APP_CONFIG = {
  // Default production Render HTTPS backend URL (no trailing slash).
  // Can be overridden via localStorage ('sids_backend_url') or ?api=<url>
  DEFAULT_BACKEND_URL: "https://smart-intrusion-backend.onrender.com",

  // Polling interval in milliseconds (2.5 seconds)
  POLL_INTERVAL_MS: 2500,

  // How long (ms) a newly arrived vibration event keeps the live alert banner in active red state
  ACTIVE_ALERT_WINDOW_MS: 60000,

  // Hardware & Device metadata
  DEVICE_NAME: "ESP32-S3 N16R8",
  DEVICE_ID: "ESP32S3_INTRUSION_01",
  SENSOR_NAME: "SW-420",
  ULTRASONIC_SENSOR_NAME: "HC-SR04"
};
