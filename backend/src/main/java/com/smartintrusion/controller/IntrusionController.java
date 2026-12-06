package com.smartintrusion.controller;

import com.smartintrusion.dto.*;
import com.smartintrusion.service.IntrusionService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class IntrusionController {

    private final IntrusionService intrusionService;

    public IntrusionController(IntrusionService intrusionService) {
        this.intrusionService = intrusionService;
    }

    @PostMapping("/events")
    public ResponseEntity<EventResponse> createEvent(@Valid @RequestBody EventRequest request) {
        EventResponse created = intrusionService.recordEvent(request);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @PostMapping("/heartbeat")
    public ResponseEntity<DeviceStatusResponse> recordHeartbeat(@Valid @RequestBody HeartbeatRequest request) {
        DeviceStatusResponse status = intrusionService.recordHeartbeat(request);
        return ResponseEntity.ok(status);
    }

    @GetMapping("/events")
    public ResponseEntity<PagedEventsResponse> getEvents(
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String startDate,
            @RequestParam(required = false) String endDate,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "15") int size) {
        return ResponseEntity.ok(intrusionService.getEvents(search, startDate, endDate, page, size));
    }

    @GetMapping("/events/latest")
    public ResponseEntity<EventResponse> getLatestEvent() {
        return intrusionService.getLatestEvent()
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    @GetMapping("/dashboard/stats")
    public ResponseEntity<DashboardStatsResponse> getDashboardStats() {
        return ResponseEntity.ok(intrusionService.getDashboardStats());
    }

    @GetMapping("/device/status")
    public ResponseEntity<DeviceStatusResponse> getDeviceStatus(
            @RequestParam(required = false) String deviceId) {
        return ResponseEntity.ok(intrusionService.getDeviceStatus(deviceId));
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
