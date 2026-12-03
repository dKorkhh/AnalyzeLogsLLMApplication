package org.example.errorcollector.controller;

import lombok.RequiredArgsConstructor;
import org.example.errorcollector.adapter.TraceAdapter;
import org.example.errorcollector.dto.ErrorEvent;
import org.example.errorcollector.exception.JaegerConnectionException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

@RestController
@RequestMapping("/api/traces")
@RequiredArgsConstructor
public class TraceController {

    private static final long DEFAULT_LOOKBACK_HOURS = 1L;

    private final TraceAdapter traceAdapter;

    @GetMapping("/services")
    public List<String> getServices() {
        return traceAdapter.fetchServices();
    }

    @GetMapping
    public List<ErrorEvent> getTraces(
            @RequestParam(required = false) String service,
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to
    ) {
        Instant effectiveTo = to != null ? to : Instant.now();
        Instant effectiveFrom = from != null ? from : effectiveTo.minus(DEFAULT_LOOKBACK_HOURS, ChronoUnit.HOURS);

        if (effectiveFrom.isAfter(effectiveTo)) {
            throw new IllegalArgumentException("'from' must not be after 'to'");
        }

        if (service != null && !service.isBlank()) {
            return traceAdapter.fetchTraces(service, effectiveFrom, effectiveTo);
        }
        return traceAdapter.fetchAllTraces(effectiveFrom, effectiveTo);
    }

    @ExceptionHandler(JaegerConnectionException.class)
    public ProblemDetail handleJaegerConnectionException(JaegerConnectionException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, ex.getMessage());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ProblemDetail handleIllegalArgumentException(IllegalArgumentException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.getMessage());
    }
}
