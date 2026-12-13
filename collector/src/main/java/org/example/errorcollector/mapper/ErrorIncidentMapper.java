package org.example.errorcollector.mapper;

import lombok.RequiredArgsConstructor;
import org.example.errorcollector.dto.ErrorEvent;
import org.example.errorcollector.dto.ErrorIncidentMessage;
import org.example.errorcollector.filter.TraceIncident;
import org.example.errorcollector.service.IncidentFingerprintGenerator;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Component
@RequiredArgsConstructor
public class ErrorIncidentMapper {

    static final int MAX_STACK_TRACE_LENGTH = 10_000;
    static final int MAX_TEXT_LENGTH = 4_000;
    private static final String TRUNCATED_SUFFIX = "... [truncated]";

    private static final List<String> EXCEPTION_TYPE_LOG_KEYS = List.of("exception.type", "error.kind");
    private static final List<String> EXCEPTION_TYPE_TAG_KEYS = List.of("exception.type", "error.type");
    private static final List<String> ERROR_MESSAGE_LOG_KEYS = List.of("exception.message", "message", "error.object");
    private static final List<String> ERROR_MESSAGE_TAG_KEYS = List.of(
            "otel.status_description",
            "exception.message",
            "error.message",
            "grpc.error_message"
    );
    private static final List<String> STACK_TRACE_KEYS = List.of("exception.stacktrace", "stack");

    private static final List<String> IGNORED_ATTRIBUTE_PREFIXES = List.of(
            "net.",
            "host.",
            "os.",
            "process.",
            "container.",
            "telemetry.",
            "otel.",
            "internal.",
            "http.",
            "url.",
            "rpc.",
            "db.",
            "code.",
            "exception.",
            "error.",
            "service.",
            "upstream_cluster",
            "downstream_cluster",
            "guid:",
            "peer."
    );

    private static final Set<String> IGNORED_ATTRIBUTE_KEYS = Set.of(
            "span.kind",
            "error",
            "component",
            "node_id",
            "zone",
            "user_agent",
            "request_size",
            "response_size",
            "response_flags",
            "next.span_name",
            "next.span_type"
    );

    private final IncidentFingerprintGenerator fingerprintGenerator;

    public ErrorIncidentMessage toIncidentMessage(TraceIncident incident) {
        if (incident == null || incident.rootCause() == null || incident.rootCause().span() == null) {
            throw new IllegalArgumentException("TraceIncident and rootCause span must not be null");
        }

        ErrorEvent rootEvent = incident.rootCause();
        ErrorEvent.Span rootSpan = rootEvent.span();
        ErrorEvent.Process process = resolveProcess(rootEvent);

        String serviceName = resolveServiceName(rootEvent, process);
        String serviceVersion = extractProcessTag(process, "service.version");
        String language = firstNonBlank(
                extractProcessTag(process, "telemetry.sdk.language"),
                extractProcessTag(process, "process.runtime.name")
        );

        String exceptionType = extractExceptionType(rootEvent);
        String rawErrorMessage = extractErrorMessage(rootEvent);
        String rawStackTrace = extractStackTrace(rootEvent);

        String fingerprint = fingerprintGenerator.generate(
                serviceName,
                rootSpan.operationName(),
                exceptionType,
                rawStackTrace,
                rawErrorMessage
        );

        ErrorIncidentMessage.ErrorDetails errorDetails = new ErrorIncidentMessage.ErrorDetails(
                exceptionType,
                truncate(rawErrorMessage, MAX_TEXT_LENGTH),
                truncate(rawStackTrace, MAX_STACK_TRACE_LENGTH),
                extractHttpStatusCode(rootEvent),
                extractLongTag(rootEvent, "rpc.grpc.status_code")
        );

        ErrorIncidentMessage.RootCauseSpan rootCauseSpan = new ErrorIncidentMessage.RootCauseSpan(
                rootSpan.spanID(),
                serviceName,
                serviceVersion,
                language,
                rootSpan.operationName(),
                extractStringTag(rootEvent, "span.kind"),
                rootSpan.duration(),
                errorDetails,
                extractCodeLocation(rootEvent),
                extractHttpContext(rootEvent),
                extractRpcContext(rootEvent),
                extractDbContext(rootEvent),
                extractBusinessAttributes(rootEvent),
                extractSpanLogs(rootEvent)
        );

        List<ErrorIncidentMessage.CascadeSpan> cascadeSpans = incident.cascade().stream()
                .filter(e -> e != null && e.span() != null)
                .map(this::toCascadeSpan)
                .toList();

        return new ErrorIncidentMessage(
                ErrorIncidentMessage.CURRENT_SCHEMA_VERSION,
                incident.traceId(),
                resolveOccurredAt(rootEvent),
                fingerprint,
                rootCauseSpan,
                cascadeSpans
        );
    }

    private ErrorIncidentMessage.CascadeSpan toCascadeSpan(ErrorEvent event) {
        ErrorEvent.Span span = event.span();
        ErrorEvent.Process process = resolveProcess(event);
        return new ErrorIncidentMessage.CascadeSpan(
                span.spanID(),
                resolveServiceName(event, process),
                span.operationName(),
                extractStringTag(event, "span.kind"),
                truncate(extractErrorMessage(event), MAX_TEXT_LENGTH),
                extractHttpStatusCode(event),
                extractLongTag(event, "rpc.grpc.status_code")
        );
    }

    private ErrorIncidentMessage.CodeLocation extractCodeLocation(ErrorEvent event) {
        String filePath = firstNonBlank(
                extractStringTag(event, "code.filepath"),
                extractStringTag(event, "code.file.path")
        );
        Long lineNumber = extractLongTag(event, "code.lineno");
        if (lineNumber == null) {
            lineNumber = extractLongTag(event, "code.line.number");
        }
        String functionName = firstNonBlank(
                extractStringTag(event, "code.function"),
                extractStringTag(event, "code.function.name")
        );
        if (filePath == null && lineNumber == null && functionName == null) {
            return null;
        }
        return new ErrorIncidentMessage.CodeLocation(filePath, lineNumber, functionName);
    }

    private ErrorIncidentMessage.HttpContext extractHttpContext(ErrorEvent event) {
        String method = firstNonBlank(
                extractStringTag(event, "http.method"),
                extractStringTag(event, "http.request.method")
        );
        String url = firstNonBlank(
                extractStringTag(event, "http.url"),
                extractStringTag(event, "url.full"),
                extractStringTag(event, "http.target"),
                extractStringTag(event, "url.path")
        );
        String route = extractStringTag(event, "http.route");
        if (method == null && url == null && route == null) {
            return null;
        }
        return new ErrorIncidentMessage.HttpContext(method, truncate(url, MAX_TEXT_LENGTH), route);
    }

    private ErrorIncidentMessage.RpcContext extractRpcContext(ErrorEvent event) {
        String system = extractStringTag(event, "rpc.system");
        String service = extractStringTag(event, "rpc.service");
        String method = extractStringTag(event, "rpc.method");
        if (system == null && service == null && method == null) {
            return null;
        }
        return new ErrorIncidentMessage.RpcContext(system, service, method);
    }

    private ErrorIncidentMessage.DbContext extractDbContext(ErrorEvent event) {
        String system = extractStringTag(event, "db.system");
        String operation = firstNonBlank(
                extractStringTag(event, "db.operation"),
                extractStringTag(event, "db.operation.name")
        );
        String statement = firstNonBlank(
                extractStringTag(event, "db.statement"),
                extractStringTag(event, "db.query.text")
        );
        if (system == null && operation == null && statement == null) {
            return null;
        }
        return new ErrorIncidentMessage.DbContext(system, operation, truncate(statement, MAX_TEXT_LENGTH));
    }

    private Map<String, Object> extractBusinessAttributes(ErrorEvent event) {
        if (event.span() == null || event.span().tags() == null || event.span().tags().isEmpty()) {
            return Map.of();
        }
        Map<String, Object> attributes = new LinkedHashMap<>();
        for (ErrorEvent.JaegerTag tag : event.span().tags()) {
            if (tag == null || tag.key() == null || tag.key().isBlank() || tag.value() == null) {
                continue;
            }
            if (isIgnoredAttribute(tag.key())) {
                continue;
            }
            Object value = tag.value() instanceof String str
                    ? truncate(str, MAX_TEXT_LENGTH)
                    : tag.value();
            attributes.put(tag.key(), value);
        }
        return Collections.unmodifiableMap(attributes);
    }

    private List<ErrorIncidentMessage.SpanLogEntry> extractSpanLogs(ErrorEvent event) {
        if (event.span() == null || event.span().logs() == null || event.span().logs().isEmpty()) {
            return List.of();
        }
        List<ErrorIncidentMessage.SpanLogEntry> entries = new ArrayList<>();
        for (ErrorEvent.Span.SpanLog log : event.span().logs()) {
            if (log == null || log.fields() == null || log.fields().isEmpty()) {
                continue;
            }
            String eventName = null;
            Map<String, Object> fields = new LinkedHashMap<>();
            for (ErrorEvent.JaegerTag field : log.fields()) {
                if (field == null || field.key() == null || field.value() == null) {
                    continue;
                }
                if ("event".equalsIgnoreCase(field.key())) {
                    eventName = asNonBlankString(field.value());
                    continue;
                }
                if (isStackTraceKey(field.key())) {
                    continue;
                }
                Object value = field.value() instanceof String str
                        ? truncate(str, MAX_TEXT_LENGTH)
                        : field.value();
                fields.put(field.key(), value);
            }
            entries.add(new ErrorIncidentMessage.SpanLogEntry(
                    microsToInstant(log.timestamp()),
                    eventName,
                    Collections.unmodifiableMap(fields)
            ));
        }
        return List.copyOf(entries);
    }

    private boolean isIgnoredAttribute(String key) {
        if (IGNORED_ATTRIBUTE_KEYS.contains(key)) {
            return true;
        }
        for (String prefix : IGNORED_ATTRIBUTE_PREFIXES) {
            if (key.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    private boolean isStackTraceKey(String key) {
        for (String stackKey : STACK_TRACE_KEYS) {
            if (stackKey.equalsIgnoreCase(key)) {
                return true;
            }
        }
        return false;
    }

    private ErrorEvent.Process resolveProcess(ErrorEvent event) {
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
                    return processes.get(index);
                }
            } catch (NumberFormatException ignored) {
                // Fall back to first available process below
            }
        }
        for (ErrorEvent.Process process : processes) {
            if (process != null) {
                return process;
            }
        }
        return null;
    }

    private String resolveServiceName(ErrorEvent event, ErrorEvent.Process process) {
        String tagService = extractStringTag(event, "service.name");
        if (tagService != null) {
            return tagService;
        }
        if (process != null && process.serviceName() != null && !process.serviceName().isBlank()) {
            return process.serviceName().trim();
        }
        return null;
    }

    private String extractProcessTag(ErrorEvent.Process process, String key) {
        if (process == null || process.tags() == null) {
            return null;
        }
        for (ErrorEvent.JaegerTag tag : process.tags()) {
            if (tag != null && key.equals(tag.key())) {
                return asNonBlankString(tag.value());
            }
        }
        return null;
    }

    private Instant resolveOccurredAt(ErrorEvent event) {
        if (event.span() != null && event.span().startTime() > 0L) {
            return microsToInstant(event.span().startTime());
        }
        return Instant.now();
    }

    private Instant microsToInstant(long micros) {
        if (micros <= 0L) {
            return null;
        }
        long epochSeconds = Math.floorDiv(micros, 1_000_000L);
        long nanos = Math.floorMod(micros, 1_000_000L) * 1_000L;
        return Instant.ofEpochSecond(epochSeconds, nanos);
    }

    private Long extractHttpStatusCode(ErrorEvent event) {
        Long legacy = extractLongTag(event, "http.status_code");
        return legacy != null ? legacy : extractLongTag(event, "http.response.status_code");
    }

    private String extractExceptionType(ErrorEvent event) {
        String fromLogs = extractFirstLogField(event, EXCEPTION_TYPE_LOG_KEYS);
        return fromLogs != null ? fromLogs : extractFirstTag(event, EXCEPTION_TYPE_TAG_KEYS);
    }

    private String extractErrorMessage(ErrorEvent event) {
        String fromLogs = extractFirstLogField(event, ERROR_MESSAGE_LOG_KEYS);
        return fromLogs != null ? fromLogs : extractFirstTag(event, ERROR_MESSAGE_TAG_KEYS);
    }

    private String extractStackTrace(ErrorEvent event) {
        String fromLogs = extractFirstLogField(event, STACK_TRACE_KEYS);
        return fromLogs != null ? fromLogs : extractFirstTag(event, STACK_TRACE_KEYS);
    }

    private String extractStringTag(ErrorEvent event, String key) {
        return asNonBlankString(findTagValue(event, key));
    }

    private Long extractLongTag(ErrorEvent event, String key) {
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

    private String extractFirstLogField(ErrorEvent event, List<String> candidateKeys) {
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

    private String extractFirstTag(ErrorEvent event, List<String> candidateKeys) {
        for (String key : candidateKeys) {
            String value = asNonBlankString(findTagValue(event, key));
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    private Object findTagValue(ErrorEvent event, String key) {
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

    private String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return null;
    }

    private String asNonBlankString(Object value) {
        if (value == null) {
            return null;
        }
        String text = String.valueOf(value).trim();
        return text.isEmpty() ? null : text;
    }

    private String truncate(String value, int maxLength) {
        if (value == null || value.length() <= maxLength) {
            return value;
        }
        int keepLength = Math.max(0, maxLength - TRUNCATED_SUFFIX.length());
        return value.substring(0, keepLength) + TRUNCATED_SUFFIX;
    }
}
