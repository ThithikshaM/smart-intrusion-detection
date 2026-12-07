package com.smartintrusion.repository;

import com.smartintrusion.entity.IntrusionEvent;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;

public interface IntrusionEventRepository extends JpaRepository<IntrusionEvent, Long> {

    Optional<IntrusionEvent> findTopByOrderByEventTimestampDescIdDesc();

    Optional<IntrusionEvent> findTopByEventTypeOrderByEventTimestampDescIdDesc(String eventType);

    long countByEventType(String eventType);

    long countByEventTimestampGreaterThanEqualAndEventTimestampLessThan(Instant start, Instant end);

    @Query("""
        SELECT e FROM IntrusionEvent e
        WHERE (:search IS NULL OR :search = ''
               OR LOWER(e.deviceId) LIKE LOWER(CONCAT('%', :search, '%'))
               OR LOWER(e.sensorName) LIKE LOWER(CONCAT('%', :search, '%'))
               OR LOWER(e.eventType) LIKE LOWER(CONCAT('%', :search, '%'))
               OR LOWER(e.message) LIKE LOWER(CONCAT('%', :search, '%')))
          AND (:start IS NULL OR e.eventTimestamp >= :start)
          AND (:end IS NULL OR e.eventTimestamp < :end)
        ORDER BY e.eventTimestamp DESC, e.id DESC
        """)
    Page<IntrusionEvent> searchEvents(
            @Param("search") String search,
            @Param("start") Instant start,
            @Param("end") Instant end,
            Pageable pageable);
}
