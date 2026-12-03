package org.example.errorcollector.parser;

import lombok.RequiredArgsConstructor;
import org.example.errorcollector.dto.ErrorEvent;
import org.example.errorcollector.mapper.ErrorEventMapper;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

@Component
@RequiredArgsConstructor
public class JaegerTraceParser {

    private final ObjectMapper objectMapper;
    private final ErrorEventMapper errorEventMapper;

    public List<ErrorEvent> parse(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        JsonNode rootNode = objectMapper.readTree(json);
        return errorEventMapper.toErrorEvents(rootNode);
    }
}
