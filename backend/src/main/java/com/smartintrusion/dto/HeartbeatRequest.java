package com.smartintrusion.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record HeartbeatRequest(
        @NotBlank(message = "deviceId is required")
        @Size(max = 64, message = "deviceId must be at most 64 characters")
        String deviceId,

        @NotBlank(message = "status is required")
        @Size(max = 32, message = "status must be at most 32 characters")
        String status,

        Boolean vibrationActive,

        Boolean ultrasonicActive,

        @Min(value = 0, message = "distanceCm must be positive")
        @Max(value = 1000, message = "distanceCm must be at most 1000")
        Integer distanceCm
) {}
