package org.example.errorcollector.adapter;

import org.example.errorcollector.config.JaegerProperties;
import org.example.errorcollector.dto.ErrorEvent;
import org.example.errorcollector.exception.JaegerConnectionException;
import org.example.errorcollector.parser.JaegerTraceParser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

@ExtendWith(MockitoExtension.class)
class JaegerTraceAdapterTest {

    private static final String BASE_URL = "http://localhost:8080/jaeger/ui/api";

    @Mock
    private JaegerTraceParser jaegerTraceParser;

    private MockRestServiceServer mockServer;
    private JaegerTraceAdapter adapter;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        mockServer = MockRestServiceServer.bindTo(builder).build();

        JaegerProperties properties = new JaegerProperties(
                BASE_URL,
                100,
                List.of("jaeger", "load-generator", "jaeger-all-in-one")
        );
        ObjectMapper objectMapper = JsonMapper.builder().build();
        JaegerTraceClient jaegerTraceClient = new JaegerTraceClient(builder.build(), properties);
        adapter = new JaegerTraceAdapter(jaegerTraceClient, properties, jaegerTraceParser, objectMapper);
    }

    @Test
    void fetchServices_shouldReturnNonExcludedServices() {
        String servicesJson = """
                ["frontend", "cart", "jaeger", "load-generator", "payment", "jaeger-all-in-one"]
                """;
        mockServer.expect(requestTo(BASE_URL + "/v3/services"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(servicesJson, MediaType.APPLICATION_JSON));

        List<String> services = adapter.fetchServices();

        mockServer.verify();
        assertThat(services).containsExactly("frontend", "cart", "payment");
    }

    @Test
    void fetchServices_shouldReturnEmptyListWhenBodyIsBlank() {
        mockServer.expect(requestTo(BASE_URL + "/v3/services"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("", MediaType.APPLICATION_JSON));

        List<String> services = adapter.fetchServices();

        mockServer.verify();
        assertThat(services).isEmpty();
    }

    @Test
    void fetchServices_shouldThrowJaegerConnectionExceptionOnServerError() {
        mockServer.expect(requestTo(BASE_URL + "/v3/services"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withServerError());

        assertThatThrownBy(() -> adapter.fetchServices())
                .isInstanceOf(JaegerConnectionException.class)
                .hasMessageContaining("Failed to fetch services from Jaeger");
        mockServer.verify();
    }

    @Test
    void fetchTraces_shouldFetchSummariesThenFullTracesById() {
        Instant from = Instant.parse("2026-12-03T18:29:25.393Z");
        Instant to = Instant.parse("2026-12-03T19:29:25.393Z");
        String summariesJson = """
                {
                  "summaries": [
                    { "traceId": "trace-1", "rootServiceName": "frontend", "spanCount": 2 },
                    { "traceId": "trace-2", "rootServiceName": "frontend", "spanCount": 1 }
                  ]
                }
                """;
        String rawTrace1Json = "{\"data\":[{\"traceID\":\"trace-1\"}]}";
        String rawTrace2Json = "{\"data\":[{\"traceID\":\"trace-2\"}]}";
        ErrorEvent event1 = createEvent("trace-1", "span-1");
        ErrorEvent event2 = createEvent("trace-2", "span-2");

        String expectedSummariesUrl = BASE_URL
                + "/v3/trace-summaries?query.serviceName=frontend"
                + "&query.startTimeMin=2026-12-03T18%3A29%3A25.393Z"
                + "&query.startTimeMax=2026-12-03T19%3A29%3A25.393Z"
                + "&query.searchDepth=100";
        mockServer.expect(requestTo(expectedSummariesUrl))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(summariesJson, MediaType.APPLICATION_JSON));
        mockServer.expect(requestTo(BASE_URL + "/traces/trace-1"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(rawTrace1Json, MediaType.APPLICATION_JSON));
        mockServer.expect(requestTo(BASE_URL + "/traces/trace-2"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(rawTrace2Json, MediaType.APPLICATION_JSON));

        when(jaegerTraceParser.parse(rawTrace1Json)).thenReturn(List.of(event1));
        when(jaegerTraceParser.parse(rawTrace2Json)).thenReturn(List.of(event2));

        List<ErrorEvent> events = adapter.fetchTraces("frontend", from, to);

        mockServer.verify();
        verify(jaegerTraceParser).parse(rawTrace1Json);
        verify(jaegerTraceParser).parse(rawTrace2Json);
        assertThat(events).containsExactly(event1, event2);
    }

    @Test
    void fetchTraces_shouldReturnEmptyListWhenSummariesAreEmpty() {
        Instant from = Instant.parse("2026-12-03T18:29:25.393Z");
        Instant to = Instant.parse("2026-12-03T19:29:25.393Z");
        String expectedSummariesUrl = BASE_URL
                + "/v3/trace-summaries?query.serviceName=frontend"
                + "&query.startTimeMin=2026-12-03T18%3A29%3A25.393Z"
                + "&query.startTimeMax=2026-12-03T19%3A29%3A25.393Z"
                + "&query.searchDepth=100";

        mockServer.expect(requestTo(expectedSummariesUrl))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"summaries\":[]}", MediaType.APPLICATION_JSON));

        List<ErrorEvent> events = adapter.fetchTraces("frontend", from, to);

        mockServer.verify();
        assertThat(events).isEmpty();
    }

    @Test
    void fetchTraces_shouldThrowJaegerConnectionExceptionOnSummariesError() {
        Instant from = Instant.parse("2026-12-03T18:29:25.393Z");
        Instant to = Instant.parse("2026-12-03T19:29:25.393Z");
        String expectedUrl = BASE_URL
                + "/v3/trace-summaries?query.serviceName=cart"
                + "&query.startTimeMin=2026-12-03T18%3A29%3A25.393Z"
                + "&query.startTimeMax=2026-12-03T19%3A29%3A25.393Z"
                + "&query.searchDepth=100";

        mockServer.expect(requestTo(expectedUrl))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withServerError());

        assertThatThrownBy(() -> adapter.fetchTraces("cart", from, to))
                .isInstanceOf(JaegerConnectionException.class)
                .hasMessageContaining("cart");
        mockServer.verify();
    }

    @Test
    void fetchTraces_shouldThrowJaegerConnectionExceptionOnTraceDetailError() {
        Instant from = Instant.parse("2026-12-03T18:29:25.393Z");
        Instant to = Instant.parse("2026-12-03T19:29:25.393Z");
        String expectedUrl = BASE_URL
                + "/v3/trace-summaries?query.serviceName=cart"
                + "&query.startTimeMin=2026-12-03T18%3A29%3A25.393Z"
                + "&query.startTimeMax=2026-12-03T19%3A29%3A25.393Z"
                + "&query.searchDepth=100";

        mockServer.expect(requestTo(expectedUrl))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"summaries\":[{\"traceId\":\"trace-err\"}]}", MediaType.APPLICATION_JSON));
        mockServer.expect(requestTo(BASE_URL + "/traces/trace-err"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withServerError());

        assertThatThrownBy(() -> adapter.fetchTraces("cart", from, to))
                .isInstanceOf(JaegerConnectionException.class)
                .hasMessageContaining("trace-err");
        mockServer.verify();
    }

    @Test
    void fetchTraces_shouldRejectInvalidArguments() {
        Instant now = Instant.now();

        assertThatThrownBy(() -> adapter.fetchTraces(" ", now, now))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> adapter.fetchTraces("frontend", null, now))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> adapter.fetchTraces("frontend", now, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> adapter.fetchAllTraces(null, now))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> adapter.fetchAllTraces(now, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void fetchAllTraces_shouldDeduplicateTraceIdsAcrossServicesBeforeFetchingFullTraces() {
        Instant from = Instant.parse("2026-12-03T18:29:25.393Z");
        Instant to = Instant.parse("2026-12-03T19:29:25.393Z");

        mockServer.expect(requestTo(BASE_URL + "/v3/services"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("[\"frontend\",\"cart\",\"jaeger\"]", MediaType.APPLICATION_JSON));
        mockServer.expect(requestTo(BASE_URL
                        + "/v3/trace-summaries?query.serviceName=frontend"
                        + "&query.startTimeMin=2026-12-03T18%3A29%3A25.393Z"
                        + "&query.startTimeMax=2026-12-03T19%3A29%3A25.393Z"
                        + "&query.searchDepth=100"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(
                        "{\"summaries\":[{\"traceId\":\"trace-1\"},{\"traceId\":\"trace-2\"}]}",
                        MediaType.APPLICATION_JSON));
        mockServer.expect(requestTo(BASE_URL
                        + "/v3/trace-summaries?query.serviceName=cart"
                        + "&query.startTimeMin=2026-12-03T18%3A29%3A25.393Z"
                        + "&query.startTimeMax=2026-12-03T19%3A29%3A25.393Z"
                        + "&query.searchDepth=100"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(
                        "{\"summaries\":[{\"traceId\":\"trace-1\"},{\"traceId\":\"trace-3\"}]}",
                        MediaType.APPLICATION_JSON));

        mockServer.expect(requestTo(BASE_URL + "/traces/trace-1"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"data\":[\"t1\"]}", MediaType.APPLICATION_JSON));
        mockServer.expect(requestTo(BASE_URL + "/traces/trace-2"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"data\":[\"t2\"]}", MediaType.APPLICATION_JSON));
        mockServer.expect(requestTo(BASE_URL + "/traces/trace-3"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"data\":[\"t3\"]}", MediaType.APPLICATION_JSON));

        ErrorEvent sharedEvent = createEvent("trace-1", "span-1");
        ErrorEvent frontendOnlyEvent = createEvent("trace-2", "span-2");
        ErrorEvent cartOnlyEvent = createEvent("trace-3", "span-3");

        when(jaegerTraceParser.parse("{\"data\":[\"t1\"]}")).thenReturn(List.of(sharedEvent));
        when(jaegerTraceParser.parse("{\"data\":[\"t2\"]}")).thenReturn(List.of(frontendOnlyEvent));
        when(jaegerTraceParser.parse("{\"data\":[\"t3\"]}")).thenReturn(List.of(cartOnlyEvent));

        List<ErrorEvent> result = adapter.fetchAllTraces(from, to);

        mockServer.verify();
        assertThat(result).containsExactly(sharedEvent, frontendOnlyEvent, cartOnlyEvent);
    }

    private ErrorEvent createEvent(String traceId, String spanId) {
        ErrorEvent.Span span = new ErrorEvent.Span(
                spanId, "GET /api", "p1", 1000L, 50L, List.of(), List.of(), List.of()
        );
        return new ErrorEvent(traceId, span, List.of());
    }
}
