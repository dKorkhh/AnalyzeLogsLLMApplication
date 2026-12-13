package org.example.errorcollector.scheduler;

import org.example.errorcollector.adapter.TraceAdapter;
import org.example.errorcollector.config.JaegerFetchingProperties;
import org.example.errorcollector.dto.ErrorEvent;
import org.example.errorcollector.dto.ErrorIncidentMessage;
import org.example.errorcollector.exception.IncidentPublishException;
import org.example.errorcollector.exception.JaegerConnectionException;
import org.example.errorcollector.filter.TraceErrorFilter;
import org.example.errorcollector.filter.TraceIncident;
import org.example.errorcollector.mapper.ErrorIncidentMapper;
import org.example.errorcollector.model.AuditStatus;
import org.example.errorcollector.model.ErrorEventEntity;
import org.example.errorcollector.service.ErrorEventAuditService;
import org.example.errorcollector.service.ErrorIncidentPublisher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class JaegerTraceSchedulerTest {

    @Mock
    private TraceAdapter traceAdapter;

    @Mock
    private TraceErrorFilter traceErrorFilter;

    @Mock
    private ErrorEventAuditService errorEventAuditService;

    @Mock
    private ErrorIncidentMapper errorIncidentMapper;

    @Mock
    private ErrorIncidentPublisher errorIncidentPublisher;

    private JaegerTraceScheduler scheduler;

    @BeforeEach
    void setUp() {
        JaegerFetchingProperties properties = new JaegerFetchingProperties(true, Duration.ofMinutes(1));
        scheduler = new JaegerTraceScheduler(
                traceAdapter,
                traceErrorFilter,
                properties,
                errorEventAuditService,
                errorIncidentMapper,
                errorIncidentPublisher
        );
    }

    @Test
    void fetchTraces_onFirstRun_shouldFetchFilterPersistPublishAndMarkPublished() {
        ErrorEvent rootEvent = createEvent("trace-1", "span-root");
        ErrorEvent cascadeEvent = createEvent("trace-1", "span-parent");
        List<ErrorEvent> rawEvents = List.of(rootEvent, cascadeEvent);
        TraceIncident incident = new TraceIncident("trace-1", rootEvent, List.of(cascadeEvent));
        ErrorEventEntity savedRoot = ErrorEventEntity.builder()
                .id("doc-1").traceId("trace-1").spanId("span-root").status(AuditStatus.COLLECTED).build();
        ErrorEventEntity savedParent = ErrorEventEntity.builder()
                .id("doc-2").traceId("trace-1").spanId("span-parent").status(AuditStatus.COLLECTED).build();
        ErrorIncidentMessage message = sampleIncidentMessage("trace-1", "span-root", "fp-1");

        when(traceAdapter.fetchAllTraces(any(), any())).thenReturn(rawEvents);
        when(traceErrorFilter.filterIncidents(rawEvents)).thenReturn(List.of(incident));
        when(errorEventAuditService.saveAll(eq(List.of(rootEvent, cascadeEvent)), any(), any()))
                .thenReturn(List.of(savedRoot, savedParent));
        when(errorIncidentPublisher.isEnabled()).thenReturn(true);
        when(errorIncidentMapper.toIncidentMessage(incident)).thenReturn(message);

        Instant before = Instant.now();
        scheduler.fetchTraces();
        Instant after = Instant.now();

        ArgumentCaptor<Instant> fromCaptor = ArgumentCaptor.forClass(Instant.class);
        ArgumentCaptor<Instant> toCaptor = ArgumentCaptor.forClass(Instant.class);
        verify(traceAdapter).fetchAllTraces(fromCaptor.capture(), toCaptor.capture());
        assertThat(toCaptor.getValue()).isBetween(before, after);
        assertThat(Duration.between(fromCaptor.getValue(), toCaptor.getValue())).isEqualTo(Duration.ofMinutes(1));

        verify(traceErrorFilter).filterIncidents(rawEvents);
        verify(errorEventAuditService).saveAll(
                List.of(rootEvent, cascadeEvent),
                fromCaptor.getValue(),
                toCaptor.getValue()
        );
        verify(errorIncidentPublisher).publish(message);
        verify(errorEventAuditService).updateStatus(List.of(savedRoot, savedParent), AuditStatus.PUBLISHED);
    }

    @Test
    void fetchTraces_whenNoErrorsFound_shouldNotPersistOrPublish() {
        when(traceAdapter.fetchAllTraces(any(), any())).thenReturn(List.of());
        when(traceErrorFilter.filterIncidents(List.of())).thenReturn(List.of());

        scheduler.fetchTraces();

        verifyNoInteractions(errorEventAuditService, errorIncidentMapper, errorIncidentPublisher);
    }

    @Test
    void fetchTraces_whenRootCauseAlreadyAudited_shouldSkipPublishingDuplicate() {
        ErrorEvent rootEvent = createEvent("trace-1", "span-root");
        TraceIncident incident = new TraceIncident("trace-1", rootEvent, List.of());

        when(traceAdapter.fetchAllTraces(any(), any())).thenReturn(List.of(rootEvent));
        when(traceErrorFilter.filterIncidents(List.of(rootEvent))).thenReturn(List.of(incident));
        when(errorEventAuditService.saveAll(eq(List.of(rootEvent)), any(), any())).thenReturn(List.of());

        scheduler.fetchTraces();

        verifyNoInteractions(errorIncidentMapper);
        verify(errorIncidentPublisher, never()).publish(any());
        verify(errorEventAuditService, never()).updateStatus(any(), any());
    }

    @Test
    void fetchTraces_whenPublishingDisabled_shouldKeepCollectedStatus() {
        ErrorEvent rootEvent = createEvent("trace-1", "span-root");
        TraceIncident incident = new TraceIncident("trace-1", rootEvent, List.of());
        ErrorEventEntity savedRoot = ErrorEventEntity.builder()
                .id("doc-1").traceId("trace-1").spanId("span-root").status(AuditStatus.COLLECTED).build();

        when(traceAdapter.fetchAllTraces(any(), any())).thenReturn(List.of(rootEvent));
        when(traceErrorFilter.filterIncidents(List.of(rootEvent))).thenReturn(List.of(incident));
        when(errorEventAuditService.saveAll(eq(List.of(rootEvent)), any(), any())).thenReturn(List.of(savedRoot));
        when(errorIncidentPublisher.isEnabled()).thenReturn(false);

        scheduler.fetchTraces();

        verify(errorIncidentPublisher, never()).publish(any());
        verify(errorEventAuditService, never()).updateStatus(any(), any());
    }

    @Test
    void fetchTraces_whenOneIncidentFailsToPublish_shouldMarkFailedAndStillPublishOtherIncidents() {
        ErrorEvent root1 = createEvent("trace-1", "span-root-1");
        ErrorEvent root2 = createEvent("trace-1", "span-root-2");
        ErrorEvent sharedParent = createEvent("trace-1", "span-parent");

        TraceIncident incident1 = new TraceIncident("trace-1", root1, List.of(sharedParent));
        TraceIncident incident2 = new TraceIncident("trace-1", root2, List.of(sharedParent));

        ErrorEventEntity savedRoot1 = ErrorEventEntity.builder()
                .id("doc-1").traceId("trace-1").spanId("span-root-1").status(AuditStatus.COLLECTED).build();
        ErrorEventEntity savedRoot2 = ErrorEventEntity.builder()
                .id("doc-2").traceId("trace-1").spanId("span-root-2").status(AuditStatus.COLLECTED).build();
        ErrorEventEntity savedParent = ErrorEventEntity.builder()
                .id("doc-3").traceId("trace-1").spanId("span-parent").status(AuditStatus.COLLECTED).build();

        ErrorIncidentMessage msg1 = sampleIncidentMessage("trace-1", "span-root-1", "fp-1");
        ErrorIncidentMessage msg2 = sampleIncidentMessage("trace-1", "span-root-2", "fp-2");

        when(traceAdapter.fetchAllTraces(any(), any())).thenReturn(List.of(root1, root2, sharedParent));
        when(traceErrorFilter.filterIncidents(List.of(root1, root2, sharedParent)))
                .thenReturn(List.of(incident1, incident2));
        when(errorEventAuditService.saveAll(eq(List.of(root1, sharedParent, root2)), any(), any()))
                .thenReturn(List.of(savedRoot1, savedParent, savedRoot2));
        when(errorIncidentPublisher.isEnabled()).thenReturn(true);
        when(errorIncidentMapper.toIncidentMessage(incident1)).thenReturn(msg1);
        when(errorIncidentMapper.toIncidentMessage(incident2)).thenReturn(msg2);
        doNothing().when(errorIncidentPublisher).publish(msg1);
        doThrow(new IncidentPublishException("Kafka down", new RuntimeException()))
                .when(errorIncidentPublisher).publish(msg2);

        scheduler.fetchTraces();

        verify(errorIncidentPublisher).publish(msg1);
        verify(errorIncidentPublisher).publish(msg2);
        verify(errorEventAuditService).updateStatus(List.of(savedRoot1, savedParent), AuditStatus.PUBLISHED);
        verify(errorEventAuditService).updateStatus(List.of(savedRoot2), AuditStatus.PUBLISH_FAILED);
    }

    @Test
    void fetchTraces_onSubsequentRuns_shouldUsePreviousToAsNextFromWithoutGaps() {
        when(traceAdapter.fetchAllTraces(any(), any())).thenReturn(List.of());
        when(traceErrorFilter.filterIncidents(List.of())).thenReturn(List.of());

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
        when(traceErrorFilter.filterIncidents(List.of())).thenReturn(List.of());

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
        ErrorEvent event = createEvent("trace-1", "span-1");
        List<ErrorEvent> events = List.of(event);
        TraceIncident incident = new TraceIncident("trace-1", event, List.of());

        when(traceAdapter.fetchAllTraces(any(), any()))
                .thenReturn(List.of())
                .thenReturn(events)
                .thenReturn(List.of());
        when(traceErrorFilter.filterIncidents(List.of())).thenReturn(List.of());
        when(traceErrorFilter.filterIncidents(events)).thenReturn(List.of(incident));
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
                traceAdapter,
                traceErrorFilter,
                customProperties,
                errorEventAuditService,
                errorIncidentMapper,
                errorIncidentPublisher
        );

        when(traceAdapter.fetchAllTraces(any(), any())).thenReturn(List.of());
        when(traceErrorFilter.filterIncidents(List.of())).thenReturn(List.of());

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

    private ErrorIncidentMessage sampleIncidentMessage(String traceId, String spanId, String fingerprint) {
        ErrorIncidentMessage.RootCauseSpan rootCause = new ErrorIncidentMessage.RootCauseSpan(
                spanId,
                "payment",
                "2.0.2",
                "nodejs",
                "Charge",
                "server",
                50L,
                new ErrorIncidentMessage.ErrorDetails("Error", "Invalid token", null, null, 2L),
                null,
                null,
                null,
                null,
                Map.of(),
                List.of()
        );
        return new ErrorIncidentMessage(
                ErrorIncidentMessage.CURRENT_SCHEMA_VERSION,
                traceId,
                Instant.parse("2026-12-12T15:30:00Z"),
                fingerprint,
                rootCause,
                List.of()
        );
    }
}
