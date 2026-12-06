package com.smartintrusion.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record HeartbeatRequest(
        @NotBlank(message = "deviceId is required")
        @Size(max = 64, message = "deviceId must be at most 64 characters")
        String deviceId,

        @NotBlank(message = "status is required")
        @Size(max = 32, message = "status must be at most 32 characters")
        String status
) {}
