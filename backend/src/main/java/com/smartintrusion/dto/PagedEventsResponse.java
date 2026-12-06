package com.smartintrusion.dto;

import java.util.List;

public record PagedEventsResponse(
        List<EventResponse> content,
        int page,
        int size,
        long totalElements,
        int totalPages,
        boolean hasNext,
        boolean hasPrevious
) {}
