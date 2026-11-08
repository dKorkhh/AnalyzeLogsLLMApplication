package org.example.errorcollector.model.jaeger;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;

import java.util.List;

@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class Span {
    private String spanID;
    private String operationName;
    private String processID;
    private long startTime;
    private List<SpanTag> tags;
    private List<SpanLog> logs;
    private List<SpanReference> references;
}
