package com.smartintrusion.service;

import com.smartintrusion.config.AppProperties;
import com.smartintrusion.dto.*;
import com.smartintrusion.entity.Device;
import com.smartintrusion.entity.IntrusionEvent;
import com.smartintrusion.repository.DeviceRepository;
import com.smartintrusion.repository.IntrusionEventRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.*;
import java.time.format.DateTimeParseException;
import java.util.Optional;

@Service
public class IntrusionService {

    private static final String VIBRATION_EVENT_TYPE = "VIBRATION_DETECTED";

    private final IntrusionEventRepository eventRepository;
    private final DeviceRepository deviceRepository;
    private final AppProperties appProperties;

    public IntrusionService(
            IntrusionEventRepository eventRepository,
            DeviceRepository deviceRepository,
            AppProperties appProperties) {
        this.eventRepository = eventRepository;
        this.deviceRepository = deviceRepository;
        this.appProperties = appProperties;
    }

    @Transactional
    public EventResponse recordEvent(EventRequest request) {
        Instant now = Instant.now();
        Instant eventTime = request.eventTimestamp() != null ? request.eventTimestamp() : now;

        IntrusionEvent entity = new IntrusionEvent();
        entity.setDeviceId(request.deviceId().trim());
        entity.setSensorName(request.sensor().trim());
        entity.setEventType(request.event().trim().toUpperCase());
        entity.setMessage(request.message().trim());
        entity.setEventTimestamp(eventTime);
        entity.setCreatedAt(now);

        IntrusionEvent saved = eventRepository.save(entity);
        upsertDeviceHeartbeat(entity.getDeviceId(), "ONLINE", now);

        return toEventResponse(saved);
    }

    @Transactional
    public DeviceStatusResponse recordHeartbeat(HeartbeatRequest request) {
        Instant now = Instant.now();
        String deviceId = request.deviceId().trim();
        String status = request.status().trim().toUpperCase();
        Device device = upsertDeviceHeartbeat(deviceId, status, now);
        return buildDeviceStatusResponse(device, now);
    }

    @Transactional(readOnly = true)
    public PagedEventsResponse getEvents(
            String search,
            String startDate,
            String endDate,
            int page,
            int size) {
        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), 100);

        Instant startInstant = parseDateStart(startDate);
        Instant endInstant = parseDateEndExclusive(endDate);

        if (startInstant != null && endInstant != null && !startInstant.isBefore(endInstant)) {
            throw new IllegalArgumentException("startDate must be on or before endDate");
        }

        String trimmedSearch = search != null ? search.trim() : null;
        Page<IntrusionEvent> result = eventRepository.searchEvents(
                trimmedSearch,
                startInstant,
                endInstant,
                PageRequest.of(safePage, safeSize)
        );

        return new PagedEventsResponse(
                result.getContent().stream().map(this::toEventResponse).toList(),
                result.getNumber(),
                result.getSize(),
                result.getTotalElements(),
                result.getTotalPages(),
                result.hasNext(),
                result.hasPrevious()
        );
    }

    @Transactional(readOnly = true)
    public Optional<EventResponse> getLatestEvent() {
        return eventRepository.findTopByOrderByEventTimestampDescIdDesc()
                .map(this::toEventResponse);
    }

    @Transactional(readOnly = true)
    public DashboardStatsResponse getDashboardStats() {
        Instant now = Instant.now();
        LocalDate todayUtc = LocalDate.now(ZoneOffset.UTC);
        Instant todayStart = todayUtc.atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant tomorrowStart = todayUtc.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();

        long totalStored = eventRepository.count();
        long totalVibrations = eventRepository.countByEventType(VIBRATION_EVENT_TYPE);
        long todaysAlerts = eventRepository.countByEventTimestampGreaterThanEqualAndEventTimestampLessThan(
                todayStart, tomorrowStart);

        Optional<IntrusionEvent> latestOpt = eventRepository.findTopByOrderByEventTimestampDescIdDesc();
        Instant lastVibration = latestOpt.map(IntrusionEvent::getEventTimestamp).orElse(null);

        DeviceStatusResponse deviceStatus = getDeviceStatus(appProperties.getDevice().getDefaultDeviceId());

        return new DashboardStatsResponse(
                totalVibrations,
                todaysAlerts,
                deviceStatus.status(),
                deviceStatus.online(),
                lastVibration,
                totalStored,
                deviceStatus.lastHeartbeat(),
                deviceStatus.lastCommunication(),
                deviceStatus.deviceId()
        );
    }

    @Transactional(readOnly = true)
    public DeviceStatusResponse getDeviceStatus(String deviceId) {
        String targetId = (deviceId == null || deviceId.isBlank())
                ? appProperties.getDevice().getDefaultDeviceId()
                : deviceId.trim();

        Instant now = Instant.now();
        Optional<Device> deviceOpt = deviceRepository.findByDeviceId(targetId);

        if (deviceOpt.isEmpty()) {
            Instant lastVib = eventRepository.findTopByOrderByEventTimestampDescIdDesc()
                    .map(IntrusionEvent::getEventTimestamp)
                    .orElse(null);
            return new DeviceStatusResponse(
                    targetId,
                    "OFFLINE",
                    false,
                    null,
                    lastVib,
                    lastVib,
                    appProperties.getDevice().getHeartbeatIntervalSeconds(),
                    appProperties.getDevice().getOfflineThresholdSeconds()
            );
        }

        return buildDeviceStatusResponse(deviceOpt.get(), now);
    }

    @Transactional(readOnly = true)
    public boolean isDatabaseHealthy() {
        deviceRepository.count();
        return true;
    }

    private Device upsertDeviceHeartbeat(String deviceId, String status, Instant timestamp) {
        Device device = deviceRepository.findByDeviceId(deviceId).orElseGet(() -> {
            Device d = new Device();
            d.setDeviceId(deviceId);
            return d;
        });
        device.setDeviceStatus(status);
        device.setLastHeartbeat(timestamp);
        return deviceRepository.save(device);
    }

    private DeviceStatusResponse buildDeviceStatusResponse(Device device, Instant now) {
        long thresholdSeconds = appProperties.getDevice().getOfflineThresholdSeconds();
        Instant lastHb = device.getLastHeartbeat();
        boolean online = lastHb != null &&
                Duration.between(lastHb, now).getSeconds() <= thresholdSeconds;

        Instant lastVibration = eventRepository.findTopByOrderByEventTimestampDescIdDesc()
                .map(IntrusionEvent::getEventTimestamp)
                .orElse(null);

        Instant lastCommunication = lastHb;
        if (lastVibration != null && (lastCommunication == null || lastVibration.isAfter(lastCommunication))) {
            lastCommunication = lastVibration;
        }

        return new DeviceStatusResponse(
                device.getDeviceId(),
                online ? "ONLINE" : "OFFLINE",
                online,
                lastHb,
                lastVibration,
                lastCommunication,
                appProperties.getDevice().getHeartbeatIntervalSeconds(),
                thresholdSeconds
        );
    }

    private EventResponse toEventResponse(IntrusionEvent e) {
        return new EventResponse(
                e.getId(),
                e.getDeviceId(),
                e.getSensorName(),
                e.getEventType(),
                e.getMessage(),
                e.getEventTimestamp(),
                e.getCreatedAt(),
                "RECORDED"
        );
    }

    private Instant parseDateStart(String dateStr) {
        if (dateStr == null || dateStr.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(dateStr.trim()).atStartOfDay(ZoneOffset.UTC).toInstant();
        } catch (DateTimeParseException ex) {
            throw new IllegalArgumentException("Invalid startDate format. Expected YYYY-MM-DD");
        }
    }

    private Instant parseDateEndExclusive(String dateStr) {
        if (dateStr == null || dateStr.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(dateStr.trim()).plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();
        } catch (DateTimeParseException ex) {
            throw new IllegalArgumentException("Invalid endDate format. Expected YYYY-MM-DD");
        }
    }
}
