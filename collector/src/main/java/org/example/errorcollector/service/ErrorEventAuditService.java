package org.example.errorcollector.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.errorcollector.dto.ErrorEvent;
import org.example.errorcollector.mapper.ErrorEventAuditMapper;
import org.example.errorcollector.model.AuditStatus;
import org.example.errorcollector.model.ErrorEventEntity;
import org.example.errorcollector.repository.ErrorEventRepository;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class ErrorEventAuditService {

    private final ErrorEventRepository errorEventRepository;
    private final ErrorEventAuditMapper errorEventAuditMapper;

    public List<ErrorEventEntity> saveAll(
            List<ErrorEvent> events,
            Instant fetchWindowFrom,
            Instant fetchWindowTo
    ) {
        if (events == null || events.isEmpty()) {
            return List.of();
        }

        Map<String, ErrorEvent> uniqueEventsByKey = new LinkedHashMap<>();
        for (ErrorEvent event : events) {
            if (event == null || event.traceId() == null || event.span() == null || event.span().spanID() == null) {
                log.warn("Skipping invalid error event without traceId or spanID during audit persistence");
                continue;
            }
            uniqueEventsByKey.putIfAbsent(buildKey(event.traceId(), event.span().spanID()), event);
        }

        if (uniqueEventsByKey.isEmpty()) {
            return List.of();
        }

        Set<String> traceIds = uniqueEventsByKey.values().stream()
                .map(ErrorEvent::traceId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());

        Set<String> existingKeys = errorEventRepository.findByTraceIdIn(traceIds).stream()
                .map(doc -> buildKey(doc.getTraceId(), doc.getSpanId()))
                .collect(Collectors.toSet());

        List<ErrorEventEntity> documentsToSave = uniqueEventsByKey.entrySet().stream()
                .filter(entry -> !existingKeys.contains(entry.getKey()))
                .map(entry -> errorEventAuditMapper.toDocument(
                        entry.getValue(),
                        fetchWindowFrom,
                        fetchWindowTo
                ))
                .toList();

        if (documentsToSave.isEmpty()) {
            log.debug("All {} error event(s) already exist in MongoDB audit collection", uniqueEventsByKey.size());
            return List.of();
        }

        List<ErrorEventEntity> saved = errorEventRepository.saveAll(documentsToSave);
        int skippedDuplicates = uniqueEventsByKey.size() - documentsToSave.size();
        log.info("Saved {} error event audit record(s) to MongoDB (skipped {} duplicate(s))",
                saved.size(), skippedDuplicates);
        return saved;
    }

    public void updateStatus(List<ErrorEventEntity> entities, AuditStatus status) {
        if (entities == null || entities.isEmpty() || status == null) {
            return;
        }
        entities.forEach(entity -> entity.setStatus(status));
        errorEventRepository.saveAll(entities);
    }

    private String buildKey(String traceId, String spanId) {
        return traceId + ":" + spanId;
    }
}
