package com.smartintrusion.dto;

import java.time.Instant;

public record EventResponse(
        Long id,
        String deviceId,
        String sensor,
        String event,
        String message,
        Instant eventTimestamp,
        Instant createdAt,
        String status
) {}
