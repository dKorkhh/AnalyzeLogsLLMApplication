package org.example.errorcollector.filter;

import org.example.errorcollector.dto.ErrorEvent;

import java.util.List;

public record TraceIncident(
        String traceId,
        ErrorEvent rootCause,
        List<ErrorEvent> cascade
) {
}
