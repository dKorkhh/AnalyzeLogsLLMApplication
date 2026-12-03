package org.example.errorcollector.mapper;

import org.example.errorcollector.dto.ErrorEvent;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.Named;
import org.mapstruct.NullValueMappingStrategy;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;

@Mapper(
        componentModel = "spring",
        nullValueIterableMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT
)
public interface ErrorEventMapper {

    ErrorEvent toErrorEvent(String traceId, ErrorEvent.Span span, List<ErrorEvent.Process> processes);

    @Mapping(target = "spanID", expression = "java(text(node, \"spanID\"))")
    @Mapping(target = "operationName", expression = "java(text(node, \"operationName\"))")
    @Mapping(target = "processID", expression = "java(text(node, \"processID\"))")
    @Mapping(target = "startTime", expression = "java(node.path(\"startTime\").asLong())")
    @Mapping(target = "duration", expression = "java(node.path(\"duration\").asLong())")
    @Mapping(target = "references", expression = "java(toSpanReferences(node.path(\"references\")))")
    @Mapping(target = "tags", expression = "java(toTagList(node.path(\"tags\")))")
    @Mapping(target = "logs", expression = "java(toSpanLogs(node.path(\"logs\")))")
    ErrorEvent.Span toSpan(JsonNode node);

    @Mapping(target = "refType", expression = "java(text(node, \"refType\"))")
    @Mapping(target = "traceID", expression = "java(text(node, \"traceID\"))")
    @Mapping(target = "spanID", expression = "java(text(node, \"spanID\"))")
    ErrorEvent.Span.SpanReference toSpanReference(JsonNode node);

    @Mapping(target = "timestamp", expression = "java(node.path(\"timestamp\").asLong())")
    @Mapping(target = "fields", expression = "java(toTagList(node.path(\"fields\")))")
    ErrorEvent.Span.SpanLog toSpanLog(JsonNode node);

    @Mapping(target = "serviceName", expression = "java(text(node, \"serviceName\"))")
    @Mapping(target = "tags", expression = "java(toTagList(node.path(\"tags\")))")
    ErrorEvent.Process toProcess(JsonNode node);

    @Mapping(target = "key", expression = "java(text(node, \"key\"))")
    @Mapping(target = "type", expression = "java(text(node, \"type\"))")
    @Mapping(target = "value", source = "node", qualifiedByName = "extractTagValue")
    ErrorEvent.JaegerTag toJaegerTag(JsonNode node);

    List<ErrorEvent.JaegerTag> toTagList(JsonNode arrayNode);

    List<ErrorEvent.Span.SpanReference> toSpanReferences(JsonNode refsNode);

    List<ErrorEvent.Span.SpanLog> toSpanLogs(JsonNode logsNode);

    List<ErrorEvent.Process> toProcesses(JsonNode processesNode);

    default List<ErrorEvent> toErrorEvents(JsonNode rootNode) {
        if (rootNode == null || rootNode.isMissingNode() || rootNode.isNull()) {
            return List.of();
        }
        JsonNode dataNode = rootNode.path("data");
        if (!dataNode.isArray()) {
            return List.of();
        }

        List<ErrorEvent> events = new ArrayList<>();
        for (JsonNode traceNode : dataNode) {
            events.addAll(toTraceErrorEvents(traceNode));
        }
        return List.copyOf(events);
    }

    default List<ErrorEvent> toTraceErrorEvents(JsonNode traceNode) {
        if (traceNode == null || traceNode.isMissingNode() || traceNode.isNull()) {
            return List.of();
        }
        JsonNode spansNode = traceNode.path("spans");
        if (!spansNode.isArray()) {
            return List.of();
        }

        String traceId = text(traceNode, "traceID");
        List<ErrorEvent.Process> processes = toProcesses(traceNode.path("processes"));

        List<ErrorEvent> events = new ArrayList<>();
        for (JsonNode spanNode : spansNode) {
            events.add(toErrorEvent(traceId, toSpan(spanNode), processes));
        }
        return List.copyOf(events);
    }

    @Named("extractTagValue")
    default Object extractTagValue(JsonNode tagNode) {
        JsonNode valueNode = tagNode.path("value");
        if (valueNode.isMissingNode() || valueNode.isNull()) {
            return null;
        }
        if (valueNode.isBoolean()) {
            return valueNode.asBoolean();
        }
        if (valueNode.isIntegralNumber()) {
            return valueNode.asLong();
        }
        if (valueNode.isFloatingPointNumber()) {
            return valueNode.asDouble();
        }
        return valueNode.asString();
    }

    default String text(JsonNode node, String fieldName) {
        JsonNode fieldNode = node.path(fieldName);
        if (fieldNode.isMissingNode() || fieldNode.isNull()) {
            return null;
        }
        return fieldNode.asString();
    }
}
