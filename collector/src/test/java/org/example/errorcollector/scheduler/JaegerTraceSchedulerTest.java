package org.example.errorcollector.scheduler;

import org.example.errorcollector.adapter.TraceAdapter;
import org.example.errorcollector.config.JaegerFetchingProperties;
import org.example.errorcollector.dto.ErrorEvent;
import org.example.errorcollector.exception.JaegerConnectionException;
import org.example.errorcollector.filter.TraceErrorFilter;
import org.example.errorcollector.model.ErrorEventEntity;
import org.example.errorcollector.service.ErrorEventAuditService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class JaegerTraceSchedulerTest {

    @Mock
    private TraceAdapter traceAdapter;

    @Mock
    private TraceErrorFilter traceErrorFilter;

    @Mock
    private ErrorEventAuditService errorEventAuditService;

    private JaegerTraceScheduler scheduler;

    @BeforeEach
    void setUp() {
        JaegerFetchingProperties properties = new JaegerFetchingProperties(true, Duration.ofMinutes(1));
        scheduler = new JaegerTraceScheduler(traceAdapter, traceErrorFilter, properties, errorEventAuditService);
    }

    @Test
    void fetchTraces_onFirstRun_shouldFetchFilterAndPersistErrorEvents() {
        List<ErrorEvent> rawEvents = List.of(createEvent("trace-1", "span-1"));
        List<ErrorEvent> filteredEvents = List.of(createEvent("trace-1", "span-1"));
        List<ErrorEventEntity> savedDocuments = List.of(ErrorEventEntity.builder().id("doc-1").build());

        when(traceAdapter.fetchAllTraces(any(), any())).thenReturn(rawEvents);
        when(traceErrorFilter.filter(rawEvents)).thenReturn(filteredEvents);
        when(errorEventAuditService.saveAll(eq(filteredEvents), any(), any()))
                .thenReturn(savedDocuments);

        Instant before = Instant.now();
        scheduler.fetchTraces();
        Instant after = Instant.now();

        ArgumentCaptor<Instant> fromCaptor = ArgumentCaptor.forClass(Instant.class);
        ArgumentCaptor<Instant> toCaptor = ArgumentCaptor.forClass(Instant.class);
        verify(traceAdapter).fetchAllTraces(fromCaptor.capture(), toCaptor.capture());
        assertThat(toCaptor.getValue()).isBetween(before, after);
        assertThat(Duration.between(fromCaptor.getValue(), toCaptor.getValue())).isEqualTo(Duration.ofMinutes(1));

        verify(traceErrorFilter).filter(rawEvents);
        verify(errorEventAuditService).saveAll(
                filteredEvents,
                fromCaptor.getValue(),
                toCaptor.getValue()
        );
    }

    @Test
    void fetchTraces_whenNoErrorsFound_shouldNotPersistToMongo() {
        when(traceAdapter.fetchAllTraces(any(), any())).thenReturn(List.of());
        when(traceErrorFilter.filter(List.of())).thenReturn(List.of());

        scheduler.fetchTraces();

        verify(errorEventAuditService, never()).saveAll(any(), any(), any());
    }

    @Test
    void fetchTraces_onSubsequentRuns_shouldUsePreviousToAsNextFromWithoutGaps() {
        when(traceAdapter.fetchAllTraces(any(), any())).thenReturn(List.of());
        when(traceErrorFilter.filter(List.of())).thenReturn(List.of());

        scheduler.fetchTraces();
        scheduler.fetchTraces();

        ArgumentCaptor<Instant> fromCaptor = ArgumentCaptor.forClass(Instant.class);
        ArgumentCaptor<Instant> toCaptor = ArgumentCaptor.forClass(Instant.class);
        verify(traceAdapter, times(2)).fetchAllTraces(fromCaptor.capture(), toCaptor.capture());

        assertThat(fromCaptor.getAllValues().get(1)).isEqualTo(toCaptor.getAllValues().get(0));
    }

    @Test
    void fetchTraces_whenAdapterFails_shouldNotAdvanceLastFetchedAtAndCoverMissedWindowNextRun() {
        when(traceAdapter.fetchAllTraces(any(), any()))
                .thenReturn(List.of())
                .thenThrow(new JaegerConnectionException("Jaeger unavailable", new RuntimeException()))
                .thenReturn(List.of());
        when(traceErrorFilter.filter(List.of())).thenReturn(List.of());

        scheduler.fetchTraces();
        scheduler.fetchTraces();
        scheduler.fetchTraces();

        ArgumentCaptor<Instant> fromCaptor = ArgumentCaptor.forClass(Instant.class);
        ArgumentCaptor<Instant> toCaptor = ArgumentCaptor.forClass(Instant.class);
        verify(traceAdapter, times(3)).fetchAllTraces(fromCaptor.capture(), toCaptor.capture());

        Instant firstTo = toCaptor.getAllValues().get(0);
        assertThat(fromCaptor.getAllValues().get(1)).isEqualTo(firstTo);
        assertThat(fromCaptor.getAllValues().get(2)).isEqualTo(firstTo);
    }

    @Test
    void fetchTraces_whenAuditPersistenceFails_shouldNotAdvanceLastFetchedAt() {
        List<ErrorEvent> events = List.of(createEvent("trace-1", "span-1"));

        when(traceAdapter.fetchAllTraces(any(), any()))
                .thenReturn(List.of())
                .thenReturn(events)
                .thenReturn(List.of());
        when(traceErrorFilter.filter(List.of())).thenReturn(List.of());
        when(traceErrorFilter.filter(events)).thenReturn(events);
        when(errorEventAuditService.saveAll(eq(events), any(), any()))
                .thenThrow(new RuntimeException("MongoDB unavailable"));

        scheduler.fetchTraces();
        scheduler.fetchTraces();
        scheduler.fetchTraces();

        ArgumentCaptor<Instant> fromCaptor = ArgumentCaptor.forClass(Instant.class);
        ArgumentCaptor<Instant> toCaptor = ArgumentCaptor.forClass(Instant.class);
        verify(traceAdapter, times(3)).fetchAllTraces(fromCaptor.capture(), toCaptor.capture());

        Instant firstTo = toCaptor.getAllValues().get(0);
        assertThat(fromCaptor.getAllValues().get(1)).isEqualTo(firstTo);
        assertThat(fromCaptor.getAllValues().get(2)).isEqualTo(firstTo);
    }

    @Test
    void fetchTraces_shouldRespectCustomIntervalOnFirstRun() {
        JaegerFetchingProperties customProperties = new JaegerFetchingProperties(true, Duration.ofMinutes(5));
        JaegerTraceScheduler customScheduler = new JaegerTraceScheduler(
                traceAdapter, traceErrorFilter, customProperties, errorEventAuditService);

        when(traceAdapter.fetchAllTraces(any(), any())).thenReturn(List.of());
        when(traceErrorFilter.filter(List.of())).thenReturn(List.of());

        customScheduler.fetchTraces();

        ArgumentCaptor<Instant> fromCaptor = ArgumentCaptor.forClass(Instant.class);
        ArgumentCaptor<Instant> toCaptor = ArgumentCaptor.forClass(Instant.class);
        verify(traceAdapter).fetchAllTraces(fromCaptor.capture(), toCaptor.capture());
        assertThat(Duration.between(fromCaptor.getValue(), toCaptor.getValue())).isEqualTo(Duration.ofMinutes(5));
    }

    @Test
    void fetchingProperties_shouldDefaultInvalidIntervalToOneMinute() {
        assertThat(new JaegerFetchingProperties(true, null).interval()).isEqualTo(Duration.ofMinutes(1));
        assertThat(new JaegerFetchingProperties(true, Duration.ZERO).interval()).isEqualTo(Duration.ofMinutes(1));
        assertThat(new JaegerFetchingProperties(true, Duration.ofSeconds(-5)).interval()).isEqualTo(Duration.ofMinutes(1));
    }

    private ErrorEvent createEvent(String traceId, String spanId) {
        ErrorEvent.Span span = new ErrorEvent.Span(
                spanId, "GET /api", "p1", 1000L, 50L, List.of(), List.of(), List.of()
        );
        return new ErrorEvent(traceId, span, List.of());
    }
}
