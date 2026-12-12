package org.example.errorcollector.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.example.errorcollector.dto.ErrorEvent;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "error_events")
@CompoundIndex(name = "idx_trace_span_unique", def = "{'traceId': 1, 'spanId': 1}", unique = true)
@CompoundIndex(name = "idx_service_occurred_at", def = "{'serviceName': 1, 'occurredAt': -1}")
public class ErrorEventEntity {

    @Id
    private String id;

    @Indexed
    private String traceId;

    @Indexed
    private String spanId;

    @Indexed
    private String serviceName;

    private String processId;

    private String operationName;

    private String spanKind;

    @Indexed
    private Instant occurredAt;

    private long durationMicros;

    private Long httpStatusCode;

    private Long grpcStatusCode;

    private String exceptionType;

    private String errorMessage;

    private boolean hasStackTrace;

    @Indexed
    private AuditStatus status;

    private Instant fetchWindowFrom;

    private Instant fetchWindowTo;

    @CreatedDate
    @Indexed
    private Instant savedAt;

    private ErrorEvent errorEvent;
}
