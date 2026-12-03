package org.example.errorcollector.dto;

import java.util.List;

public record ErrorEvent(String traceId, Span span, List<Process> processes) {
    public record Span(String spanID, String operationName, String processID,
                       long startTime, long duration,
                       List<SpanReference> references, List<JaegerTag> tags, List<SpanLog> logs) {
        public record SpanReference(String refType, String traceID, String spanID){}
        public record SpanLog(long timestamp, List<JaegerTag> fields){}
    }

    public record Process(String serviceName, List<JaegerTag> tags){}

    public record JaegerTag(String key, String type, Object value){}
}
