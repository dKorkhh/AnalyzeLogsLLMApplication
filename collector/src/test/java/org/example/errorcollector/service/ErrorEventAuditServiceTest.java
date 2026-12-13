package org.example.errorcollector.service;

import org.example.errorcollector.dto.ErrorEvent;
import org.example.errorcollector.mapper.ErrorEventAuditMapper;
import org.example.errorcollector.model.AuditStatus;
import org.example.errorcollector.model.ErrorEventEntity;
import org.example.errorcollector.repository.ErrorEventRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ErrorEventAuditServiceTest {

    @Mock
    private ErrorEventRepository errorEventRepository;

    @Mock
    private ErrorEventAuditMapper errorEventAuditMapper;

    @InjectMocks
    private ErrorEventAuditService auditService;

    @Test
    void saveAll_whenEmptyOrNull_shouldReturnEmptyWithoutDatabaseCalls() {
        assertThat(auditService.saveAll(null, null, null)).isEmpty();
        assertThat(auditService.saveAll(List.of(), null, null)).isEmpty();
        verifyNoInteractions(errorEventRepository, errorEventAuditMapper);
    }

    @Test
    void saveAll_shouldDeduplicateBatchAndSkipAlreadyPersistedEvents() {
        Instant from = Instant.parse("2026-12-12T12:00:00Z");
        Instant to = Instant.parse("2026-12-12T12:01:00Z");

        ErrorEvent existingEvent = createEvent("trace-1", "span-existing");
        ErrorEvent newEvent = createEvent("trace-1", "span-new");
        ErrorEvent duplicateInBatch = createEvent("trace-1", "span-new");
        ErrorEvent invalidEvent = new ErrorEvent("trace-2", null, List.of());

        ErrorEventEntity alreadyInDb = ErrorEventEntity.builder()
                .id("db-1")
                .traceId("trace-1")
                .spanId("span-existing")
                .build();
        ErrorEventEntity mappedNew = ErrorEventEntity.builder()
                .traceId("trace-1")
                .spanId("span-new")
                .status(AuditStatus.COLLECTED)
                .build();
        ErrorEventEntity savedNew = ErrorEventEntity.builder()
                .id("db-2")
                .traceId("trace-1")
                .spanId("span-new")
                .status(AuditStatus.COLLECTED)
                .build();

        when(errorEventRepository.findByTraceIdIn(Set.of("trace-1"))).thenReturn(List.of(alreadyInDb));
        when(errorEventAuditMapper.toDocument(newEvent, from, to)).thenReturn(mappedNew);
        when(errorEventRepository.saveAll(List.of(mappedNew))).thenReturn(List.of(savedNew));

        List<ErrorEventEntity> result = auditService.saveAll(
                List.of(existingEvent, newEvent, duplicateInBatch, invalidEvent),
                from,
                to
        );

        assertThat(result).containsExactly(savedNew);
        verify(errorEventRepository).findByTraceIdIn(Set.of("trace-1"));
        verify(errorEventAuditMapper).toDocument(newEvent, from, to);
        verify(errorEventRepository).saveAll(List.of(mappedNew));
    }

    @Test
    void saveAll_whenAllEventsAlreadyExist_shouldNotCallSaveAll() {
        ErrorEvent existingEvent = createEvent("trace-1", "span-1");
        ErrorEventEntity alreadyInDb = ErrorEventEntity.builder()
                .traceId("trace-1")
                .spanId("span-1")
                .build();

        when(errorEventRepository.findByTraceIdIn(Set.of("trace-1"))).thenReturn(List.of(alreadyInDb));

        List<ErrorEventEntity> result = auditService.saveAll(List.of(existingEvent), null, null);

        assertThat(result).isEmpty();
        verify(errorEventRepository, never()).saveAll(anyList());
        verifyNoInteractions(errorEventAuditMapper);
    }

    @Test
    void updateStatus_shouldSetStatusAndPersistEntities() {
        ErrorEventEntity entity1 = ErrorEventEntity.builder()
                .id("db-1")
                .status(AuditStatus.COLLECTED)
                .build();
        ErrorEventEntity entity2 = ErrorEventEntity.builder()
                .id("db-2")
                .status(AuditStatus.COLLECTED)
                .build();

        auditService.updateStatus(List.of(entity1, entity2), AuditStatus.PUBLISHED);

        assertThat(entity1.getStatus()).isEqualTo(AuditStatus.PUBLISHED);
        assertThat(entity2.getStatus()).isEqualTo(AuditStatus.PUBLISHED);
        verify(errorEventRepository).saveAll(List.of(entity1, entity2));
    }

    @Test
    void updateStatus_whenEmptyOrNullStatus_shouldDoNothing() {
        auditService.updateStatus(List.of(), AuditStatus.PUBLISHED);
        auditService.updateStatus(null, AuditStatus.PUBLISHED);
        auditService.updateStatus(List.of(ErrorEventEntity.builder().build()), null);

        verifyNoInteractions(errorEventRepository);
    }

    private ErrorEvent createEvent(String traceId, String spanId) {
        ErrorEvent.Span span = new ErrorEvent.Span(
                spanId, "GET /api/cart", "p1", 1_796_290_995_000_000L, 50L, List.of(), List.of(), List.of()
        );
        return new ErrorEvent(traceId, span, List.of(new ErrorEvent.Process("cart", List.of())));
    }
}
