package org.example.errorcollector.dto;

import java.util.List;

public record ErrorEvent(String traceId, Span span, List<Process> processes) {
    private record Span(String spanID, String operationName, String processID,
                        long startTime, long duration,
                        List<SpanReference> references, List<JaegerTag> tags, List<SpanLog> logs) {
        private record SpanReference(String refType, String traceID, String spanID){}
        private record SpanLog(long timestamp, List<JaegerTag> fields){}
    }

    private record Process(String serviceName, List<JaegerTag> tags){}

    private record JaegerTag(String key, String type, Object value){}
}
