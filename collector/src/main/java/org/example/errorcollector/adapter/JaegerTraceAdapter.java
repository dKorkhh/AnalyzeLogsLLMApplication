package org.example.errorcollector.adapter;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.errorcollector.config.JaegerProperties;
import org.example.errorcollector.dto.ErrorEvent;
import org.example.errorcollector.exception.JaegerConnectionException;
import org.example.errorcollector.parser.JaegerTraceParser;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Component
@RequiredArgsConstructor
public class JaegerTraceAdapter implements TraceAdapter {

    private final RestClient jaegerRestClient;
    private final JaegerProperties jaegerProperties;
    private final JaegerTraceParser jaegerTraceParser;
    private final ObjectMapper objectMapper;

    @Override
    public List<String> fetchServices() {
        String rawJson;
        try {
            rawJson = jaegerRestClient.get()
                    .uri("/services")
                    .retrieve()
                    .body(String.class);
        } catch (RestClientException ex) {
            throw new JaegerConnectionException("Failed to fetch services from Jaeger", ex);
        }

        if (rawJson == null || rawJson.isBlank()) {
            return List.of();
        }

        JsonNode dataNode = objectMapper.readTree(rawJson).path("data");
        if (!dataNode.isArray()) {
            return List.of();
        }

        List<String> excluded = jaegerProperties.excludedServices();
        List<String> services = new ArrayList<>();
        for (JsonNode serviceNode : dataNode) {
            String serviceName = serviceNode.asString();
            if (!excluded.contains(serviceName)) {
                services.add(serviceName);
            }
        }
        return services;
    }

    @Override
    public List<ErrorEvent> fetchTraces(String service, Instant from, Instant to) {
        if (service == null || service.isBlank()) {
            throw new IllegalArgumentException("Service name must not be blank");
        }
        if (from == null || to == null) {
            throw new IllegalArgumentException("Time window bounds (from, to) must not be null");
        }

        long startMicros = toEpochMicros(from);
        long endMicros = toEpochMicros(to);

        String rawJson;
        try {
            rawJson = jaegerRestClient.get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/traces")
                            .queryParam("service", service)
                            .queryParam("start", startMicros)
                            .queryParam("end", endMicros)
                            .queryParam("limit", jaegerProperties.searchDepth())
                            .build())
                    .retrieve()
                    .body(String.class);
        } catch (RestClientException ex) {
            throw new JaegerConnectionException("Failed to fetch traces from Jaeger for service: " + service, ex);
        }

        log.debug("Fetched traces payload from Jaeger for service '{}'", service);
        return jaegerTraceParser.parse(rawJson);
    }

    @Override
    public List<ErrorEvent> fetchAllTraces(Instant from, Instant to) {
        List<String> services = fetchServices();
        Map<String, ErrorEvent> uniqueEvents = new LinkedHashMap<>();

        for (String service : services) {
            for (ErrorEvent event : fetchTraces(service, from, to)) {
                uniqueEvents.putIfAbsent(buildDedupKey(event), event);
            }
        }
        return List.copyOf(uniqueEvents.values());
    }

    private long toEpochMicros(Instant instant) {
        return instant.getEpochSecond() * 1_000_000L + instant.getNano() / 1_000L;
    }

    private String buildDedupKey(ErrorEvent event) {
        String spanId = event.span() != null ? event.span().spanID() : "";
        return event.traceId() + ":" + spanId;
    }
}
