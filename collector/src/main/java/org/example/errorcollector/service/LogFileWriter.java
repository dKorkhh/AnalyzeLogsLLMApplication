package org.example.errorcollector.service;

import lombok.extern.slf4j.Slf4j;
import org.example.errorcollector.model.response.ServiceLogSummary;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
public class LogFileWriter {

    private static final String NO_ERRORS_PLACEHOLDER = "-- no problematic spans in window --";

    public List<ServiceLogSummary> writeLogFilesForAllServices(Path outputDir, Map<String, List<String>> logLinesByService) {
        createOutputDirectoryIfAbsent(outputDir);
        clearExistingLogFiles(outputDir);

        List<ServiceLogSummary> summaries = new ArrayList<>();
        for (Map.Entry<String, List<String>> entry : logLinesByService.entrySet()) {
            ServiceLogSummary summary = writeServiceLogFile(outputDir, entry.getKey(), entry.getValue());
            summaries.add(summary);
        }
        return summaries;
    }

    private void createOutputDirectoryIfAbsent(Path outputDir) {
        try {
            Files.createDirectories(outputDir);
        } catch (IOException ex) {
            throw new IllegalArgumentException("Cannot create output directory: " + outputDir, ex);
        }
    }

    private void clearExistingLogFiles(Path outputDir) {
        try (var stream = Files.list(outputDir)) {
            stream.filter(p -> p.toString().endsWith(".log"))
                    .forEach(p -> {
                        try {
                            Files.delete(p);
                        } catch (IOException ex) {
                            log.warn("Could not delete existing log file: {}", p);
                        }
                    });
        } catch (IOException ex) {
            log.warn("Could not list files in output directory for cleanup: {}", outputDir);
        }
    }

    private ServiceLogSummary writeServiceLogFile(Path outputDir, String serviceName, List<String> logLines) {
        Path filePath = outputDir.resolve(serviceName + ".log");
        List<String> linesToWrite = logLines.isEmpty() ? List.of(NO_ERRORS_PLACEHOLDER) : logLines;

        try {
            Files.write(filePath, linesToWrite, StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new UncheckedIOException("Failed to write log file for service: " + serviceName, ex);
        }

        return ServiceLogSummary.builder()
                .service(serviceName)
                .path(filePath.toAbsolutePath().toString())
                .errorSpans(logLines.size())
                .build();
    }
}
