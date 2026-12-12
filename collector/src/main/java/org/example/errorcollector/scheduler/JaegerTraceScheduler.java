package org.example.errorcollector.scheduler;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.errorcollector.adapter.TraceAdapter;
import org.example.errorcollector.config.JaegerFetchingProperties;
import org.example.errorcollector.dto.ErrorEvent;
import org.example.errorcollector.filter.TraceErrorFilter;
import org.example.errorcollector.model.ErrorEventEntity;
import org.example.errorcollector.service.ErrorEventAuditService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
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

    private final AtomicReference<Instant> lastFetchedAt = new AtomicReference<>();

    @Scheduled(fixedRateString = "${jaeger.fetching.interval:PT1M}")
    public void fetchTraces() {
        Instant to = Instant.now();
        Instant previousFetch = lastFetchedAt.get();
        Instant from = previousFetch != null ? previousFetch : to.minus(fetchingProperties.interval());
        log.debug("Fetching Jaeger traces from {} to {}", from, to);

        try {
            List<ErrorEvent> fetchedEvents = traceAdapter.fetchAllTraces(from, to);
            List<ErrorEvent> errorEvents = traceErrorFilter.filter(fetchedEvents);

            if (errorEvents.isEmpty()) {
                log.info("Fetched {} span(s) from Jaeger for window [{} - {}], no error events found",
                        fetchedEvents.size(), from, to);
            } else {
                List<ErrorEventEntity> savedEvents = errorEventAuditService.saveAll(errorEvents, from, to);
                log.info("Fetched {} span(s), detected {} error event(s), and saved {} new audit record(s) from Jaeger for window [{} - {}]",
                        fetchedEvents.size(), errorEvents.size(), savedEvents.size(), from, to);
            }
            lastFetchedAt.set(to);
        } catch (RuntimeException ex) {
            log.error("Failed to fetch or persist error events from Jaeger for window [{} - {}]", from, to, ex);
        }
    }
}
