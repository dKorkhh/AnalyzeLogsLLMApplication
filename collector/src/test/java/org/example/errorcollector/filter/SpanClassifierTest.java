package org.example.errorcollector.filter;

import org.example.errorcollector.dto.ErrorEvent;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SpanClassifierTest {

    private final SpanClassifier classifier = new SpanClassifier();

    @Test
    void classify_shouldReturnInfoForNormalSuccessfulSpan() {
        ErrorEvent.Span span = span(
                List.of(
                        tag("http.status_code", "200"),
                        tag("response_flags", "-")
                ),
                List.of()
        );

        assertThat(classifier.classify(span)).isEqualTo(SpanClassification.INFO);
    }

    @Test
    void classify_shouldReturnErrorForProxyPassingThroughBackend500() {
        ErrorEvent.Span span = span(
                List.of(
                        tag("component", "proxy"),
                        tag("http.status_code", "500"),
                        tag("response_flags", "-"),
                        tag("error", true)
                ),
                List.of()
        );

        assertThat(classifier.classify(span)).isEqualTo(SpanClassification.ERROR);
    }

    @Test
    void classify_shouldReturnErrorForBusinessExceptionSpan() {
        ErrorEvent.Span span = span(
                List.of(
                        tag("rpc.grpc.status_code", 2L),
                        tag("error", true),
                        tag("otel.status_code", "ERROR"),
                        tag("otel.status_description", "Payment request failed. Invalid token.")
                ),
                List.of(new ErrorEvent.Span.SpanLog(
                        1000L,
                        List.of(
                                tag("event", "exception"),
                                tag("exception.type", "InvalidTokenException"),
                                tag("exception.message", "Payment request failed. Invalid token.")
                        )
                ))
        );

        assertThat(classifier.classify(span)).isEqualTo(SpanClassification.ERROR);
    }

    @Test
    void classify_shouldReturnTimeoutNoiseForTimeoutSignals() {
        ErrorEvent.Span http504 = span(List.of(tag("http.status_code", 504L), tag("error", true)), List.of());
        ErrorEvent.Span grpcDeadline = span(List.of(tag("rpc.grpc.status_code", 4L), tag("error", true)), List.of());
        ErrorEvent.Span envoyUt = span(List.of(tag("response_flags", "UT"), tag("error", true)), List.of());
        ErrorEvent.Span timeoutMsg = span(
                List.of(tag("error", true), tag("otel.status_description", "context deadline exceeded")),
                List.of()
        );

        assertThat(classifier.classify(http504)).isEqualTo(SpanClassification.TIMEOUT_NOISE);
        assertThat(classifier.classify(grpcDeadline)).isEqualTo(SpanClassification.TIMEOUT_NOISE);
        assertThat(classifier.classify(envoyUt)).isEqualTo(SpanClassification.TIMEOUT_NOISE);
        assertThat(classifier.classify(timeoutMsg)).isEqualTo(SpanClassification.TIMEOUT_NOISE);
    }

    @Test
    void classify_shouldReturnGatewayNoiseForRealGatewayAndTransportErrors() {
        ErrorEvent.Span http502 = span(List.of(tag("http.status_code", "502"), tag("error", true)), List.of());
        ErrorEvent.Span http503 = span(List.of(tag("http.status_code", 503L), tag("error", true)), List.of());
        ErrorEvent.Span grpcUnavailable = span(List.of(tag("rpc.grpc.status_code", 14L), tag("error", true)), List.of());
        ErrorEvent.Span envoyUf = span(List.of(tag("component", "proxy"), tag("response_flags", "UF"), tag("error", true)), List.of());
        ErrorEvent.Span connRefused = span(
                List.of(tag("error", true), tag("otel.status_description", "upstream connect error: connection refused")),
                List.of()
        );

        assertThat(classifier.classify(http502)).isEqualTo(SpanClassification.GATEWAY_NOISE);
        assertThat(classifier.classify(http503)).isEqualTo(SpanClassification.GATEWAY_NOISE);
        assertThat(classifier.classify(grpcUnavailable)).isEqualTo(SpanClassification.GATEWAY_NOISE);
        assertThat(classifier.classify(envoyUf)).isEqualTo(SpanClassification.GATEWAY_NOISE);
        assertThat(classifier.classify(connRefused)).isEqualTo(SpanClassification.GATEWAY_NOISE);
    }

    @Test
    void classify_shouldReturnRetryNoiseForExplicitRetryTags() {
        ErrorEvent.Span resend = span(
                List.of(tag("http.resend_count", 1L), tag("error", true), tag("http.status_code", 500L)),
                List.of()
        );
        ErrorEvent.Span envoyUrx = span(
                List.of(tag("response_flags", "URX"), tag("error", true)),
                List.of()
        );

        assertThat(classifier.classify(resend)).isEqualTo(SpanClassification.RETRY_NOISE);
        assertThat(classifier.classify(envoyUrx)).isEqualTo(SpanClassification.RETRY_NOISE);
    }

    @Test
    void classify_shouldFilterEnvoyCanceledEgressAndZeroHttpStatus() {
        ErrorEvent.Span envoyCanceledEgress = span(
                List.of(
                        tag("component", "proxy"),
                        tag("span.kind", "client"),
                        tag("canceled", "true"),
                        tag("http.status_code", "0"),
                        tag("response_flags", "-"),
                        tag("error", "true")
                ),
                List.of()
        );
        ErrorEvent.Span proxyZeroStatus = span(
                List.of(
                        tag("component", "proxy"),
                        tag("span.kind", "client"),
                        tag("http.status_code", "0"),
                        tag("response_flags", "-"),
                        tag("error", "true")
                ),
                List.of()
        );

        assertThat(classifier.classify(envoyCanceledEgress)).isEqualTo(SpanClassification.TIMEOUT_NOISE);
        assertThat(classifier.classify(proxyZeroStatus)).isEqualTo(SpanClassification.GATEWAY_NOISE);
    }

    @Test
    void classify_shouldSupportNewOtelRpcResponseStatusCodeAndGrpcErrorMessage() {
        ErrorEvent.Span rpcDeadline = span(
                List.of(tag("rpc.response.status_code", "DEADLINE_EXCEEDED"), tag("error", true)),
                List.of()
        );
        ErrorEvent.Span rpcUnavailable = span(
                List.of(tag("rpc.response.status_code", "UNAVAILABLE"), tag("error", true)),
                List.of()
        );
        ErrorEvent.Span rpcNotFound = span(
                List.of(tag("rpc.response.status_code", "NOT_FOUND"), tag("error", true),
                        tag("otel.status_description", "Product Not Found: HQTGWGPNH4")),
                List.of()
        );
        ErrorEvent.Span grpcErrMsgTimeout = span(
                List.of(tag("error", true), tag("grpc.error_message", "4 DEADLINE_EXCEEDED: upstream timeout")),
                List.of()
        );

        assertThat(classifier.classify(rpcDeadline)).isEqualTo(SpanClassification.TIMEOUT_NOISE);
        assertThat(classifier.classify(rpcUnavailable)).isEqualTo(SpanClassification.GATEWAY_NOISE);
        assertThat(classifier.classify(rpcNotFound)).isEqualTo(SpanClassification.ERROR);
        assertThat(classifier.classify(grpcErrMsgTimeout)).isEqualTo(SpanClassification.TIMEOUT_NOISE);
    }

    private ErrorEvent.Span span(List<ErrorEvent.JaegerTag> tags, List<ErrorEvent.Span.SpanLog> logs) {
        return new ErrorEvent.Span("span-1", "GET /test", "p1", 1000L, 100L, List.of(), tags, logs);
    }

    private ErrorEvent.JaegerTag tag(String key, Object value) {
        return new ErrorEvent.JaegerTag(key, value instanceof Boolean ? "bool" : "string", value);
    }
}
