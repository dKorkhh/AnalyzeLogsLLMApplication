package org.example.errorcollector.controller;

import lombok.RequiredArgsConstructor;
import org.example.errorcollector.model.response.LogExportResult;
import org.example.errorcollector.service.LogExportService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.file.Path;
import java.time.Instant;

@RestController
@RequestMapping("/api/logs")
@RequiredArgsConstructor
public class LogExportController {

    private final LogExportService logExportService;

    @GetMapping("/export")
    public ResponseEntity<LogExportResult> exportLogs(
            @RequestParam String outputDir,
            @RequestParam Instant from,
            @RequestParam Instant to
    ) {
        LogExportResult result = logExportService.exportErrorLogs(Path.of(outputDir), from, to);
        return ResponseEntity.ok(result);
    }
}
