package com.smartintrusion;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "app.device.heartbeat-interval-seconds=15",
        "app.device.offline-threshold-seconds=5"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class OfflineThresholdGuardTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void misconfiguredThresholdFallsBackToThreeHeartbeatIntervals() throws Exception {
        String heartbeat = """
                {
                  "deviceId": "ESP32S3_INTRUSION_01",
                  "status": "ONLINE"
                }
                """;

        mockMvc.perform(post("/api/heartbeat")
                        .header("X-API-KEY", "test-secret-api-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(heartbeat))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.offlineThresholdSeconds").value(45));

        mockMvc.perform(get("/api/device/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.online").value(true))
                .andExpect(jsonPath("$.offlineThresholdSeconds").value(45));
    }
}
