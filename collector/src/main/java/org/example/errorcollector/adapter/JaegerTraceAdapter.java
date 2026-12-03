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
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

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
                    .uri("/v3/services")
                    .retrieve()
                    .body(String.class);
        } catch (RestClientException ex) {
            throw new JaegerConnectionException("Failed to fetch services from Jaeger", ex);
        }

        if (rawJson == null || rawJson.isBlank()) {
            return List.of();
        }

        JsonNode rootNode = objectMapper.readTree(rawJson);
        JsonNode servicesNode = rootNode.isArray() ? rootNode : rootNode.path("services");
        if (!servicesNode.isArray()) {
            return List.of();
        }

        List<String> excluded = jaegerProperties.excludedServices() != null
                ? jaegerProperties.excludedServices()
                : List.of();
        List<String> services = new ArrayList<>();
        for (JsonNode serviceNode : servicesNode) {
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

        Set<String> traceIds = fetchTraceIds(service, from, to);
        return fetchTracesByIds(traceIds);
    }

    @Override
    public List<ErrorEvent> fetchAllTraces(Instant from, Instant to) {
        if (from == null || to == null) {
            throw new IllegalArgumentException("Time window bounds (from, to) must not be null");
        }

        List<String> services = fetchServices();
        Set<String> uniqueTraceIds = new LinkedHashSet<>();

        for (String service : services) {
            uniqueTraceIds.addAll(fetchTraceIds(service, from, to));
        }

        return fetchTracesByIds(uniqueTraceIds);
    }

    private Set<String> fetchTraceIds(String service, Instant from, Instant to) {
        String rawJson;
        try {
            rawJson = jaegerRestClient.get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/v3/trace-summaries")
                            .queryParam("query.serviceName", "{service}")
                            .queryParam("query.startTimeMin", "{startTimeMin}")
                            .queryParam("query.startTimeMax", "{startTimeMax}")
                            .queryParam("query.searchDepth", "{searchDepth}")
                            .build(service, from.toString(), to.toString(), jaegerProperties.searchDepth()))
                    .retrieve()
                    .body(String.class);
        } catch (RestClientException ex) {
            throw new JaegerConnectionException(
                    "Failed to fetch trace summaries from Jaeger for service: " + service, ex);
        }

        if (rawJson == null || rawJson.isBlank()) {
            return Set.of();
        }

        JsonNode summariesNode = objectMapper.readTree(rawJson).path("summaries");
        if (!summariesNode.isArray()) {
            return Set.of();
        }

        Set<String> traceIds = new LinkedHashSet<>();
        for (JsonNode summaryNode : summariesNode) {
            JsonNode traceIdNode = summaryNode.path("traceId");
            if (!traceIdNode.isMissingNode() && !traceIdNode.isNull()) {
                String traceId = traceIdNode.asString();
                if (!traceId.isBlank()) {
                    traceIds.add(traceId);
                }
            }
        }

        log.debug("Fetched {} trace summaries from Jaeger for service '{}'", traceIds.size(), service);
        return traceIds;
    }

    private List<ErrorEvent> fetchTracesByIds(Collection<String> traceIds) {
        Map<String, ErrorEvent> uniqueEvents = new LinkedHashMap<>();
        for (String traceId : traceIds) {
            for (ErrorEvent event : fetchTraceById(traceId)) {
                uniqueEvents.putIfAbsent(buildDedupKey(event), event);
            }
        }
        return List.copyOf(uniqueEvents.values());
    }

    private List<ErrorEvent> fetchTraceById(String traceId) {
        String rawJson;
        try {
            rawJson = jaegerRestClient.get()
                    .uri("/traces/{traceId}", traceId)
                    .retrieve()
                    .body(String.class);
        } catch (RestClientException ex) {
            throw new JaegerConnectionException("Failed to fetch trace from Jaeger for traceId: " + traceId, ex);
        }

        log.debug("Fetched trace payload from Jaeger for traceId '{}'", traceId);
        return jaegerTraceParser.parse(rawJson);
    }

    private String buildDedupKey(ErrorEvent event) {
        String spanId = event.span() != null ? event.span().spanID() : "";
        return event.traceId() + ":" + spanId;
    }
}
