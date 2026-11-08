package org.example.contracts.model;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ErrorEvent {
    @NotBlank
    private String eventId;

    @NotBlank
    private String traceId;

    @NotBlank
    private String spanId;

    @NotBlank
    private String serviceName;

    private String operationName;

    @NotNull
    private Instant timestamp;

    private String exceptionType;
    private String exceptionMessage;
    private String exceptionStackTrace;

    private Integer httpStatusCode;
    private Integer grpcStatusCode;
    private String callerService;

    private Map<String, String> tags;
}
