package org.example.errorcollector.mapper;

import org.example.errorcollector.dto.ErrorEvent;
import org.example.errorcollector.model.ErrorEventEntity;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import java.time.Instant;
import java.util.List;

@Mapper(componentModel = "spring")
public interface ErrorEventAuditMapper {

    List<String> EXCEPTION_TYPE_LOG_KEYS = List.of("exception.type", "error.kind");
    List<String> EXCEPTION_TYPE_TAG_KEYS = List.of("exception.type", "error.type");
    List<String> ERROR_MESSAGE_LOG_KEYS = List.of("exception.message", "message", "error.object");
    List<String> ERROR_MESSAGE_TAG_KEYS = List.of(
            "otel.status_description",
            "exception.message",
            "error.message",
            "grpc.error_message"
    );

    @Mapping(target = "id", ignore = true)
    @Mapping(target = "savedAt", ignore = true)
    @Mapping(target = "traceId", source = "event.traceId")
    @Mapping(target = "spanId", source = "event.span.spanID")
    @Mapping(target = "processId", source = "event.span.processID")
    @Mapping(target = "operationName", source = "event.span.operationName")
    @Mapping(target = "durationMicros", source = "event.span.duration")
    @Mapping(target = "occurredAt", expression = "java(resolveOccurredAt(event))")
    @Mapping(target = "serviceName", expression = "java(resolveServiceName(event))")
    @Mapping(target = "spanKind", expression = "java(extractStringTag(event, \"span.kind\"))")
    @Mapping(target = "httpStatusCode", expression = "java(extractHttpStatusCode(event))")
    @Mapping(target = "grpcStatusCode", expression = "java(extractLongTag(event, \"rpc.grpc.status_code\"))")
    @Mapping(target = "exceptionType", expression = "java(extractExceptionType(event))")
    @Mapping(target = "errorMessage", expression = "java(extractErrorMessage(event))")
    @Mapping(target = "hasStackTrace", expression = "java(hasStackTrace(event))")
    @Mapping(target = "status", constant = "COLLECTED")
    @Mapping(target = "fetchWindowFrom", source = "fetchWindowFrom")
    @Mapping(target = "fetchWindowTo", source = "fetchWindowTo")
    @Mapping(target = "errorEvent", source = "event")
    ErrorEventEntity toDocument(
            ErrorEvent event,
            Instant fetchWindowFrom,
            Instant fetchWindowTo
    );

    default Instant resolveOccurredAt(ErrorEvent event) {
        if (event != null && event.span() != null && event.span().startTime() > 0L) {
            long startTimeMicros = event.span().startTime();
            long epochSeconds = Math.floorDiv(startTimeMicros, 1_000_000L);
            long nanos = Math.floorMod(startTimeMicros, 1_000_000L) * 1_000L;
            return Instant.ofEpochSecond(epochSeconds, nanos);
        }
        return Instant.now();
    }

    default String resolveServiceName(ErrorEvent event) {
        if (event == null) {
            return null;
        }
        String tagService = extractStringTag(event, "service.name");
        if (tagService != null && !tagService.isBlank()) {
            return tagService;
        }
        List<ErrorEvent.Process> processes = event.processes();
        if (processes == null || processes.isEmpty()) {
            return null;
        }
        String processId = event.span() != null ? event.span().processID() : null;
        if (processId != null && processId.length() > 1
                && (processId.charAt(0) == 'p' || processId.charAt(0) == 'P')) {
            try {
                int index = Integer.parseInt(processId.substring(1)) - 1;
                if (index >= 0 && index < processes.size()) {
                    ErrorEvent.Process matched = processes.get(index);
                    if (matched != null && matched.serviceName() != null && !matched.serviceName().isBlank()) {
                        return matched.serviceName();
                    }
                }
            } catch (NumberFormatException ignored) {
                // Fall back to first available process below
            }
        }
        for (ErrorEvent.Process process : processes) {
            if (process != null && process.serviceName() != null && !process.serviceName().isBlank()) {
                return process.serviceName();
            }
        }
        return null;
    }

    default Long extractHttpStatusCode(ErrorEvent event) {
        Long legacy = extractLongTag(event, "http.status_code");
        if (legacy != null) {
            return legacy;
        }
        return extractLongTag(event, "http.response.status_code");
    }

    default String extractExceptionType(ErrorEvent event) {
        String fromLogs = extractFirstLogField(event, EXCEPTION_TYPE_LOG_KEYS);
        if (fromLogs != null) {
            return fromLogs;
        }
        return extractFirstTag(event, EXCEPTION_TYPE_TAG_KEYS);
    }

    default String extractErrorMessage(ErrorEvent event) {
        String fromLogs = extractFirstLogField(event, ERROR_MESSAGE_LOG_KEYS);
        if (fromLogs != null) {
            return fromLogs;
        }
        return extractFirstTag(event, ERROR_MESSAGE_TAG_KEYS);
    }

    default boolean hasStackTrace(ErrorEvent event) {
        if (event == null || event.span() == null || event.span().logs() == null) {
            return false;
        }
        for (ErrorEvent.Span.SpanLog log : event.span().logs()) {
            if (log == null || log.fields() == null) {
                continue;
            }
            for (ErrorEvent.JaegerTag field : log.fields()) {
                if (field == null || field.key() == null) {
                    continue;
                }
                if ("exception.stacktrace".equalsIgnoreCase(field.key())
                        || "stack".equalsIgnoreCase(field.key())) {
                    String value = asNonBlankString(field.value());
                    if (value != null) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    default String extractStringTag(ErrorEvent event, String key) {
        return asNonBlankString(findTagValue(event, key));
    }

    default Long extractLongTag(ErrorEvent event, String key) {
        Object value = findTagValue(event, key);
        if (value == null) {
            return null;
        }
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value instanceof String str) {
            String trimmed = str.trim();
            if (trimmed.isEmpty()) {
                return null;
            }
            try {
                return Long.parseLong(trimmed);
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private static String extractFirstLogField(ErrorEvent event, List<String> candidateKeys) {
        if (event == null || event.span() == null || event.span().logs() == null) {
            return null;
        }
        for (String key : candidateKeys) {
            for (ErrorEvent.Span.SpanLog log : event.span().logs()) {
                if (log == null || log.fields() == null) {
                    continue;
                }
                for (ErrorEvent.JaegerTag field : log.fields()) {
                    if (field != null && key.equalsIgnoreCase(field.key())) {
                        String value = asNonBlankString(field.value());
                        if (value != null) {
                            return value;
                        }
                    }
                }
            }
        }
        return null;
    }

    private static String extractFirstTag(ErrorEvent event, List<String> candidateKeys) {
        for (String key : candidateKeys) {
            String value = asNonBlankString(findTagValue(event, key));
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    private static Object findTagValue(ErrorEvent event, String key) {
        if (event == null || event.span() == null || event.span().tags() == null) {
            return null;
        }
        for (ErrorEvent.JaegerTag tag : event.span().tags()) {
            if (tag != null && key.equals(tag.key())) {
                return tag.value();
            }
        }
        return null;
    }

    private static String asNonBlankString(Object value) {
        if (value == null) {
            return null;
        }
        String text = String.valueOf(value).trim();
        return text.isEmpty() ? null : text;
    }
}
