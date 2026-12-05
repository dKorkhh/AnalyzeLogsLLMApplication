package org.example.errorcollector.filter;

import org.example.errorcollector.dto.ErrorEvent;

import java.util.List;
import java.util.Map;

record TraceGraph(
        String traceId,
        Map<String, SpanNode> nodesById,
        List<String> rootSpanIds
) {

    record SpanNode(
            String spanId,
            ErrorEvent event,
            String parentSpanId,
            List<String> childSpanIds,
            SpanClassification classification,
            int depth
    ) {
    }
}
