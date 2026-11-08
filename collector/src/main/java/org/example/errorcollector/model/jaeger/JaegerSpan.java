package org.example.errorcollector.model.jaeger;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record JaegerSpan(String spanID, String operationName, String processID, long startTime,
                         List<SpanReference> references, List<JaegerTag> tags, List<SpanLog> logs) {
    public JaegerSpan {
        references = references == null ? List.of() : references;
        tags = tags == null ? List.of() : tags;
        logs = logs == null ? List.of() : logs;
    }
}
