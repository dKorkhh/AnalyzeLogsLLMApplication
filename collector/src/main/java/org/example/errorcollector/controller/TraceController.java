package org.example.errorcollector.controller;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.example.errorcollector.adapter.TraceAdapter;
import org.example.errorcollector.dto.ErrorEvent;
import org.example.errorcollector.dto.TraceQueryRequest;
import org.example.errorcollector.filter.TraceErrorFilter;
import org.example.errorcollector.service.ErrorEventAuditService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/traces")
@RequiredArgsConstructor
public class TraceController {

    private final TraceAdapter traceAdapter;
    private final TraceErrorFilter traceErrorFilter;
    private final ErrorEventAuditService errorEventAuditService;

    @GetMapping("/services")
    public List<String> getServices() {
        return traceAdapter.fetchServices();
    }

    @GetMapping("/fetch-all")
    public List<ErrorEvent> getTracesFromAllServices(@Valid TraceQueryRequest request) {
        List<ErrorEvent> errorEvents = traceErrorFilter.filter(
                traceAdapter.fetchAllTraces(request.from(), request.to()));
        errorEventAuditService.saveAll(errorEvents, request.from(), request.to());
        return errorEvents;
    }

    @GetMapping("/fetch")
    public List<ErrorEvent> getTracesByService(@Valid TraceQueryRequest request) {
        List<ErrorEvent> errorEvents = traceErrorFilter.filter(
                traceAdapter.fetchTraces(request.service(), request.from(), request.to()));
        errorEventAuditService.saveAll(errorEvents, request.from(), request.to());
        return errorEvents;
    }
}
