package org.example.errorcollector.mapper;

import org.example.errorcollector.dto.ErrorEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mapstruct.factory.Mappers;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(MockitoExtension.class)
class ErrorEventMapperTest {

    private final ObjectMapper objectMapper = JsonMapper.builder().build();
    private final ErrorEventMapper mapper = Mappers.getMapper(ErrorEventMapper.class);

    @Test
    void toErrorEvents_shouldMapAllSpansAndProcessesFromTraceJson() {
        String json = """
                {
                  "data": [
                    {
                      "traceID": "trace-1",
                      "spans": [
                        {
                          "traceID": "trace-1",
                          "spanID": "span-1",
                          "operationName": "GET /api/cart",
                          "processID": "p1",
                          "startTime": 1000,
                          "duration": 500,
                          "references": [],
                          "tags": [],
                          "logs": []
                        },
                        {
                          "traceID": "trace-1",
                          "spanID": "span-2",
                          "operationName": "oteldemo.CartService/GetCart",
                          "processID": "p2",
                          "startTime": 1050,
                          "duration": 200,
                          "references": [
                            { "refType": "CHILD_OF", "traceID": "trace-1", "spanID": "span-1" }
                          ],
                          "tags": [
                            { "key": "error", "type": "bool", "value": true },
                            { "key": "http.status_code", "type": "int64", "value": 500 }
                          ],
                          "logs": [
                            {
                              "timestamp": 1796290970115430,
                              "fields": [
                                { "key": "event", "type": "string", "value": "exception" }
                              ]
                            }
                          ]
                        }
                      ],
                      "processes": {
                        "p1": {
                          "serviceName": "frontend",
                          "tags": [{ "key": "host.name", "type": "string", "value": "host-1" }]
                        },
                        "p2": {
                          "serviceName": "cart",
                          "tags": [{ "key": "host.name", "type": "string", "value": "host-2" }]
                        }
                      }
                    }
                  ]
                }
                """;

        JsonNode rootNode = objectMapper.readTree(json);
        List<ErrorEvent> events = mapper.toErrorEvents(rootNode);

        assertThat(events).hasSize(2);

        ErrorEvent first = events.getFirst();
        assertThat(first.traceId()).isEqualTo("trace-1");
        assertThat(first.span().spanID()).isEqualTo("span-1");
        assertThat(first.span().operationName()).isEqualTo("GET /api/cart");
        assertThat(first.span().processID()).isEqualTo("p1");
        assertThat(first.processes()).extracting(ErrorEvent.Process::serviceName)
                .containsExactly("frontend", "cart");

        ErrorEvent second = events.get(1);
        assertThat(second.traceId()).isEqualTo("trace-1");
        assertThat(second.span().spanID()).isEqualTo("span-2");
        assertThat(second.span().startTime()).isEqualTo(1050L);
        assertThat(second.span().duration()).isEqualTo(200L);
        assertThat(second.span().references())
                .containsExactly(new ErrorEvent.Span.SpanReference("CHILD_OF", "trace-1", "span-1"));
        assertThat(second.span().tags()).containsExactly(
                new ErrorEvent.JaegerTag("error", "bool", true),
                new ErrorEvent.JaegerTag("http.status_code", "int64", 500L)
        );
        assertThat(second.span().logs())
                .containsExactly(new ErrorEvent.Span.SpanLog(
                        1796290970115430L,
                        List.of(new ErrorEvent.JaegerTag("event", "string", "exception"))
                ));
        assertThat(second.processes()).hasSize(2);
    }

    @Test
    void toErrorEvents_shouldReturnEmptyListForNullOrEmptyJson() {
        assertThat(mapper.toErrorEvents(null)).isEmpty();
        assertThat(mapper.toErrorEvents(objectMapper.readTree("{}"))).isEmpty();
        assertThat(mapper.toErrorEvents(objectMapper.readTree("{\"data\":[]}"))).isEmpty();
        assertThat(mapper.toProcesses(null)).isEmpty();
    }
}
