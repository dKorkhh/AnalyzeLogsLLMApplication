package org.example.errorcollector.mapper;

import org.example.errorcollector.dto.ErrorEvent;
import org.example.errorcollector.model.AuditStatus;
import org.example.errorcollector.model.ErrorEventEntity;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mapstruct.factory.Mappers;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(MockitoExtension.class)
class ErrorEventAuditMapperTest {

    private final ErrorEventAuditMapper mapper = Mappers.getMapper(ErrorEventAuditMapper.class);

    @Test
    void toDocument_shouldExtractOccurrenceTimeAndAuditMetadataFromErrorEvent() {
        long startTimeMicros = 1_796_290_995_349_351L;
        Instant expectedOccurredAt = Instant.ofEpochSecond(1_796_290_995L, 349_351_000L);
        Instant windowFrom = Instant.parse("2026-12-03T10:22:00Z");
        Instant windowTo = Instant.parse("2026-12-03T10:23:00Z");

        ErrorEvent.Span span = new ErrorEvent.Span(
                "span-2",
                "oteldemo.CartService/GetCart",
                "p2",
                startTimeMicros,
                6_978L,
                List.of(new ErrorEvent.Span.SpanReference("CHILD_OF", "trace-1", "span-1")),
                List.of(
                        new ErrorEvent.JaegerTag("span.kind", "string", "server"),
                        new ErrorEvent.JaegerTag("http.status_code", "int64", 500L),
                        new ErrorEvent.JaegerTag("rpc.grpc.status_code", "int64", 13L),
                        new ErrorEvent.JaegerTag("otel.status_description", "string", "Cart lookup failed")
                ),
                List.of(
                        new ErrorEvent.Span.SpanLog(
                                1_796_290_995_350_000L,
                                List.of(
                                        new ErrorEvent.JaegerTag("event", "string", "exception"),
                                        new ErrorEvent.JaegerTag("exception.type", "string", "java.lang.IllegalStateException"),
                                        new ErrorEvent.JaegerTag("exception.message", "string", "Redis connection refused"),
                                        new ErrorEvent.JaegerTag("exception.stacktrace", "string", "at CartService.getCart(...)")
                                )
                        )
                )
        );
        List<ErrorEvent.Process> processes = List.of(
                new ErrorEvent.Process("frontend", List.of()),
                new ErrorEvent.Process("cart", List.of())
        );
        ErrorEvent event = new ErrorEvent("trace-1", span, processes);

        ErrorEventEntity document = mapper.toDocument(event, windowFrom, windowTo);

        assertThat(document.getId()).isNull();
        assertThat(document.getSavedAt()).isNull();
        assertThat(document.getTraceId()).isEqualTo("trace-1");
        assertThat(document.getSpanId()).isEqualTo("span-2");
        assertThat(document.getServiceName()).isEqualTo("cart");
        assertThat(document.getProcessId()).isEqualTo("p2");
        assertThat(document.getOperationName()).isEqualTo("oteldemo.CartService/GetCart");
        assertThat(document.getSpanKind()).isEqualTo("server");
        assertThat(document.getOccurredAt()).isEqualTo(expectedOccurredAt);
        assertThat(document.getDurationMicros()).isEqualTo(6_978L);
        assertThat(document.getHttpStatusCode()).isEqualTo(500L);
        assertThat(document.getGrpcStatusCode()).isEqualTo(13L);
        assertThat(document.getExceptionType()).isEqualTo("java.lang.IllegalStateException");
        assertThat(document.getErrorMessage()).isEqualTo("Redis connection refused");
        assertThat(document.isHasStackTrace()).isTrue();
        assertThat(document.getStatus()).isEqualTo(AuditStatus.COLLECTED);
        assertThat(document.getFetchWindowFrom()).isEqualTo(windowFrom);
        assertThat(document.getFetchWindowTo()).isEqualTo(windowTo);
        assertThat(document.getErrorEvent()).isSameAs(event);
    }

    @Test
    void toDocument_shouldFallbackWhenStartTimeMissingAndUseTagOverrides() {
        ErrorEvent.Span span = new ErrorEvent.Span(
                "span-9",
                "POST /checkout",
                "unknown",
                0L,
                120L,
                List.of(),
                List.of(
                        new ErrorEvent.JaegerTag("service.name", "string", "checkout"),
                        new ErrorEvent.JaegerTag("http.response.status_code", "string", "502"),
                        new ErrorEvent.JaegerTag("error.type", "string", "CheckoutException"),
                        new ErrorEvent.JaegerTag("error.message", "string", "Payment declined")
                ),
                List.of()
        );
        ErrorEvent event = new ErrorEvent("trace-9", span, List.of());

        Instant before = Instant.now();
        ErrorEventEntity document = mapper.toDocument(event, null, null);
        Instant after = Instant.now();

        assertThat(document.getOccurredAt()).isBetween(before, after);
        assertThat(document.getServiceName()).isEqualTo("checkout");
        assertThat(document.getHttpStatusCode()).isEqualTo(502L);
        assertThat(document.getExceptionType()).isEqualTo("CheckoutException");
        assertThat(document.getErrorMessage()).isEqualTo("Payment declined");
        assertThat(document.isHasStackTrace()).isFalse();
        assertThat(document.getStatus()).isEqualTo(AuditStatus.COLLECTED);
    }
}
