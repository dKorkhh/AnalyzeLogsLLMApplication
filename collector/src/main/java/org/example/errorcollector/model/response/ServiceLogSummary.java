package org.example.errorcollector.model.response;

import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class ServiceLogSummary {
    private String service;
    private String path;
    private int errorSpans;
}
