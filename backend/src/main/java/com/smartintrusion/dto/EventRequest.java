package com.smartintrusion.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;

public record EventRequest(
        @NotBlank(message = "deviceId is required")
        @Size(max = 64, message = "deviceId must be at most 64 characters")
        String deviceId,

        @NotBlank(message = "sensor is required")
        @Size(max = 64, message = "sensor must be at most 64 characters")
        String sensor,

        @NotBlank(message = "event is required")
        @Size(max = 64, message = "event must be at most 64 characters")
        String event,

        @NotBlank(message = "message is required")
        @Size(max = 500, message = "message must be at most 500 characters")
        String message,

        Instant eventTimestamp
) {}
