package org.example.errorcollector.model.jaeger;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;
import java.util.Map;

@JsonIgnoreProperties(ignoreUnknown = true)
public record TraceData(String traceID, List<JaegerSpan> spans, Map<String, JaegerProcess> processes) {
    public TraceData {
        spans = spans == null ? List.of() : spans;
        processes = processes == null ? Map.of() : processes;
    }
}
