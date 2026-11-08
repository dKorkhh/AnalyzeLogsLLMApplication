package org.example.errorcollector.model.jaeger;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;

import java.util.List;
import java.util.Map;

@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class JaegerTraceResponse {
    private List<Trace> data;

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Trace {
        private String traceID;
        private List<Span> spans;
        private Map<String, Process> processes;
    }
}
