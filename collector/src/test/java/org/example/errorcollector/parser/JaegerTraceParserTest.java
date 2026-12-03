package org.example.errorcollector.parser;

import org.example.errorcollector.dto.ErrorEvent;
import org.example.errorcollector.mapper.ErrorEventMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mapstruct.factory.Mappers;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class JaegerTraceParserTest {

    @Mock
    private ObjectMapper objectMapper;

    @Mock
    private ErrorEventMapper errorEventMapper;

    @InjectMocks
    private JaegerTraceParser parser;

    @Test
    void parse_shouldReturnEmptyListWhenBlankOrNull() {
        assertThat(parser.parse(null)).isEmpty();
        assertThat(parser.parse("   ")).isEmpty();
        verifyNoInteractions(objectMapper, errorEventMapper);
    }

    @Test
    void parse_shouldReadTreeAndMapToErrorEvents() {
        String json = "{\"data\":[]}";
        JsonNode rootNode = JsonMapper.builder().build().readTree(json);
        ErrorEvent expectedEvent = new ErrorEvent("trace-1", null, List.of());

        when(objectMapper.readTree(json)).thenReturn(rootNode);
        when(errorEventMapper.toErrorEvents(rootNode)).thenReturn(List.of(expectedEvent));

        List<ErrorEvent> result = parser.parse(json);

        assertThat(result).containsExactly(expectedEvent);
        verify(objectMapper).readTree(json);
        verify(errorEventMapper).toErrorEvents(rootNode);
    }

    @Test
    void parse_shouldParseAllSpansFromRealJaegerTracesJson() throws Exception {
        JaegerTraceParser realParser = new JaegerTraceParser(
                JsonMapper.builder().build(),
                Mappers.getMapper(ErrorEventMapper.class)
        );

        String json = Files.readString(Path.of("jaeger-traces.json"));
        List<ErrorEvent> events = realParser.parse(json);

        assertThat(events).hasSize(261);

        ErrorEvent first = events.getFirst();
        assertThat(first.traceId()).isEqualTo("3fdcafcd2f772355a561caa833564458");
        assertThat(first.span()).isNotNull();
        assertThat(first.span().spanID()).isEqualTo("7e4e02beeff758ea");
        assertThat(first.span().operationName()).isEqualTo("ingress");
        assertThat(first.span().processID()).isEqualTo("p1");
        assertThat(first.span().startTime()).isEqualTo(1796290995349351L);
        assertThat(first.span().duration()).isEqualTo(6978L);
        assertThat(first.span().tags()).isNotEmpty();
        assertThat(first.processes()).hasSize(4);
        assertThat(first.processes()).extracting(ErrorEvent.Process::serviceName)
                .contains("frontend-proxy");

        assertThat(events)
                .filteredOn(event -> !event.span().logs().isEmpty())
                .isNotEmpty()
                .allSatisfy(event -> assertThat(event.span().logs().getFirst().fields()).isNotEmpty());
    }
}
