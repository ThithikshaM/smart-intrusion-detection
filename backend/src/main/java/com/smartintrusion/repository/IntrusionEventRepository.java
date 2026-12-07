package com.smartintrusion.repository;

import com.smartintrusion.entity.IntrusionEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.time.Instant;
import java.util.Optional;

public interface IntrusionEventRepository
        extends JpaRepository<IntrusionEvent, Long>, JpaSpecificationExecutor<IntrusionEvent> {

    Optional<IntrusionEvent> findTopByOrderByEventTimestampDescIdDesc();

    Optional<IntrusionEvent> findTopByEventTypeOrderByEventTimestampDescIdDesc(String eventType);

    long countByEventType(String eventType);

    long countByEventTimestampGreaterThanEqualAndEventTimestampLessThan(Instant start, Instant end);
}
