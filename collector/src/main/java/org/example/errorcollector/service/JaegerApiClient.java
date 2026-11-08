package org.example.errorcollector.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.errorcollector.config.JaegerProperties;
import org.example.errorcollector.exception.JaegerUnavailableException;
import org.example.errorcollector.model.jaeger.JaegerServicesResponse;
import org.example.errorcollector.model.jaeger.TraceData;
import org.example.errorcollector.model.jaeger.TraceEnvelope;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Slf4j
@Service
@RequiredArgsConstructor
public class JaegerApiClient {

    private static final Pattern TRACE_ID =
            Pattern.compile("\"trace_?[iI][dD]\"\\s*:\\s*\"([0-9a-fA-F]{16,32})\"");

    private final RestClient jaegerRestClient;
    private final JaegerProperties jaegerProperties;

    public List<String> fetchAllNonExcludedServices() {
        JaegerServicesResponse response;
        try {
            response = jaegerRestClient.get().uri("/v3/services")
                    .retrieve().body(JaegerServicesResponse.class);
        } catch (RestClientException ex) {
            throw new JaegerUnavailableException("Failed to fetch services from Jaeger", ex);
        }
        if (response == null || response.getServices() == null || response.getServices().isEmpty()) {
            throw new IllegalStateException("Jaeger returned no services: check response format");
        }
        return response.getServices().stream()
                .filter(s -> !jaegerProperties.getExcludedServices().contains(s))
                .toList();
    }

    public Set<String> fetchTraceIds(String service, Instant from, Instant to) {
        try {
            String raw = jaegerRestClient.get()
                    .uri(b -> b.path("/v3/trace-summaries")
                            .queryParam("query.serviceName", service)
                            .queryParam("query.startTimeMin", from.truncatedTo(ChronoUnit.MILLIS).toString())
                            .queryParam("query.startTimeMax", to.truncatedTo(ChronoUnit.MILLIS).toString())
                            .queryParam("query.searchDepth", jaegerProperties.getSearchDepth())
                            .build())
                    .retrieve().body(String.class);

            Set<String> ids = new LinkedHashSet<>();
            if (raw != null) {
                Matcher m = TRACE_ID.matcher(raw);
                while (m.find()) ids.add(m.group(1));
            }
            return ids;
        } catch (RestClientException ex) {
            log.warn("Failed to fetch trace ids for '{}': {}", service, ex.getMessage());
            return Set.of();
        }
    }

    public Set<String> fetchAllUniqueTraceIds(List<String> services, Instant from, Instant to) {
        Set<String> all = new LinkedHashSet<>();
        services.forEach(s -> all.addAll(fetchTraceIds(s, from, to)));
        return all;
    }

    public Optional<TraceData> fetchTrace(String traceId) {
        try {
            TraceEnvelope env = jaegerRestClient.get().uri("/traces/{id}", traceId)
                    .retrieve().body(TraceEnvelope.class);
            return env == null || env.data() == null || env.data().isEmpty()
                    ? Optional.empty() : Optional.of(env.data().get(0));
        } catch (RestClientException ex) {
            log.warn("Failed to fetch trace {}: {}", traceId, ex.getMessage());
            return Optional.empty();
        }
    }
}
