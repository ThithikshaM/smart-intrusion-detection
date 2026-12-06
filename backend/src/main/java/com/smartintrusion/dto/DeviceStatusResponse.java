package com.smartintrusion.dto;

import java.time.Instant;

public record DeviceStatusResponse(
        String deviceId,
        String status,
        boolean online,
        Instant lastHeartbeat,
        Instant lastVibration,
        Instant lastCommunication,
        long heartbeatIntervalSeconds,
        long offlineThresholdSeconds
) {}
