package org.example.errorcollector.scheduler;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.errorcollector.adapter.TraceAdapter;
import org.example.errorcollector.config.JaegerFetchingProperties;
import org.example.errorcollector.dto.ErrorEvent;
import org.example.errorcollector.dto.ErrorIncidentMessage;
import org.example.errorcollector.filter.TraceErrorFilter;
import org.example.errorcollector.filter.TraceIncident;
import org.example.errorcollector.mapper.ErrorIncidentMapper;
import org.example.errorcollector.model.AuditStatus;
import org.example.errorcollector.model.ErrorEventEntity;
import org.example.errorcollector.service.ErrorEventAuditService;
import org.example.errorcollector.service.ErrorIncidentPublisher;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "jaeger.fetching", name = "enabled", havingValue = "true", matchIfMissing = true)
public class JaegerTraceScheduler {

    private final TraceAdapter traceAdapter;
    private final TraceErrorFilter traceErrorFilter;
    private final JaegerFetchingProperties fetchingProperties;
    private final ErrorEventAuditService errorEventAuditService;
    private final ErrorIncidentMapper errorIncidentMapper;
    private final ErrorIncidentPublisher errorIncidentPublisher;

    private final AtomicReference<Instant> lastFetchedAt = new AtomicReference<>();

    @Scheduled(fixedRateString = "${jaeger.fetching.interval:PT1M}")
    public void fetchTraces() {
        Instant to = Instant.now();
        Instant previousFetch = lastFetchedAt.get();
        Instant from = previousFetch != null ? previousFetch : to.minus(fetchingProperties.interval());
        log.debug("Fetching Jaeger traces from {} to {}", from, to);

        try {
            List<ErrorEvent> fetchedEvents = traceAdapter.fetchAllTraces(from, to);
            List<TraceIncident> incidents = traceErrorFilter.filterIncidents(fetchedEvents);

            if (incidents.isEmpty()) {
                log.info("Fetched {} span(s) from Jaeger for window [{} - {}], no error events found",
                        fetchedEvents.size(), from, to);
            } else {
                List<ErrorEvent> errorEvents = collectUniqueErrorEvents(incidents);
                List<ErrorEventEntity> savedEvents = errorEventAuditService.saveAll(errorEvents, from, to);
                int publishedCount = publishNewIncidents(incidents, savedEvents);
                log.info("Fetched {} span(s), detected {} incident(s) ({} error span(s)), saved {} new audit record(s), and published {} incident(s) from Jaeger for window [{} - {}]",
                        fetchedEvents.size(), incidents.size(), errorEvents.size(), savedEvents.size(), publishedCount, from, to);
            }
            lastFetchedAt.set(to);
        } catch (RuntimeException ex) {
            log.error("Failed to fetch or persist error events from Jaeger for window [{} - {}]", from, to, ex);
        }
    }

    private List<ErrorEvent> collectUniqueErrorEvents(List<TraceIncident> incidents) {
        Map<String, ErrorEvent> uniqueEvents = new LinkedHashMap<>();
        for (TraceIncident incident : incidents) {
            if (incident == null) {
                continue;
            }
            addIfValid(uniqueEvents, incident.rootCause());
            for (ErrorEvent cascadeEvent : incident.cascade()) {
                addIfValid(uniqueEvents, cascadeEvent);
            }
        }
        return List.copyOf(uniqueEvents.values());
    }

    private void addIfValid(Map<String, ErrorEvent> uniqueEvents, ErrorEvent event) {
        if (event == null || event.traceId() == null || event.span() == null || event.span().spanID() == null) {
            return;
        }
        uniqueEvents.putIfAbsent(buildKey(event.traceId(), event.span().spanID()), event);
    }

    private int publishNewIncidents(List<TraceIncident> incidents, List<ErrorEventEntity> savedEvents) {
        if (savedEvents == null || savedEvents.isEmpty() || !errorIncidentPublisher.isEnabled()) {
            return 0;
        }

        Map<String, ErrorEventEntity> savedByKey = new LinkedHashMap<>();
        for (ErrorEventEntity entity : savedEvents) {
            if (entity != null && entity.getTraceId() != null && entity.getSpanId() != null) {
                savedByKey.put(buildKey(entity.getTraceId(), entity.getSpanId()), entity);
            }
        }

        Set<String> publishedKeys = new LinkedHashSet<>();
        Set<String> failedKeys = new LinkedHashSet<>();
        int publishedCount = 0;

        for (TraceIncident incident : incidents) {
            if (incident == null || incident.rootCause() == null || incident.rootCause().span() == null) {
                continue;
            }

            String rootSpanId = incident.rootCause().span().spanID();
            String rootKey = buildKey(incident.traceId(), rootSpanId);
            if (!savedByKey.containsKey(rootKey)) {
                log.debug("Skipping Kafka publish for already audited root cause traceId={} spanId={}",
                        incident.traceId(), rootSpanId);
                continue;
            }

            List<String> incidentKeys = collectSavedIncidentKeys(incident, rootKey, savedByKey);
            try {
                ErrorIncidentMessage message = errorIncidentMapper.toIncidentMessage(incident);
                errorIncidentPublisher.publish(message);
                publishedCount++;
                publishedKeys.addAll(incidentKeys);
            } catch (RuntimeException ex) {
                log.error("Failed to publish error incident for traceId={} rootSpanId={}",
                        incident.traceId(), rootSpanId, ex);
                failedKeys.addAll(incidentKeys);
            }
        }

        failedKeys.removeAll(publishedKeys);

        if (!publishedKeys.isEmpty()) {
            List<ErrorEventEntity> publishedEntities = publishedKeys.stream()
                    .map(savedByKey::get)
                    .toList();
            errorEventAuditService.updateStatus(publishedEntities, AuditStatus.PUBLISHED);
        }
        if (!failedKeys.isEmpty()) {
            List<ErrorEventEntity> failedEntities = failedKeys.stream()
                    .map(savedByKey::get)
                    .toList();
            errorEventAuditService.updateStatus(failedEntities, AuditStatus.PUBLISH_FAILED);
        }

        return publishedCount;
    }

    private List<String> collectSavedIncidentKeys(
            TraceIncident incident,
            String rootKey,
            Map<String, ErrorEventEntity> savedByKey
    ) {
        List<String> keys = new ArrayList<>();
        keys.add(rootKey);
        for (ErrorEvent cascadeEvent : incident.cascade()) {
            if (cascadeEvent == null || cascadeEvent.span() == null || cascadeEvent.span().spanID() == null) {
                continue;
            }
            String cascadeKey = buildKey(cascadeEvent.traceId(), cascadeEvent.span().spanID());
            if (savedByKey.containsKey(cascadeKey)) {
                keys.add(cascadeKey);
            }
        }
        return keys;
    }

    private String buildKey(String traceId, String spanId) {
        return traceId + ":" + spanId;
    }
}
