package org.example.errorcollector.model.jaeger;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;

@JsonIgnoreProperties(ignoreUnknown = true)
public record SpanReference(String refType, String spanID) {}
