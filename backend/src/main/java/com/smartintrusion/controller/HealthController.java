package com.smartintrusion.controller;

import com.smartintrusion.service.IntrusionService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.Map;

@RestController
public class HealthController {

    private final IntrusionService intrusionService;

    public HealthController(IntrusionService intrusionService) {
        this.intrusionService = intrusionService;
    }

    @GetMapping("/health")
    public ResponseEntity<Map<String, Object>> health() {
        boolean dbUp = intrusionService.isDatabaseHealthy();
        return ResponseEntity.ok(Map.of(
                "status", "UP",
                "database", dbUp ? "UP" : "DOWN",
                "service", "smart-intrusion-backend",
                "timestamp", Instant.now().toString()
        ));
    }
}
