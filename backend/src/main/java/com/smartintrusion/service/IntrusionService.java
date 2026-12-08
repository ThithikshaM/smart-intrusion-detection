package com.smartintrusion.service;

import com.smartintrusion.config.AppProperties;
import com.smartintrusion.dto.*;
import com.smartintrusion.entity.Device;
import com.smartintrusion.entity.IntrusionEvent;
import com.smartintrusion.repository.DeviceRepository;
import com.smartintrusion.repository.IntrusionEventRepository;
import jakarta.persistence.criteria.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.*;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

@Service
public class IntrusionService {

    private static final Logger LOGGER = LoggerFactory.getLogger(IntrusionService.class);

    private static final String VIBRATION_EVENT_TYPE = "VIBRATION_DETECTED";
    private static final String ULTRASONIC_EVENT_TYPE = "ULTRASONIC_DETECTED";

    private final IntrusionEventRepository eventRepository;
    private final DeviceRepository deviceRepository;
    private final AppProperties appProperties;
    private final long offlineThresholdSeconds;

    public IntrusionService(
            IntrusionEventRepository eventRepository,
            DeviceRepository deviceRepository,
            AppProperties appProperties) {
        this.eventRepository = eventRepository;
        this.deviceRepository = deviceRepository;
        this.appProperties = appProperties;
        this.offlineThresholdSeconds = resolveOfflineThreshold(appProperties);
    }

    /**
     * The threshold must stay comfortably above the heartbeat cadence or the
     * dashboard flaps between ONLINE and OFFLINE between two heartbeats.
     */
    private static long resolveOfflineThreshold(AppProperties appProperties) {
        long configured = appProperties.getDevice().getOfflineThresholdSeconds();
        long minimum = appProperties.getDevice().getHeartbeatIntervalSeconds() * 3;
        if (configured < minimum) {
            LOGGER.warn(
                    "Configured offline threshold ({}s) is below 3x the heartbeat interval; using {}s instead",
                    configured, minimum);
            return minimum;
        }
        return configured;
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
        Device device = deviceRepository.findByDeviceId(request.deviceId().trim())
                .orElseGet(() -> {
                    Device d = new Device();
                    d.setDeviceId(request.deviceId().trim());
                    return d;
                });

        device.setDeviceStatus(request.status().trim().toUpperCase());
        device.setLastHeartbeat(now);

        if (request.vibrationActive() != null) {
            device.setVibrationActive(request.vibrationActive());
        }
        if (request.ultrasonicActive() != null) {
            device.setUltrasonicActive(request.ultrasonicActive());
        }
        if (request.distanceCm() != null) {
            device.setDistanceCm(request.distanceCm());
        }
        if (request.vibrationActive() != null || request.ultrasonicActive() != null
                || request.distanceCm() != null) {
            device.setSensorUpdatedAt(now);
        }

        Device saved = deviceRepository.save(device);
        return buildDeviceStatusResponse(saved, now);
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
        PageRequest pageRequest = PageRequest.of(
                safePage,
                safeSize,
                Sort.by(Sort.Order.desc("eventTimestamp"), Sort.Order.desc("id"))
        );
        Page<IntrusionEvent> result = eventRepository.findAll(
                eventSearchSpecification(trimmedSearch, startInstant, endInstant),
                pageRequest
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
        LocalDate todayUtc = LocalDate.now(ZoneOffset.UTC);
        Instant todayStart = todayUtc.atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant tomorrowStart = todayUtc.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();

        long totalStored = eventRepository.count();
        long totalVibrations = eventRepository.countByEventType(VIBRATION_EVENT_TYPE);
        long totalUltrasonic = eventRepository.countByEventType(ULTRASONIC_EVENT_TYPE);
        long todaysAlerts = eventRepository.countByEventTimestampGreaterThanEqualAndEventTimestampLessThan(
                todayStart, tomorrowStart);

        Instant lastVibration = latestEventTime(VIBRATION_EVENT_TYPE);
        Instant lastUltrasonic = latestEventTime(ULTRASONIC_EVENT_TYPE);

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
                deviceStatus.deviceId(),
                totalUltrasonic,
                lastUltrasonic,
                deviceStatus.vibrationActive(),
                deviceStatus.ultrasonicActive(),
                deviceStatus.distanceCm()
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
            Instant latestAny = latestEventTime(null);
            return new DeviceStatusResponse(
                    targetId,
                    "OFFLINE",
                    false,
                    null,
                    latestEventTime(VIBRATION_EVENT_TYPE),
                    latestAny,
                    appProperties.getDevice().getHeartbeatIntervalSeconds(),
                    offlineThresholdSeconds,
                    false,
                    false,
                    null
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
        long thresholdSeconds = offlineThresholdSeconds;
        Instant lastHb = device.getLastHeartbeat();
        boolean online = lastHb != null &&
                Duration.between(lastHb, now).getSeconds() <= thresholdSeconds;

        Instant lastVibration = latestEventTime(VIBRATION_EVENT_TYPE);
        Instant lastAnyEvent = latestEventTime(null);

        Instant lastCommunication = lastHb;
        if (lastAnyEvent != null && (lastCommunication == null || lastAnyEvent.isAfter(lastCommunication))) {
            lastCommunication = lastAnyEvent;
        }

        boolean vibrationActive = online && Boolean.TRUE.equals(device.getVibrationActive());
        boolean ultrasonicActive = online && Boolean.TRUE.equals(device.getUltrasonicActive());

        return new DeviceStatusResponse(
                device.getDeviceId(),
                online ? "ONLINE" : "OFFLINE",
                online,
                lastHb,
                lastVibration,
                lastCommunication,
                appProperties.getDevice().getHeartbeatIntervalSeconds(),
                thresholdSeconds,
                vibrationActive,
                ultrasonicActive,
                device.getDistanceCm()
        );
    }

    private Instant latestEventTime(String eventType) {
        Optional<IntrusionEvent> latest = (eventType == null)
                ? eventRepository.findTopByOrderByEventTimestampDescIdDesc()
                : eventRepository.findTopByEventTypeOrderByEventTimestampDescIdDesc(eventType);
        return latest.map(IntrusionEvent::getEventTimestamp).orElse(null);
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

    private Specification<IntrusionEvent> eventSearchSpecification(
            String search,
            Instant start,
            Instant end) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();

            if (search != null && !search.isEmpty()) {
                String pattern = "%" + search.toLowerCase(Locale.ROOT) + "%";
                predicates.add(cb.or(
                        cb.like(cb.lower(root.get("deviceId")), pattern),
                        cb.like(cb.lower(root.get("sensorName")), pattern),
                        cb.like(cb.lower(root.get("eventType")), pattern),
                        cb.like(cb.lower(root.get("message")), pattern)
                ));
            }
            if (start != null) {
                predicates.add(cb.greaterThanOrEqualTo(
                        root.<Instant>get("eventTimestamp"), start));
            }
            if (end != null) {
                predicates.add(cb.lessThan(
                        root.<Instant>get("eventTimestamp"), end));
            }

            return cb.and(predicates.toArray(Predicate[]::new));
        };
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
