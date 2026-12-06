package com.smartintrusion.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
@ConfigurationProperties(prefix = "app")
public class AppProperties {

    private final Security security = new Security();
    private final Device device = new Device();
    private final Cors cors = new Cors();

    public Security getSecurity() {
        return security;
    }

    public Device getDevice() {
        return device;
    }

    public Cors getCors() {
        return cors;
    }

    public static class Security {
        private String apiKey;

        public String getApiKey() {
            return apiKey;
        }

        public void setApiKey(String apiKey) {
            this.apiKey = apiKey;
        }
    }

    public static class Device {
        private String defaultDeviceId = "ESP32S3_INTRUSION_01";
        private long heartbeatIntervalSeconds = 15;
        private long offlineThresholdSeconds = 45;

        public String getDefaultDeviceId() {
            return defaultDeviceId;
        }

        public void setDefaultDeviceId(String defaultDeviceId) {
            this.defaultDeviceId = defaultDeviceId;
        }

        public long getHeartbeatIntervalSeconds() {
            return heartbeatIntervalSeconds;
        }

        public void setHeartbeatIntervalSeconds(long heartbeatIntervalSeconds) {
            this.heartbeatIntervalSeconds = heartbeatIntervalSeconds;
        }

        public long getOfflineThresholdSeconds() {
            return offlineThresholdSeconds;
        }

        public void setOfflineThresholdSeconds(long offlineThresholdSeconds) {
            this.offlineThresholdSeconds = offlineThresholdSeconds;
        }
    }

    public static class Cors {
        private List<String> allowedOrigins = List.of("https://thithiksham.github.io");

        public List<String> getAllowedOrigins() {
            return allowedOrigins;
        }

        public void setAllowedOrigins(List<String> allowedOrigins) {
            this.allowedOrigins = allowedOrigins;
        }
    }
}
