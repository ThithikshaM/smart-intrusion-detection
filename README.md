# SMART INTRUSION DETECTION SYSTEM

An end-to-end IoT security monitoring platform built with **ESP32-S3 N16R8**, **SW-420 vibration sensor**, **HC-SR04 ultrasonic sensor**, **3.3V active buzzer**, **Java 21 Spring Boot**, **MySQL (local) / PostgreSQL (Render)**, **Docker**, **Render**, and a **GitHub Pages SOC Dashboard**.

---

## 1. System Architecture

```text
[SW-420 Vibration Sensor (GPIO 5)]      [HC-SR04 Ultrasonic (TRIG 4 / ECHO 6)]
                │                                      │
                ▼                                      ▼
        [ESP32-S3 N16R8] ──(Local, Wi-Fi Independent)──► [3.3V Buzzer (GPIO 7)]
                │
                │ Wi-Fi + HTTPS POST (X-API-KEY)
                ▼
[Java 21 Spring Boot REST API (Render Docker + Render Postgres)]
                │
                │ Spring Data JPA
                ▼
[Database: local MySQL / production PostgreSQL]
                │
                │ Polling (2.5s) via HTTPS + CORS
                ▼
[SOC Web Dashboard (GitHub Pages)]
```

- **Local-First Safety:** The buzzer activates **immediately** on vibration or ultrasonic intrusion even if Wi-Fi, internet, or the cloud backend is offline.
- **Zero Laptop Dependency:** Once firmware is uploaded and Wi-Fi is configured, the ESP32-S3 communicates directly with the cloud backend over HTTPS.
- **Edge-triggered alerts:** Each sensor raises one alert when a detection starts. Sustained vibration is limited by a 5s cooldown; the ultrasonic alert fires once per intrusion and clears via heartbeat when the path is clear.

---

## 2. Hardware & Confirmed GPIO Wiring

| Component | ESP32-S3 N16R8 Pin | Notes |
|---|---|---|
| **SW-420 Sensor Signal (`DO`)** | **GPIO 5** | Digital input (interrupt + polling) |
| **HC-SR04 Ultrasonic TRIG** | **GPIO 4** | Digital output (10µs trigger pulse) |
| **HC-SR04 Ultrasonic ECHO** | **GPIO 6** | Existing ECHO wiring; use a voltage divider if the module outputs 5V |
| **3.3V Buzzer (`+` / Signal)** | **GPIO 7** | Digital output (`HIGH` = alarm active) |
| **Wi-Fi Setup Reset (`BOOT`)** | **GPIO 0** | Built-in button; hold 3 seconds to enter `INTRUSION-SETUP` |
| **Power (`VCC` / `GND`)** | **Per module / GND** | Common ground required for all modules |

> **Electrical Safety:** ESP32-S3 GPIOs are strictly **3.3V logic**. If your ultrasonic module drives ECHO at 5V, use a resistor divider (e.g. 1kΩ/2kΩ) before GPIO 6. Power the HC-SR04 VCC according to its datasheet (typically 5V) and share ground.

Pin numbers live in `esp32-firmware/intrusion_detection/config.h` if your wiring differs.

---

## 3. ESP32-S3 Firmware Upload & Wi-Fi Provisioning

### Firmware Location
- `esp32-firmware/intrusion_detection/intrusion_detection.ino`
- `esp32-firmware/intrusion_detection/config.h`

### Arduino IDE Board Settings (ESP32-S3 N16R8)
1. Open `esp32-firmware/intrusion_detection/intrusion_detection.ino` in Arduino IDE.
2. Select **Board:** `ESP32S3 Dev Module`
3. Set **Flash Size:** `16MB (128Mb)`
4. Set **Partition Scheme:** `16M Flash (3MB APP/9.9MB FATFS)`
5. Set **PSRAM:** `OPI PSRAM`
6. Set **USB CDC On Boot:** `Enabled` (if using native USB serial monitor)
7. Connect via USB, select the COM port, and click **Upload**.

### Wi-Fi Provisioning Portal (`INTRUSION-SETUP`)
1. On first boot (or when holding the **BOOT button `GPIO 0`** for **3 seconds**), the ESP32-S3 creates an open Wi-Fi Access Point named **`INTRUSION-SETUP`**.
2. Connect your phone or laptop to **`INTRUSION-SETUP`**.
3. A captive portal opens automatically (or browse to `http://192.168.4.1`).
4. Enter your **Wi-Fi SSID**, **Wi-Fi Password**, **Backend HTTPS URL**, and **Device API Key**, then click **Save & Connect**.
5. Credentials are stored in ESP32 NVS and persist across reboots.

### Independent Power Supply
After uploading the firmware once:
1. Unplug the ESP32-S3 from your laptop.
2. Power it via a **5V USB wall adapter**, **power bank**, or regulated supply.
3. It reconnects to Wi-Fi automatically, syncs NTP UTC time, sends 15s heartbeats, and monitors both sensors continuously. Arduino IDE does not need to stay open.

### Detection Behavior
| Sensor | Event type | Trigger | Clear |
|---|---|---|---|
| SW-420 | `VIBRATION_DETECTED` | 150ms debounce, 5s alert cooldown | `vibrationActive` drops after 3s of no vibration |
| HC-SR04 | `ULTRASONIC_DETECTED` | 3 consecutive readings ≤ 50cm | 3 consecutive readings ≥ 70cm clear `ultrasonicActive` |

Both sensors activate the local buzzer for 2 seconds and send one alert per detection. Sensor state (`vibrationActive`, `ultrasonicActive`, `distanceCm`) is included in every heartbeat and pushed immediately when a state changes, so the dashboard clears status when detection stops.

---

## 4. Backend & Database

### Database Strategy
- **Local development:** MySQL via `docker-compose.yml` (unchanged).
- **Production (Render):** Render Postgres (free plan) provisioned by `render.yaml`. The backend receives Render's `DATABASE_URL` (`postgresql://...`) and converts it to a JDBC URL at startup (`RenderDataSourceConfig`). No manual JDBC string is required.
- JPA/Hibernate auto-detects the SQL dialect; schema is created/updated by `spring.jpa.hibernate.ddl-auto=update`.

### Database Tables
- `events`: `id`, `device_id`, `sensor_name`, `event_type`, `message`, `event_timestamp`, `created_at`
- `devices`: `id`, `device_id` (unique), `device_status`, `last_heartbeat`, `vibration_active`, `ultrasonic_active`, `distance_cm`, `sensor_updated_at`, `created_at`

### REST API Endpoints

| Method | Endpoint | Auth | Description |
|---|---|---|---|
| `POST` | `/api/events` | `X-API-KEY` | Record a vibration (`VIBRATION_DETECTED`) or ultrasonic (`ULTRASONIC_DETECTED`) event |
| `POST` | `/api/heartbeat` | `X-API-KEY` | Update heartbeat, sensor states (`vibrationActive`, `ultrasonicActive`, `distanceCm`) |
| `GET` | `/api/events` | Public | Paginated history (`search`, `startDate`, `endDate`, `page`, `size`) |
| `GET` | `/api/events/latest` | Public | Latest recorded event (`204 No Content` if none) |
| `GET` | `/api/dashboard/stats` | Public | KPI metrics for both sensors + device state |
| `GET` | `/api/device/status` | Public | Device online/offline (45s threshold) + sensor states |
| `GET` | `/api/health` | Public | Service and database connectivity check |

`POST /api/events` example:

```json
{
  "deviceId": "ESP32S3_INTRUSION_01",
  "sensor": "HC-SR04",
  "event": "ULTRASONIC_DETECTED",
  "message": "Ultrasonic proximity intrusion detected (24 cm)"
}
```

`POST /api/heartbeat` example:

```json
{
  "deviceId": "ESP32S3_INTRUSION_01",
  "status": "ONLINE",
  "vibrationActive": false,
  "ultrasonicActive": true,
  "distanceCm": 24
}
```

---

## 5. Local Development & Docker

```bash
# Backend tests (H2 in-memory)
cd backend
mvn test

# Full stack with MySQL
cp .env.example .env
# Edit .env (local passwords + APP_API_KEY)
docker compose up --build -d
```

Verify health: `http://localhost:8080/api/health`

---

## 6. Cloud Deployment

### 6.1 Backend on Render (Blueprint)

`render.yaml` provisions both the **free Postgres database** and the **Docker web service**.

1. Open [Render Dashboard](https://dashboard.render.com) → **New +** → **Blueprint**.
2. Select the GitHub repo `ThithikshaM/smart-intrusion-detection`.
3. Apply the Blueprint. Render creates:
   - `smart-intrusion-db` (free Postgres)
   - `smart-intrusion-backend` (Docker, root directory `backend`)
4. Wait for the deploy to finish. Render injects `PORT`, so the app binds to the assigned port automatically.
5. Confirm: `https://<your-service>.onrender.com/api/health` returns `{"status":"UP","database":"UP"}`.
6. Copy the generated **`APP_API_KEY`** from the service's **Environment** tab (needed for the ESP32 setup portal).
7. If the service name was available, the URL is `https://smart-intrusion-backend.onrender.com`. If Render appended a suffix, copy the actual URL from the dashboard.

### 6.2 Environment Variables (Render)

| Variable | Source | Purpose |
|---|---|---|
| `DATABASE_URL` | Render Postgres binding (`render.yaml`) | Internal Postgres URI; converted to JDBC at startup |
| `APP_API_KEY` | Auto-generated by Blueprint | ESP32 `X-API-KEY`; copy into the setup portal |
| `APP_CORS_ALLOWED_ORIGINS` | `https://thithiksham.github.io` | Allows the GitHub Pages dashboard |
| `APP_DEVICE_HEARTBEAT_INTERVAL_SECONDS` | `15` | Heartbeat cadence |
| `APP_DEVICE_OFFLINE_THRESHOLD_SECONDS` | `45` | Offline detection |
| `PORT` | Injected by Render | Do **not** hardcode |

> Render free web services sleep after 15 minutes idle; the first request can take ~30–50 seconds. The dashboard keeps the `Connecting...` badge, shows `Waking backend...` after 6 seconds, and retries automatically instead of failing after a single timeout.

> The offline threshold is enforced at a minimum of **3× the heartbeat interval** (45s with the 15s default). If the `APP_DEVICE_OFFLINE_THRESHOLD_SECONDS` value on the service drifts below that (for example a stale `5`), the backend logs a warning and uses the safe value so the dashboard cannot flap between ONLINE and OFFLINE.

### 6.4 Keeping the Free Backend Awake

`.github/workflows/keep-backend-warm.yml` pings `/api/health` every 10 minutes. This keeps the Render free instance inside its 750 monthly instance-hours (one always-on service is ~744 hours/month) and avoids cold starts. Note that GitHub may delay scheduled runs at busy times, and scheduled workflows are disabled after 60 days without repository activity.

### 6.3 Frontend on GitHub Pages

- Pushes to `main` deploy `./frontend` via `.github/workflows/deploy-pages.yml`.
- The dashboard's default backend is `https://smart-intrusion-backend.onrender.com` (`frontend/js/config.js`).
- If your Render URL differs, either edit `DEFAULT_BACKEND_URL` and push, or set it at runtime in **System Information → Backend Endpoint Configuration** (stored in browser storage). You can also use `?api=https://your-backend.onrender.com`.
- `localhost`/`127.0.0.1` backend URLs are ignored on the deployed site, even if previously saved in browser storage. They only work when the dashboard itself is opened from localhost.

---

## 7. Testing

```bash
# 1. Health
curl https://<backend>/api/health

# 2. Heartbeat with sensor state (replace KEY)
curl -X POST https://<backend>/api/heartbeat \
  -H "Content-Type: application/json" -H "X-API-KEY: KEY" \
  -d '{"deviceId":"ESP32S3_INTRUSION_01","status":"ONLINE","vibrationActive":false,"ultrasonicActive":true,"distanceCm":24}'

# 3. Ultrasonic alert
curl -X POST https://<backend>/api/events \
  -H "Content-Type: application/json" -H "X-API-KEY: KEY" \
  -d '{"deviceId":"ESP32S3_INTRUSION_01","sensor":"HC-SR04","event":"ULTRASONIC_DETECTED","message":"Ultrasonic proximity intrusion detected (24 cm)"}'

# 4. Read back
curl https://<backend>/api/dashboard/stats
curl https://<backend>/api/events?page=0&size=5
```

Expected dashboard behavior:
- "Backend Connected" badge turns green.
- New events appear within the 2.5s poll and highlight the live alert panel with the sensor name, date, and time.
- Vibration/ultrasonic status pills show `NORMAL/CLEAR` when idle and `TRIGGERED/DETECTED` (red) while active; they return to normal when the device reports the cleared state.
- History and CSV export include both sensor types.

---

## 8. Troubleshooting

- **Dashboard shows "Backend Unreachable":** Verify `/api/health` in a browser; wait for the free Render instance to wake; confirm `APP_CORS_ALLOWED_ORIGINS` contains `https://thithiksham.github.io` exactly (scheme + host, no path).
- **Dashboard stuck on "Connecting..." / "Loading events from backend...":** The Render free instance is waking (up to ~60s). The dashboard shows `Waking backend...` and auto-retries; use **Retry now** in the banner or the table, or run the keep-warm workflow. If it persists, the backend is returning 5xx — check Render logs.
- **ESP32 returns HTTP 401:** The Device API Key entered in `INTRUSION-SETUP` must match Render's `APP_API_KEY` (copy it from the Render service Environment tab).
- **Device shows OFFLINE:** Heartbeats must arrive within the effective threshold (45s by default). Check Wi-Fi signal and the Render URL/key; `Last Heartbeat --` means no heartbeat has ever been stored.
- **Sensors show N/A:** The backend only reports `NORMAL/CLEAR/TRIGGERED/DETECTED` while the device is ONLINE; N/A with no heartbeat is genuine, not a frontend error.
- **No ultrasonic alerts:** Confirm TRIG→GPIO4 and ECHO→GPIO6 wiring, common ground, and that ECHO is level-shifted to 3.3V. Check Serial Monitor for `[ALARM] Ultrasonic intrusion detected at N cm`.
- **Changing Wi-Fi networks:** Hold BOOT (`GPIO 0`) for 3 seconds to reopen `INTRUSION-SETUP`.
- **TLS note:** The firmware uses `WiFiClientSecure::setInsecure()` — traffic is encrypted, but the Render TLS certificate chain is not validated on-device. This is a known trade-off so CA rotation cannot brick the deployed device; enable certificate pinning if the firmware will be reflashed whenever the CA changes.
- **Database labels:** The production backend runs on **PostgreSQL** (Render Postgres). MySQL is only used by the local `docker-compose.yml` development stack.
