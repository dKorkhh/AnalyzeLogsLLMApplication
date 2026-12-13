package org.example.errorcollector.filter;

import org.example.errorcollector.dto.ErrorEvent;
import org.example.errorcollector.mapper.ErrorEventMapper;
import org.example.errorcollector.parser.JaegerTraceParser;
import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class GraphTraceErrorFilterTest {

    private final SpanClassifier spanClassifier = new SpanClassifier();
    private final TraceGraphBuilder traceGraphBuilder = new TraceGraphBuilder(spanClassifier);
    private final GraphTraceErrorFilter filter = new GraphTraceErrorFilter(spanClassifier, traceGraphBuilder);

    @Test
    void filter_shouldReturnEmptyListForNullOrEmptyInput() {
        assertThat(filter.filter(null)).isEmpty();
        assertThat(filter.filter(List.of())).isEmpty();
    }

    @Test
    void filter_shouldDropInfoSpansAndKeepEntireCascadeWithRootCauseFirst() {
        ErrorEvent proxy500 = event("t1", "s1", null, "ingress", "p1", 1000, 500,
                List.of(tag("component", "proxy"), tag("http.status_code", "500"), tag("response_flags", "-"), tag("error", true)),
                List.of());
        ErrorEvent infoAuth = event("t1", "s-auth", "s1", "verify-jwt", "p2", 1010, 20,
                List.of(tag("http.status_code", "200")), List.of());
        ErrorEvent frontend500 = event("t1", "s2", "s1", "POST /checkout", "p2", 1050, 400,
                List.of(tag("span.kind", "server"), tag("http.status_code", 500L), tag("error", true), tag("otel.status_code", "ERROR")),
                List.of());
        ErrorEvent paymentRootCause = event("t1", "s3", "s2", "PaymentService/Charge", "p3", 1100, 200,
                List.of(tag("span.kind", "server"), tag("rpc.grpc.status_code", 2L), tag("error", true),
                        tag("otel.status_code", "ERROR"), tag("otel.status_description", "Invalid token")),
                List.of(exceptionLog("InvalidTokenException", "Invalid token")));

        List<ErrorEvent> result = filter.filter(List.of(proxy500, infoAuth, frontend500, paymentRootCause));

        assertThat(result).extracting(e -> e.span().spanID())
                .containsExactly("s3", "s2", "s1");
    }

    @Test
    void filter_shouldDropRecoveredTransientRetriesAndTheirSubtrees() {
        ErrorEvent parentOk = event("t2", "root", null, "GET /orders", "p1", 1000, 1000,
                List.of(tag("http.status_code", 200L)), List.of());

        // Attempt 1 failed (with a child error span), Attempt 2 succeeded sequentially
        ErrorEvent attempt1 = event("t2", "att-1", "root", "OrderClient/Fetch", "p1", 1050, 200,
                List.of(tag("span.kind", "client"), tag("http.url", "http://orders/1"), tag("error", true), tag("http.status_code", 500L)),
                List.of());
        ErrorEvent attempt1Child = event("t2", "att-1-child", "att-1", "OrderService/Fetch", "p2", 1060, 180,
                List.of(tag("span.kind", "server"), tag("error", true), tag("http.status_code", 500L)),
                List.of(exceptionLog("TransientDbError", "deadlock")));
        ErrorEvent attempt2Success = event("t2", "att-2", "root", "OrderClient/Fetch", "p1", 1300, 150,
                List.of(tag("span.kind", "client"), tag("http.url", "http://orders/1"), tag("http.status_code", 200L)),
                List.of());

        List<ErrorEvent> result = filter.filter(List.of(parentOk, attempt1, attempt1Child, attempt2Success));

        assertThat(result).isEmpty();
    }

    @Test
    void filter_shouldNotConfuseParallelCallsWithRetries() {
        ErrorEvent parentErr = event("t3", "root", null, "GET /dashboard", "p1", 1000, 500,
                List.of(tag("http.status_code", 500L), tag("error", true)), List.of());

        // Two overlapping parallel calls to the same operation: one fails, one succeeds
        ErrorEvent parallelFail = event("t3", "p-fail", "root", "Catalog/GetItem", "p1", 1050, 300,
                List.of(tag("span.kind", "client"), tag("http.url", "http://catalog/1"), tag("error", true), tag("http.status_code", 500L)),
                List.of(exceptionLog("IllegalStateException", "corrupt item")));
        ErrorEvent parallelOk = event("t3", "p-ok", "root", "Catalog/GetItem", "p1", 1060, 280,
                List.of(tag("span.kind", "client"), tag("http.url", "http://catalog/2"), tag("http.status_code", 200L)),
                List.of());

        List<ErrorEvent> result = filter.filter(List.of(parentErr, parallelFail, parallelOk));

        assertThat(result).extracting(e -> e.span().spanID())
                .containsExactly("p-fail", "root");
    }

    @Test
    void filter_shouldDeduplicateRepeatedUnrecoveredRetryAttemptsKeepingFinalAttempt() {
        ErrorEvent parentErr = event("t4", "root", null, "POST /pay", "p1", 1000, 900,
                List.of(tag("http.status_code", 500L), tag("error", true)), List.of());
        ErrorEvent retry1 = event("t4", "r1", "root", "PayClient/Charge", "p1", 1050, 200,
                List.of(tag("span.kind", "client"), tag("error", true), tag("http.status_code", 500L)),
                List.of(exceptionLog("PaymentException", "declined")));
        ErrorEvent retry2 = event("t4", "r2", "root", "PayClient/Charge", "p1", 1300, 200,
                List.of(tag("span.kind", "client"), tag("error", true), tag("http.status_code", 500L)),
                List.of(exceptionLog("PaymentException", "declined")));
        ErrorEvent retry3 = event("t4", "r3", "root", "PayClient/Charge", "p1", 1550, 200,
                List.of(tag("span.kind", "client"), tag("error", true), tag("http.status_code", 500L)),
                List.of(exceptionLog("PaymentException", "declined")));

        List<ErrorEvent> result = filter.filter(List.of(parentErr, retry1, retry2, retry3));

        assertThat(result).extracting(e -> e.span().spanID())
                .containsExactly("r3", "root");
    }

    @Test
    void filter_shouldFilterOutPureTimeoutAndGatewayTracesIncludingGenericWrappers() {
        ErrorEvent ingress500 = event("t5", "s1", null, "ingress", "p1", 1000, 5000,
                List.of(tag("http.status_code", "500"), tag("response_flags", "-"), tag("error", true)), List.of());
        ErrorEvent middlewareInfo = event("t5", "s2", "s1", "middleware", "p2", 1010, 4900,
                List.of(), List.of());
        ErrorEvent downstreamTimeout = event("t5", "s3", "s2", "Inventory/Reserve", "p2", 1020, 4800,
                List.of(tag("rpc.grpc.status_code", 4L), tag("error", true), tag("otel.status_description", "Deadline exceeded")),
                List.of());

        assertThat(filter.filter(List.of(ingress500, middlewareInfo, downstreamTimeout))).isEmpty();
    }

    @Test
    void filter_shouldKeepParentWithOwnRealExceptionEvenWhenChildHadGatewayError() {
        ErrorEvent parentNpe = event("t6", "s1", null, "POST /order", "p1", 1000, 500,
                List.of(tag("http.status_code", 500L), tag("error", true), tag("otel.status_code", "ERROR")),
                List.of(exceptionLog("NullPointerException", "fallback price was null")));
        ErrorEvent child503 = event("t6", "s2", "s1", "Pricing/Quote", "p1", 1050, 100,
                List.of(tag("http.status_code", 503L), tag("error", true)), List.of());

        List<ErrorEvent> result = filter.filter(List.of(parentNpe, child503));

        assertThat(result).extracting(e -> e.span().spanID())
                .containsExactly("s1");
    }

    @Test
    void filter_shouldContractEdgesAcrossIntermediateGatewayNoiseBetweenRealErrors() {
        ErrorEvent callerErr = event("t7", "s1", null, "POST /checkout", "p1", 1000, 500,
                List.of(tag("http.status_code", 500L), tag("error", true)), List.of());
        ErrorEvent proxy502 = event("t7", "s2", "s1", "envoy-egress", "p2", 1020, 400,
                List.of(tag("http.status_code", "502"), tag("response_flags", "UF"), tag("error", true)), List.of());
        ErrorEvent backendErr = event("t7", "s3", "s2", "Checkout/Submit", "p3", 1050, 300,
                List.of(tag("http.status_code", 500L), tag("error", true)),
                List.of(exceptionLog("IllegalArgumentException", "negative quantity")));

        List<ErrorEvent> result = filter.filter(List.of(callerErr, proxy502, backendErr));

        assertThat(result).extracting(e -> e.span().spanID())
                .containsExactly("s3", "s1");
    }

    @Test
    void filter_shouldHandleCyclicReferencesSafely() {
        ErrorEvent spanA = event("t8", "a", "b", "opA", "p1", 1000, 100,
                List.of(tag("error", true), tag("http.status_code", 500L)), List.of());
        ErrorEvent spanB = event("t8", "b", "a", "opB", "p1", 1010, 80,
                List.of(tag("error", true), tag("http.status_code", 500L)),
                List.of(exceptionLog("RuntimeException", "boom")));

        List<ErrorEvent> result = filter.filter(List.of(spanA, spanB));

        assertThat(result).extracting(e -> e.span().spanID())
                .containsExactlyInAnyOrder("a", "b");
    }

    @Test
    void filter_shouldDropCanceledEnvoyEgressNoiseSpans() {
        ErrorEvent canceledEgress = event("t9", "egress-1", "ingress-1", "router frontend egress", "p4",
                1796477433960154L, 15004143L,
                List.of(
                        tag("component", "proxy"),
                        tag("span.kind", "client"),
                        tag("canceled", "true"),
                        tag("http.status_code", "0"),
                        tag("response_flags", "-"),
                        tag("error", "true")
                ),
                List.of());

        assertThat(filter.filter(List.of(canceledEgress))).isEmpty();
    }

    @Test
    void filter_shouldIdentifyRealRootCausesAndKeepCascadesOnRealJaegerTracesJson() throws Exception {
        JaegerTraceParser parser = new JaegerTraceParser(
                JsonMapper.builder().build(),
                Mappers.getMapper(ErrorEventMapper.class)
        );
        String json = Files.readString(Path.of("jaeger-traces.json"));
        List<ErrorEvent> allEvents = parser.parse(json);

        List<ErrorEvent> filtered = filter.filter(allEvents);

        assertThat(allEvents).hasSize(261);
        assertThat(filtered).hasSize(14);

        List<ErrorEvent> paymentTrace = filtered.stream()
                .filter(e -> "85fc22e8fc455c2ec441e3453f4e4d07".equals(e.traceId()))
                .toList();
        assertThat(paymentTrace).hasSize(8);
        assertThat(paymentTrace.getFirst().span().spanID()).isEqualTo("da8e23bd3c03cff9");
        assertThat(paymentTrace.getFirst().span().operationName())
                .isEqualTo("grpc.oteldemo.PaymentService/Charge");

        List<ErrorEvent> catalogTrace = filtered.stream()
                .filter(e -> "7c838c73af8dc990438392c1c5a8b932".equals(e.traceId()))
                .toList();
        assertThat(catalogTrace).hasSize(6);
        assertThat(catalogTrace.getFirst().span().spanID()).isEqualTo("404b681a3000c812");
        assertThat(catalogTrace.getFirst().span().operationName())
                .isEqualTo("oteldemo.ProductCatalogService/GetProduct");
    }

    @Test
    void filterIncidents_shouldReturnSeparateIncidentsForIndependentRootCausesWithOwnCascades() {
        ErrorEvent gateway500 = event("t-multi", "gw", null, "POST /checkout", "p1", 1000, 900,
                List.of(tag("span.kind", "server"), tag("http.status_code", 500L), tag("error", true)), List.of());
        ErrorEvent paymentRoot = event("t-multi", "pay", "gw", "PaymentService/Charge", "p2", 1100, 200,
                List.of(tag("span.kind", "server"), tag("rpc.grpc.status_code", 2L), tag("error", true)),
                List.of(exceptionLog("PaymentException", "Invalid token")));
        ErrorEvent emailRoot = event("t-multi", "email", "gw", "EmailService/Send", "p3", 1400, 100,
                List.of(tag("span.kind", "server"), tag("http.status_code", 500L), tag("error", true)),
                List.of(exceptionLog("SmtpException", "SMTP rejected")));

        List<TraceIncident> incidents = filter.filterIncidents(List.of(gateway500, paymentRoot, emailRoot));

        assertThat(incidents).hasSize(2);
        assertThat(incidents).extracting(i -> i.rootCause().span().spanID())
                .containsExactly("pay", "email");
        assertThat(incidents.get(0).cascade()).extracting(e -> e.span().spanID())
                .containsExactly("gw");
        assertThat(incidents.get(1).cascade()).extracting(e -> e.span().spanID())
                .containsExactly("gw");
    }

    @Test
    void filterIncidents_shouldExtractIncidentsFromRealJaegerTracesJson() throws Exception {
        JaegerTraceParser parser = new JaegerTraceParser(
                JsonMapper.builder().build(),
                Mappers.getMapper(ErrorEventMapper.class)
        );
        String json = Files.readString(Path.of("jaeger-traces.json"));
        List<ErrorEvent> allEvents = parser.parse(json);

        List<TraceIncident> incidents = filter.filterIncidents(allEvents);

        assertThat(incidents).hasSize(2);
        TraceIncident paymentIncident = incidents.stream()
                .filter(i -> "85fc22e8fc455c2ec441e3453f4e4d07".equals(i.traceId()))
                .findFirst()
                .orElseThrow();
        assertThat(paymentIncident.rootCause().span().spanID()).isEqualTo("da8e23bd3c03cff9");
        assertThat(paymentIncident.cascade()).hasSize(7);

        TraceIncident catalogIncident = incidents.stream()
                .filter(i -> "7c838c73af8dc990438392c1c5a8b932".equals(i.traceId()))
                .findFirst()
                .orElseThrow();
        assertThat(catalogIncident.rootCause().span().spanID()).isEqualTo("404b681a3000c812");
        assertThat(catalogIncident.cascade()).hasSize(5);
    }

    private ErrorEvent event(String traceId, String spanId, String parentSpanId,
                             String operationName, String processId,
                             long startTime, long duration,
                             List<ErrorEvent.JaegerTag> tags, List<ErrorEvent.Span.SpanLog> logs) {
        List<ErrorEvent.Span.SpanReference> refs = parentSpanId == null
                ? List.of()
                : List.of(new ErrorEvent.Span.SpanReference("CHILD_OF", traceId, parentSpanId));
        ErrorEvent.Span span = new ErrorEvent.Span(spanId, operationName, processId, startTime, duration, refs, tags, logs);
        return new ErrorEvent(traceId, span, List.of());
    }

    private ErrorEvent.JaegerTag tag(String key, Object value) {
        return new ErrorEvent.JaegerTag(key, value instanceof Boolean ? "bool" : "string", value);
    }

    private ErrorEvent.Span.SpanLog exceptionLog(String type, String message) {
        return new ErrorEvent.Span.SpanLog(
                1234L,
                List.of(
                        tag("event", "exception"),
                        tag("exception.type", type),
                        tag("exception.message", message)
                )
        );
    }
}
