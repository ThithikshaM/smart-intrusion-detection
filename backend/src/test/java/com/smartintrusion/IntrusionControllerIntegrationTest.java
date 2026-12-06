package com.smartintrusion;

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

import static org.hamcrest.Matchers.*;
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
}
