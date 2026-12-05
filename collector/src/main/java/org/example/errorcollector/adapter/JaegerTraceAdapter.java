package org.example.errorcollector.adapter;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.errorcollector.config.JaegerProperties;
import org.example.errorcollector.dto.ErrorEvent;
import org.example.errorcollector.exception.FetchJaegerException;
import org.example.errorcollector.parser.JaegerTraceParser;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

@Slf4j
@Component
@RequiredArgsConstructor
public class JaegerTraceAdapter implements TraceAdapter {

    private final JaegerTraceClient jaegerTraceClient;
    private final JaegerProperties jaegerProperties;
    private final JaegerTraceParser jaegerTraceParser;
    private final ObjectMapper objectMapper;

    @Override
    public List<String> fetchServices() {
        String rawJson = jaegerTraceClient.getServices();

        try {
            return objectMapper.readTree(rawJson).path("services")
                    .valueStream()
                    .map(JsonNode::asString)
                    .filter(serviceName -> !jaegerProperties.excludedServices().contains(serviceName))
                    .toList();
        } catch (RuntimeException exception) {
            throw new FetchJaegerException(String.format("Error to fetch jaeger Json: %s", rawJson), exception);
        }
    }

    @Override
    public List<ErrorEvent> fetchTraces(String service, Instant from, Instant to) {
        Set<String> traceIds = fetchTraceIds(service, from, to);
        return fetchTracesByIds(traceIds);
    }

    @Override
    public List<ErrorEvent> fetchAllTraces(Instant from, Instant to) {
        List<String> services = fetchServices();
        Set<String> uniqueTraceIds = new LinkedHashSet<>();

        for (String service : services) {
            uniqueTraceIds.addAll(fetchTraceIds(service, from, to));
        }

        return fetchTracesByIds(uniqueTraceIds);
    }

    private Set<String> fetchTraceIds(String service, Instant from, Instant to) {
        String rawJson = jaegerTraceClient.getTraceIds(service, from, to);

        try {
            Set<String> traceIds = objectMapper.readTree(rawJson).path("summaries")
                    .valueStream()
                    .map(summaryNode -> summaryNode.path("traceId"))
                    .filter(traceIdNode -> !traceIdNode.isMissingNode() && !traceIdNode.isNull())
                    .map(JsonNode::asString)
                    .filter(traceId -> !traceId.isBlank())
                    .collect(Collectors.toSet());

            log.debug("Fetched {} trace summaries from Jaeger for service '{}'", traceIds.size(), service);
            return traceIds;
        } catch (RuntimeException exception) {
            throw new FetchJaegerException(String.format("Error to fetch jaeger Json: %s", rawJson), exception);
        }
    }

    private List<ErrorEvent> fetchTracesByIds(Collection<String> traceIds) {
        return traceIds.stream()
                .flatMap(traceId -> fetchTraceById(traceId).stream())
                .collect(Collectors.toMap(this::buildDedupKey, Function.identity(),
                        (first, second) -> first, LinkedHashMap::new))
                .values()
                .stream()
                .toList();
    }

    private List<ErrorEvent> fetchTraceById(String traceId) {
        String rawJson = jaegerTraceClient.getTraceById(traceId);

        log.debug("Fetched trace payload from Jaeger for traceId '{}'", traceId);
        return jaegerTraceParser.parse(rawJson);
    }

    private String buildDedupKey(ErrorEvent event) {
        String spanId = event.span() != null ? event.span().spanID() : "";
        return event.traceId() + ":" + spanId;
    }
}