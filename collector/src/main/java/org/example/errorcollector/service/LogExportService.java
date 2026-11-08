package org.example.errorcollector.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.errorcollector.exception.NoTracesFoundException;
import org.example.errorcollector.model.jaeger.*;
import org.example.errorcollector.model.response.LogExportResult;
import org.example.errorcollector.model.response.ServiceLogSummary;
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.time.Instant;
import java.util.*;

@Slf4j
@Service
@RequiredArgsConstructor
public class LogExportService {

    private final JaegerApiClient jaegerApiClient;
    private final TraceFilterService traceFilterService;
    private final LogFileWriter logFileWriter;

    public LogExportResult exportErrorLogs(Path outputDir, Instant from, Instant to) {
        validateTimeRange(from, to);

        List<String> services = jaegerApiClient.fetchAllNonExcludedServices();
        log.info("Services found: {}", services);

        Set<String> traceIds = jaegerApiClient.fetchAllUniqueTraceIds(services, from, to);
        log.info("Unique trace ids collected: {}", traceIds.size());
        if (traceIds.isEmpty()) {
            throw new NoTracesFoundException("No traces found in the specified time range");
        }

        Map<String, List<String>> linesByService = new TreeMap<>();
        services.forEach(s -> linesByService.put(s, new ArrayList<>()));

        int processed = 0, failed = 0;
        for (String traceId : traceIds) {
            Optional<TraceData> trace = jaegerApiClient.fetchTrace(traceId);
            if (trace.isEmpty()) { failed++; continue; }

            mergeLogLines(linesByService,
                    traceFilterService.extractErrorLogLinesByService(trace.get(), from));

            if (++processed % 25 == 0) {
                log.info("Processed traces {}/{}", processed, traceIds.size());
            }
        }

        if (failed > 0) {
            log.warn("{} of {} traces could not be fetched, export is incomplete", failed, traceIds.size());
        }
        if (processed == 0) {
            throw new IllegalStateException("None of " + traceIds.size() + " traces could be fetched");
        }

        List<ServiceLogSummary> summaries = logFileWriter.writeLogFilesForAllServices(outputDir, linesByService);

        return LogExportResult.builder()
                .outputDir(outputDir.toAbsolutePath().toString())
                .from(from)
                .to(to)
                .tracesFound(traceIds.size())
                .files(summaries)
                .build();
    }

    private void mergeLogLines(Map<String, List<String>> target, Map<String, List<String>> source) {
        source.forEach((service, lines) -> {
            List<String> bucket = target.get(service);
            if (bucket != null) bucket.addAll(lines);
        });
    }

    private void validateTimeRange(Instant from, Instant to) {
        if (!from.isBefore(to)) {
            throw new IllegalArgumentException("'from' must be strictly before 'to'");
        }
    }
}
