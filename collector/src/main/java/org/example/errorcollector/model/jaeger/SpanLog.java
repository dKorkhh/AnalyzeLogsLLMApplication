package org.example.errorcollector.model.jaeger;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;

import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record SpanLog(List<JaegerTag> fields) {
    public SpanLog { fields = fields == null ? List.of() : fields; }
}
