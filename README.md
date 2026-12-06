# SMART INTRUSION DETECTION SYSTEM

An end-to-end IoT security monitoring platform built with **ESP32-S3 N16R8**, **SW-420 vibration sensor**, **3.3V active buzzer**, **Java 21 Spring Boot**, **MySQL**, **Docker**, **Render**, and a **GitHub Pages SOC Dashboard**.

---

## 1. System Architecture

```text
[SW-420 Vibration Sensor (GPIO 5)]
        │
        ▼
[ESP32-S3 N16R8] ──(Local, Wi-Fi Independent)──► [3.3V Buzzer (GPIO 7)]
        │
        │ Wi-Fi + HTTPS POST (X-API-KEY)
        ▼
[Java 21 Spring Boot REST API (Render Docker)]
        │
        │ Spring Data JPA
        ▼
[Persistent MySQL Database (smart_intrusion_db)]
        │
        │ Polling (2.5s) via HTTPS + CORS
        ▼
[SOC Web Dashboard (GitHub Pages)]
```

- **Local-First Safety:** The 3.3V buzzer activates **immediately** on vibration even if Wi-Fi, internet, or the cloud backend is offline.
- **Zero Laptop Dependency:** Once firmware is uploaded and Wi-Fi is configured, the ESP32-S3 communicates directly with the cloud backend over HTTPS.

---

## 2. Hardware & Confirmed GPIO Wiring

| Component | ESP32-S3 N16R8 Pin | Notes |
|---|---|---|
| **SW-420 Sensor Signal (`DO`)** | **GPIO 5** | Digital input (interrupt + polling) |
| **Existing `ECHO` Connection** | **GPIO 6** | Preserved as-is (`PIN_ECHO_RESERVED`), unassigned in logic |
| **3.3V Buzzer (`+` / Signal)** | **GPIO 7** | Digital output (`HIGH` = alarm active) |
| **Wi-Fi Setup Reset (`BOOT`)** | **GPIO 0** | Built-in button; hold 3 seconds to enter `INTRUSION-SETUP` |
| **Power (`VCC` / `GND`)** | **3.3V / GND** | Connect SW-420 & buzzer grounds to common ESP32-S3 `GND` |

> **Electrical Safety:** ESP32-S3 GPIO pins are strictly **3.3V logic**. Power the SW-420 from `3.3V` and use a `3.3V` buzzer.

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
5. Credentials are stored in ESP32 NVS (`Preferences`) and persist across reboots and power cycles.

### Independent Power Supply
After uploading the firmware once:
1. Unplug the ESP32-S3 from your laptop.
2. Power it via a **5V USB wall adapter**, **5V power bank**, or **regulated 5V/3.3V power supply**.
3. The ESP32-S3 automatically reconnects to your saved Wi-Fi, syncs NTP UTC time, sends 15-second heartbeats, and monitors the SW-420 continuously.

---

## 4. Backend & Database (`smart_intrusion_db`)

### Database Tables
- `events`: `id`, `device_id`, `sensor_name`, `event_type`, `message`, `event_timestamp`, `created_at`
- `devices`: `id`, `device_id` (unique), `device_status`, `last_heartbeat`, `created_at`

### REST API Endpoints

| Method | Endpoint | Auth | Description |
|---|---|---|---|
| `POST` | `/api/events` | `X-API-KEY` | Record a genuine ESP32 vibration event |
| `POST` | `/api/heartbeat` | `X-API-KEY` | Update device heartbeat (`ONLINE`) |
| `GET` | `/api/events` | Public | Paginated event history (`search`, `startDate`, `endDate`, `page`, `size`) |
| `GET` | `/api/events/latest` | Public | Latest recorded event (`204 No Content` if none) |
| `GET` | `/api/dashboard/stats` | Public | Overview KPI metrics |
| `GET` | `/api/device/status` | Public | Device online/offline status (`45s` threshold) |
| `GET` | `/api/health` | Public | Service and MySQL connectivity check |

---

## 5. Local Development & Docker

### Run Backend Unit & Integration Tests
```bash
cd backend
mvn test
```

### Run Full Stack with Docker Compose
```bash
cp .env.example .env
# Edit .env with your local passwords and APP_API_KEY
docker compose up --build -d
```
Verify health: `http://localhost:8080/api/health`

---

## 6. Cloud Deployment

### External Persistent MySQL
Render's free tier does not provide persistent MySQL storage. Use a managed persistent MySQL provider (such as **Aiven MySQL**, **TiDB Cloud**, or **Railway MySQL**) and create database `smart_intrusion_db`.

### Backend on Render (Docker)
1. Connect this GitHub repository in Render (`New +` -> `Blueprint` using `render.yaml`, or `Web Service` -> `Docker` with Root Directory `backend`).
2. Set environment variables:
   - `SPRING_DATASOURCE_URL`
   - `SPRING_DATASOURCE_USERNAME`
   - `SPRING_DATASOURCE_PASSWORD`
   - `APP_API_KEY`
   - `APP_CORS_ALLOWED_ORIGINS=https://thithiksham.github.io`
3. Verify `https://<your-render-service>.onrender.com/api/health` returns `{"status":"UP","database":"UP"}`.

### Frontend on GitHub Pages
- Pushes to `main` automatically deploy `./frontend` via `.github/workflows/deploy-pages.yml`.
- Update `DEFAULT_BACKEND_URL` in `frontend/js/config.js` (or set it in the dashboard's **System Information** tab) to point to your live Render HTTPS URL.

---

## 7. Troubleshooting

- **Dashboard shows "Backend Unreachable":** Verify `https://<your-backend>/api/health` in a browser, and ensure `APP_CORS_ALLOWED_ORIGINS` matches your GitHub Pages origin (`https://thithiksham.github.io`). Note: Render free tier sleeps after 15 minutes of inactivity and takes ~30–50s to wake on the first request.
- **ESP32 returns HTTP 401:** Confirm the `Device API Key` entered in `INTRUSION-SETUP` matches `APP_API_KEY` on Render.
- **Device shows OFFLINE:** Check Wi-Fi signal strength; heartbeat runs every 15s and marks `OFFLINE` after 45s without communication.
- **Changing Wi-Fi networks:** Hold the ESP32-S3 **BOOT (`GPIO 0`)** button for 3 seconds to reopen `INTRUSION-SETUP`.
