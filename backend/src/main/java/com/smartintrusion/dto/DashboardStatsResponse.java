package com.smartintrusion.dto;

import java.time.Instant;

public record DashboardStatsResponse(
        long totalVibrationAlerts,
        long todaysAlerts,
        String deviceStatus,
        boolean deviceOnline,
        Instant lastDetectedVibration,
        long totalStoredEvents,
        Instant lastHeartbeat,
        Instant lastCommunication,
        String deviceId,
        long totalUltrasonicAlerts,
        Instant lastDetectedUltrasonic,
        boolean vibrationActive,
        boolean ultrasonicActive,
        Integer distanceCm
) {}
