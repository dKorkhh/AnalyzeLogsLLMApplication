package org.example.errorcollector.dto;

import java.time.Instant;
import java.util.List;
import java.util.Map;

public record ErrorIncidentMessage(
        int schemaVersion,
        String traceId,
        Instant occurredAt,
        String fingerprint,
        RootCauseSpan rootCause,
        List<CascadeSpan> cascade
) {
    public static final int CURRENT_SCHEMA_VERSION = 1;

    public record RootCauseSpan(
            String spanId,
            String serviceName,
            String serviceVersion,
            String language,
            String operationName,
            String spanKind,
            long durationMicros,
            ErrorDetails error,
            CodeLocation codeLocation,
            HttpContext http,
            RpcContext rpc,
            DbContext db,
            Map<String, Object> attributes,
            List<SpanLogEntry> logs
    ) {
    }

    public record ErrorDetails(
            String exceptionType,
            String message,
            String stackTrace,
            Long httpStatusCode,
            Long grpcStatusCode
    ) {
    }

    public record CodeLocation(
            String filePath,
            Long lineNumber,
            String functionName
    ) {
    }

    public record HttpContext(
            String method,
            String url,
            String route
    ) {
    }

    public record RpcContext(
            String system,
            String service,
            String method
    ) {
    }

    public record DbContext(
            String system,
            String operation,
            String statement
    ) {
    }

    public record SpanLogEntry(
            Instant timestamp,
            String event,
            Map<String, Object> fields
    ) {
    }

    public record CascadeSpan(
            String spanId,
            String serviceName,
            String operationName,
            String spanKind,
            String errorMessage,
            Long httpStatusCode,
            Long grpcStatusCode
    ) {
    }
}
