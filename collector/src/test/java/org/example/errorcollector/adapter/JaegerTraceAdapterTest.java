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
        adapter = new JaegerTraceAdapter(builder.build(), properties, jaegerTraceParser, objectMapper);
    }

    @Test
    void fetchServices_shouldReturnNonExcludedServices() {
        String servicesJson = """
                {
                  "data": ["frontend", "cart", "jaeger", "load-generator", "payment", "jaeger-all-in-one"]
                }
                """;
        mockServer.expect(requestTo(BASE_URL + "/services"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(servicesJson, MediaType.APPLICATION_JSON));

        List<String> services = adapter.fetchServices();

        mockServer.verify();
        assertThat(services).containsExactly("frontend", "cart", "payment");
    }

    @Test
    void fetchServices_shouldReturnEmptyListWhenBodyIsBlank() {
        mockServer.expect(requestTo(BASE_URL + "/services"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("", MediaType.APPLICATION_JSON));

        List<String> services = adapter.fetchServices();

        mockServer.verify();
        assertThat(services).isEmpty();
    }

    @Test
    void fetchServices_shouldThrowJaegerConnectionExceptionOnServerError() {
        mockServer.expect(requestTo(BASE_URL + "/services"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withServerError());

        assertThatThrownBy(() -> adapter.fetchServices())
                .isInstanceOf(JaegerConnectionException.class)
                .hasMessageContaining("Failed to fetch services from Jaeger");
        mockServer.verify();
    }

    @Test
    void fetchTraces_shouldRequestExpectedUrlAndDelegateParsing() {
        Instant from = Instant.ofEpochSecond(1_700_000_000L, 123_000L);
        Instant to = Instant.ofEpochSecond(1_700_003_600L, 456_000L);
        String rawTracesJson = "{\"data\":[{\"traceID\":\"trace-1\"}]}";
        ErrorEvent expectedEvent = createEvent("trace-1", "span-1");

        String expectedUrl = BASE_URL + "/traces?service=frontend&start=1700000000000123&end=1700003600000456&limit=100";
        mockServer.expect(requestTo(expectedUrl))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(rawTracesJson, MediaType.APPLICATION_JSON));
        when(jaegerTraceParser.parse(rawTracesJson)).thenReturn(List.of(expectedEvent));

        List<ErrorEvent> events = adapter.fetchTraces("frontend", from, to);

        mockServer.verify();
        verify(jaegerTraceParser).parse(rawTracesJson);
        assertThat(events).containsExactly(expectedEvent);
    }

    @Test
    void fetchTraces_shouldThrowJaegerConnectionExceptionOnHttpError() {
        Instant from = Instant.ofEpochSecond(1_700_000_000L);
        Instant to = Instant.ofEpochSecond(1_700_003_600L);
        String expectedUrl = BASE_URL + "/traces?service=cart&start=1700000000000000&end=1700003600000000&limit=100";

        mockServer.expect(requestTo(expectedUrl))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withServerError());

        assertThatThrownBy(() -> adapter.fetchTraces("cart", from, to))
                .isInstanceOf(JaegerConnectionException.class)
                .hasMessageContaining("cart");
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
    }

    @Test
    void fetchAllTraces_shouldFetchAllNonExcludedServicesAndDeduplicateSpans() {
        Instant from = Instant.ofEpochSecond(1_700_000_000L);
        Instant to = Instant.ofEpochSecond(1_700_003_600L);

        mockServer.expect(requestTo(BASE_URL + "/services"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"data\":[\"frontend\",\"cart\",\"jaeger\"]}", MediaType.APPLICATION_JSON));
        mockServer.expect(requestTo(BASE_URL + "/traces?service=frontend&start=1700000000000000&end=1700003600000000&limit=100"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"data\":[\"frontend\"]}", MediaType.APPLICATION_JSON));
        mockServer.expect(requestTo(BASE_URL + "/traces?service=cart&start=1700000000000000&end=1700003600000000&limit=100"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"data\":[\"cart\"]}", MediaType.APPLICATION_JSON));

        ErrorEvent sharedEvent = createEvent("trace-1", "span-1");
        ErrorEvent frontendOnlyEvent = createEvent("trace-1", "span-2");
        ErrorEvent cartOnlyEvent = createEvent("trace-2", "span-3");

        when(jaegerTraceParser.parse("{\"data\":[\"frontend\"]}")).thenReturn(List.of(sharedEvent, frontendOnlyEvent));
        when(jaegerTraceParser.parse("{\"data\":[\"cart\"]}")).thenReturn(List.of(sharedEvent, cartOnlyEvent));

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
