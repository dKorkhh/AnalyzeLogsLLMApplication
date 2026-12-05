package org.example.errorcollector.adapter;

import lombok.RequiredArgsConstructor;
import org.example.errorcollector.config.JaegerProperties;
import org.example.errorcollector.exception.JaegerConnectionException;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.time.Instant;

@Component
@RequiredArgsConstructor
class JaegerTraceClient {
    private final RestClient jaegerRestClient;
    private final JaegerProperties jaegerProperties;

    String getServices() {
        try {
            return jaegerRestClient.get()
                    .uri("/v3/services")
                    .retrieve()
                    .body(String.class);
        } catch (RestClientException ex) {
            throw new JaegerConnectionException("Failed to fetch services from Jaeger", ex);
        }
    }

    String getTraceIds(String service, Instant from, Instant to) {
        try {
            return jaegerRestClient.get()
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
            throw new JaegerConnectionException("Failed to fetch trace summaries from Jaeger for service: " + service, ex);
        }
    }

    String getTraceById(String traceId) {
        try {
            return jaegerRestClient.get()
                    .uri("/traces/{traceId}", traceId)
                    .retrieve()
                    .body(String.class);
        } catch (RestClientException ex) {
            throw new JaegerConnectionException("Failed to fetch trace from Jaeger for traceId: " + traceId, ex);
        }
    }
}
