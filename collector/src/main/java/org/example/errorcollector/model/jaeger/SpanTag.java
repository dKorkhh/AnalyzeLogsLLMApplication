package org.example.errorcollector.model.jaeger;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;

@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class SpanTag {
    private String key;
    private Object value;
}
