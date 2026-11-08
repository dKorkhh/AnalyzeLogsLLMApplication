package org.example.errorcollector.model.response;

import lombok.Builder;
import lombok.Data;

import java.time.Instant;
import java.util.List;

@Data
@Builder
public class LogExportResult {
    private String outputDir;
    private Instant from;
    private Instant to;
    private int tracesFound;
    private List<ServiceLogSummary> files;
}
