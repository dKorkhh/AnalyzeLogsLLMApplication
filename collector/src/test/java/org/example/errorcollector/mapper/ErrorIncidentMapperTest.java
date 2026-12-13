package org.example.errorcollector.mapper;

import org.example.errorcollector.dto.ErrorEvent;
import org.example.errorcollector.dto.ErrorIncidentMessage;
import org.example.errorcollector.filter.TraceIncident;
import org.example.errorcollector.service.IncidentFingerprintGenerator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ErrorIncidentMapperTest {

    @Mock
    private IncidentFingerprintGenerator fingerprintGenerator;

    private ErrorIncidentMapper mapper;

    @BeforeEach
    void setUp() {
        mapper = new ErrorIncidentMapper(fingerprintGenerator);
    }

    @Test
    void toIncidentMessage_shouldMapRootCauseContextAttributesLogsAndCascade() {
        long startTimeMicros = 1_796_290_970_114_461L;
        Instant expectedOccurredAt = Instant.ofEpochSecond(1_796_290_970L, 114_461_000L);
        String stackTrace = "Error: Invalid token\n    at module.exports.charge (/usr/src/app/charge.js:21:11)";

        List<ErrorEvent.Process> processes = List.of(
                new ErrorEvent.Process("frontend", List.of(
                        tag("service.version", "2.0.2"),
                        tag("telemetry.sdk.language", "nodejs")
                )),
                new ErrorEvent.Process("payment", List.of(
                        tag("service.version", "2.0.2"),
                        tag("telemetry.sdk.language", "nodejs"),
                        tag("host.name", "payment-pod-1")
                ))
        );

        ErrorEvent.Span rootSpan = new ErrorEvent.Span(
                "span-root",
                "grpc.oteldemo.PaymentService/Charge",
                "p2",
                startTimeMicros,
                4_500L,
                List.of(new ErrorEvent.Span.SpanReference("CHILD_OF", "trace-1", "span-fe")),
                List.of(
                        tag("span.kind", "server"),
                        tag("rpc.system", "grpc"),
                        tag("rpc.service", "oteldemo.PaymentService"),
                        tag("rpc.method", "Charge"),
                        tag("rpc.grpc.status_code", 2L),
                        tag("code.filepath", "/usr/src/app/charge.js"),
                        tag("code.lineno", 21L),
                        tag("code.function", "charge"),
                        tag("app.loyalty.level", "gold"),
                        tag("app.payment.amount", 408.18),
                        tag("messaging.system", "kafka"),
                        // Noisy infra tags that must be excluded from attributes
                        tag("net.peer.port", 37030L),
                        tag("otel.library.name", "@opentelemetry/instrumentation-grpc"),
                        tag("internal.span.format", "otlp"),
                        tag("component", "grpc"),
                        tag("error", true)
                ),
                List.of(
                        new ErrorEvent.Span.SpanLog(
                                startTimeMicros,
                                List.of(
                                        tag("event", "exception"),
                                        tag("exception.type", "Error"),
                                        tag("exception.message", "Payment request failed. Invalid token."),
                                        tag("exception.stacktrace", stackTrace)
                                )
                        )
                )
        );

        ErrorEvent.Span cascadeSpan = new ErrorEvent.Span(
                "span-fe",
                "POST /api/checkout",
                "p1",
                startTimeMicros - 1000L,
                9_000L,
                List.of(),
                List.of(
                        tag("span.kind", "server"),
                        tag("http.status_code", 500L),
                        tag("otel.status_description", "13 INTERNAL: failed to charge card")
                ),
                List.of()
        );

        ErrorEvent rootEvent = new ErrorEvent("trace-1", rootSpan, processes);
        ErrorEvent cascadeEvent = new ErrorEvent("trace-1", cascadeSpan, processes);
        TraceIncident incident = new TraceIncident("trace-1", rootEvent, List.of(cascadeEvent));

        when(fingerprintGenerator.generate(
                "payment",
                "grpc.oteldemo.PaymentService/Charge",
                "Error",
                stackTrace,
                "Payment request failed. Invalid token."
        )).thenReturn("fp-abc123");

        ErrorIncidentMessage message = mapper.toIncidentMessage(incident);

        assertThat(message.schemaVersion()).isEqualTo(ErrorIncidentMessage.CURRENT_SCHEMA_VERSION);
        assertThat(message.traceId()).isEqualTo("trace-1");
        assertThat(message.occurredAt()).isEqualTo(expectedOccurredAt);
        assertThat(message.fingerprint()).isEqualTo("fp-abc123");

        ErrorIncidentMessage.RootCauseSpan rc = message.rootCause();
        assertThat(rc.spanId()).isEqualTo("span-root");
        assertThat(rc.serviceName()).isEqualTo("payment");
        assertThat(rc.serviceVersion()).isEqualTo("2.0.2");
        assertThat(rc.language()).isEqualTo("nodejs");
        assertThat(rc.operationName()).isEqualTo("grpc.oteldemo.PaymentService/Charge");
        assertThat(rc.spanKind()).isEqualTo("server");
        assertThat(rc.durationMicros()).isEqualTo(4_500L);

        assertThat(rc.error().exceptionType()).isEqualTo("Error");
        assertThat(rc.error().message()).isEqualTo("Payment request failed. Invalid token.");
        assertThat(rc.error().stackTrace()).isEqualTo(stackTrace);
        assertThat(rc.error().httpStatusCode()).isNull();
        assertThat(rc.error().grpcStatusCode()).isEqualTo(2L);

        assertThat(rc.codeLocation()).isEqualTo(
                new ErrorIncidentMessage.CodeLocation("/usr/src/app/charge.js", 21L, "charge"));
        assertThat(rc.http()).isNull();
        assertThat(rc.rpc()).isEqualTo(
                new ErrorIncidentMessage.RpcContext("grpc", "oteldemo.PaymentService", "Charge"));
        assertThat(rc.db()).isNull();

        assertThat(rc.attributes())
                .containsEntry("app.loyalty.level", "gold")
                .containsEntry("app.payment.amount", 408.18)
                .containsEntry("messaging.system", "kafka")
                .doesNotContainKeys("net.peer.port", "otel.library.name", "internal.span.format", "component", "error", "span.kind");

        assertThat(rc.logs()).hasSize(1);
        assertThat(rc.logs().getFirst().event()).isEqualTo("exception");
        assertThat(rc.logs().getFirst().timestamp()).isEqualTo(expectedOccurredAt);
        assertThat(rc.logs().getFirst().fields())
                .containsEntry("exception.type", "Error")
                .containsEntry("exception.message", "Payment request failed. Invalid token.")
                .doesNotContainKey("exception.stacktrace");

        assertThat(message.cascade()).hasSize(1);
        ErrorIncidentMessage.CascadeSpan cascade = message.cascade().getFirst();
        assertThat(cascade.spanId()).isEqualTo("span-fe");
        assertThat(cascade.serviceName()).isEqualTo("frontend");
        assertThat(cascade.operationName()).isEqualTo("POST /api/checkout");
        assertThat(cascade.errorMessage()).isEqualTo("13 INTERNAL: failed to charge card");
        assertThat(cascade.httpStatusCode()).isEqualTo(500L);

        verify(fingerprintGenerator).generate(
                "payment",
                "grpc.oteldemo.PaymentService/Charge",
                "Error",
                stackTrace,
                "Payment request failed. Invalid token."
        );
    }

    @Test
    void toIncidentMessage_shouldMapHttpDbAndTruncateOversizedStackTrace() {
        String oversizedStack = "a".repeat(ErrorIncidentMapper.MAX_STACK_TRACE_LENGTH + 500);
        ErrorEvent.Span span = new ErrorEvent.Span(
                "span-db",
                "GET /api/cart",
                "p1",
                1_796_290_995_000_000L,
                100L,
                List.of(),
                List.of(
                        tag("http.method", "GET"),
                        tag("http.url", "http://cart/api/cart"),
                        tag("http.route", "/api/cart"),
                        tag("http.status_code", "500"),
                        tag("db.system", "redis"),
                        tag("db.operation", "HGET"),
                        tag("db.statement", "HGET user-1 cart"),
                        tag("exception.stacktrace", oversizedStack)
                ),
                List.of()
        );
        ErrorEvent event = new ErrorEvent(
                "trace-2",
                span,
                List.of(new ErrorEvent.Process("cart", List.of(tag("process.runtime.name", "dotnet"))))
        );

        when(fingerprintGenerator.generate("cart", "GET /api/cart", null, oversizedStack, null))
                .thenReturn("fp-db");

        ErrorIncidentMessage message = mapper.toIncidentMessage(new TraceIncident("trace-2", event, List.of()));

        assertThat(message.rootCause().language()).isEqualTo("dotnet");
        assertThat(message.rootCause().http()).isEqualTo(
                new ErrorIncidentMessage.HttpContext("GET", "http://cart/api/cart", "/api/cart"));
        assertThat(message.rootCause().db()).isEqualTo(
                new ErrorIncidentMessage.DbContext("redis", "HGET", "HGET user-1 cart"));
        assertThat(message.rootCause().codeLocation()).isNull();
        assertThat(message.rootCause().rpc()).isNull();
        assertThat(message.rootCause().error().stackTrace())
                .hasSize(ErrorIncidentMapper.MAX_STACK_TRACE_LENGTH)
                .endsWith("... [truncated]");
    }

    @Test
    void toIncidentMessage_whenIncidentOrRootSpanIsNull_shouldThrowIllegalArgumentException() {
        assertThatThrownBy(() -> mapper.toIncidentMessage(null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> mapper.toIncidentMessage(new TraceIncident("t1", null, List.of())))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private ErrorEvent.JaegerTag tag(String key, Object value) {
        return new ErrorEvent.JaegerTag(key, "string", value);
    }
}
