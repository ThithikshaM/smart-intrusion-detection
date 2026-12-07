package com.smartintrusion;

import com.smartintrusion.entity.Device;
import com.smartintrusion.repository.DeviceRepository;
import com.smartintrusion.repository.IntrusionEventRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class IntrusionControllerIntegrationTest {

    private static final String VALID_API_KEY = "test-secret-api-key";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private IntrusionEventRepository eventRepository;

    @Autowired
    private DeviceRepository deviceRepository;

    @BeforeEach
    void cleanDatabase() {
        eventRepository.deleteAll();
        deviceRepository.deleteAll();
    }

    @Test
    void healthEndpointReturnsUp() throws Exception {
        mockMvc.perform(get("/api/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.database").value("UP"));

        mockMvc.perform(get("/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void postEventRequiresValidApiKey() throws Exception {
        String body = """
                {
                  "deviceId": "ESP32S3_INTRUSION_01",
                  "sensor": "SW-420",
                  "event": "VIBRATION_DETECTED",
                  "message": "Intrusion vibration detected"
                }
                """;

        mockMvc.perform(post("/api/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("Unauthorized"));

        mockMvc.perform(post("/api/events")
                        .header("X-API-KEY", "wrong-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void postEventValidatesRequiredFields() throws Exception {
        String invalidBody = """
                {
                  "deviceId": "",
                  "sensor": "SW-420"
                }
                """;

        mockMvc.perform(post("/api/events")
                        .header("X-API-KEY", VALID_API_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(invalidBody))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Validation Failed"));
    }

    @Test
    void postEventAndHeartbeatUpdateStatsAndHistory() throws Exception {
        String heartbeatBody = """
                {
                  "deviceId": "ESP32S3_INTRUSION_01",
                  "status": "ONLINE"
                }
                """;

        mockMvc.perform(post("/api/heartbeat")
                        .header("X-API-KEY", VALID_API_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(heartbeatBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ONLINE"))
                .andExpect(jsonPath("$.online").value(true));

        String eventBody = """
                {
                  "deviceId": "ESP32S3_INTRUSION_01",
                  "sensor": "SW-420",
                  "event": "VIBRATION_DETECTED",
                  "message": "Intrusion vibration detected"
                }
                """;

        mockMvc.perform(post("/api/events")
                        .header("X-API-KEY", VALID_API_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(eventBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.deviceId").value("ESP32S3_INTRUSION_01"))
                .andExpect(jsonPath("$.sensor").value("SW-420"))
                .andExpect(jsonPath("$.event").value("VIBRATION_DETECTED"));

        mockMvc.perform(get("/api/events/latest"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.event").value("VIBRATION_DETECTED"));

        mockMvc.perform(get("/api/dashboard/stats"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalVibrationAlerts").value(1))
                .andExpect(jsonPath("$.todaysAlerts").value(1))
                .andExpect(jsonPath("$.totalStoredEvents").value(1))
                .andExpect(jsonPath("$.deviceStatus").value("ONLINE"))
                .andExpect(jsonPath("$.deviceOnline").value(true));

        mockMvc.perform(get("/api/events")
                        .param("search", "SW-420")
                        .param("page", "0")
                        .param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.totalElements").value(1));
    }

    @Test
    void eventHistoryQueryHandlesNullEmptyAndDateFilters() throws Exception {
        String oldEvent = """
                {
                  "deviceId": "ESP32S3_INTRUSION_01",
                  "sensor": "SW-420",
                  "event": "VIBRATION_DETECTED",
                  "message": "Old vibration event",
                  "eventTimestamp": "2020-05-01T10:00:00Z"
                }
                """;
        String newEvent = """
                {
                  "deviceId": "ESP32S3_INTRUSION_01",
                  "sensor": "HC-SR04",
                  "event": "ULTRASONIC_DETECTED",
                  "message": "New ultrasonic event",
                  "eventTimestamp": "2026-12-07T10:00:00Z"
                }
                """;

        mockMvc.perform(post("/api/events")
                        .header("X-API-KEY", VALID_API_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(oldEvent))
                .andExpect(status().isCreated());
        mockMvc.perform(post("/api/events")
                        .header("X-API-KEY", VALID_API_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(newEvent))
                .andExpect(status().isCreated());

        // Dashboard default request: search/start/end all null.
        mockMvc.perform(get("/api/events")
                        .param("page", "0")
                        .param("size", "15"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.content[0].sensor").value("HC-SR04"));

        // Empty search behaves like no filter.
        mockMvc.perform(get("/api/events")
                        .param("search", ""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2));

        // Date-only filter, no search.
        mockMvc.perform(get("/api/events")
                        .param("startDate", "2020-01-01")
                        .param("endDate", "2020-12-31"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].sensor").value("SW-420"));

        // Search combined with a date filter.
        mockMvc.perform(get("/api/events")
                        .param("search", "ultrasonic")
                        .param("startDate", "2026-01-01"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].event").value("ULTRASONIC_DETECTED"));
    }

    @Test
    void ultrasonicEventIsStoredAndCounted() throws Exception {
        String eventBody = """
                {
                  "deviceId": "ESP32S3_INTRUSION_01",
                  "sensor": "HC-SR04",
                  "event": "ULTRASONIC_DETECTED",
                  "message": "Ultrasonic proximity intrusion detected (24 cm)"
                }
                """;

        mockMvc.perform(post("/api/events")
                        .header("X-API-KEY", VALID_API_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(eventBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.sensor").value("HC-SR04"))
                .andExpect(jsonPath("$.event").value("ULTRASONIC_DETECTED"));

        mockMvc.perform(get("/api/events/latest"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.event").value("ULTRASONIC_DETECTED"));

        mockMvc.perform(get("/api/dashboard/stats"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalUltrasonicAlerts").value(1))
                .andExpect(jsonPath("$.totalVibrationAlerts").value(0))
                .andExpect(jsonPath("$.lastDetectedUltrasonic").isNotEmpty())
                .andExpect(jsonPath("$.lastDetectedVibration").value(nullValue()));
    }

    @Test
    void heartbeatCarriesAndClearsSensorState() throws Exception {
        String activeHeartbeat = """
                {
                  "deviceId": "ESP32S3_INTRUSION_01",
                  "status": "ONLINE",
                  "vibrationActive": true,
                  "ultrasonicActive": true,
                  "distanceCm": 24
                }
                """;

        mockMvc.perform(post("/api/heartbeat")
                        .header("X-API-KEY", VALID_API_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(activeHeartbeat))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.vibrationActive").value(true))
                .andExpect(jsonPath("$.ultrasonicActive").value(true))
                .andExpect(jsonPath("$.distanceCm").value(24));

        mockMvc.perform(get("/api/device/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.vibrationActive").value(true))
                .andExpect(jsonPath("$.ultrasonicActive").value(true));

        String clearedHeartbeat = """
                {
                  "deviceId": "ESP32S3_INTRUSION_01",
                  "status": "ONLINE",
                  "vibrationActive": false,
                  "ultrasonicActive": false,
                  "distanceCm": 180
                }
                """;

        mockMvc.perform(post("/api/heartbeat")
                        .header("X-API-KEY", VALID_API_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(clearedHeartbeat))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.vibrationActive").value(false))
                .andExpect(jsonPath("$.ultrasonicActive").value(false))
                .andExpect(jsonPath("$.distanceCm").value(180));
    }

    @Test
    void repeatedHeartbeatsKeepDeviceOnlineWithoutDuplicates() throws Exception {
        String heartbeatBody = """
                {
                  "deviceId": "ESP32S3_INTRUSION_01",
                  "status": "ONLINE",
                  "vibrationActive": false,
                  "ultrasonicActive": false,
                  "distanceCm": 180
                }
                """;

        for (int i = 0; i < 3; i++) {
            mockMvc.perform(post("/api/heartbeat")
                            .header("X-API-KEY", VALID_API_KEY)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(heartbeatBody))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("ONLINE"))
                    .andExpect(jsonPath("$.online").value(true));
        }

        assertEquals(1L, deviceRepository.count(), "Repeated heartbeats must not create duplicate devices");

        mockMvc.perform(get("/api/device/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deviceId").value("ESP32S3_INTRUSION_01"))
                .andExpect(jsonPath("$.status").value("ONLINE"))
                .andExpect(jsonPath("$.online").value(true))
                .andExpect(jsonPath("$.lastHeartbeat").isNotEmpty());
    }

    @Test
    void staleHeartbeatReportsOffline() throws Exception {
        String heartbeatBody = """
                {
                  "deviceId": "ESP32S3_INTRUSION_01",
                  "status": "ONLINE"
                }
                """;

        mockMvc.perform(post("/api/heartbeat")
                        .header("X-API-KEY", VALID_API_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(heartbeatBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.online").value(true));

        Device device = deviceRepository.findByDeviceId("ESP32S3_INTRUSION_01").orElseThrow();
        device.setLastHeartbeat(Instant.now().minusSeconds(120));
        deviceRepository.save(device);

        mockMvc.perform(get("/api/device/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("OFFLINE"))
                .andExpect(jsonPath("$.online").value(false));

        mockMvc.perform(get("/api/dashboard/stats"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deviceStatus").value("OFFLINE"))
                .andExpect(jsonPath("$.deviceOnline").value(false));
    }

    @Test
    void corsAllowsGitHubPagesOrigin() throws Exception {
        mockMvc.perform(options("/api/events")
                        .header("Origin", "https://thithiksham.github.io")
                        .header("Access-Control-Request-Method", "POST")
                        .header("Access-Control-Request-Headers", "X-API-KEY,Content-Type"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "https://thithiksham.github.io"));
    }
}
