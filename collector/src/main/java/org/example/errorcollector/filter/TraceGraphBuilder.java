package org.example.errorcollector.filter;

import lombok.RequiredArgsConstructor;
import org.example.errorcollector.dto.ErrorEvent;
import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;

@Component
@RequiredArgsConstructor
class TraceGraphBuilder {

    private final SpanClassifier spanClassifier;

    TraceGraph build(String traceId, List<ErrorEvent> traceEvents) {
        Map<String, ErrorEvent> eventsById = new LinkedHashMap<>();
        for (ErrorEvent event : traceEvents) {
            if (event == null || event.span() == null || event.span().spanID() == null) {
                continue;
            }
            eventsById.putIfAbsent(event.span().spanID(), event);
        }

        Map<String, String> parentById = new HashMap<>();
        Map<String, List<String>> childrenById = new HashMap<>();
        List<String> rootSpanIds = new ArrayList<>();

        for (Map.Entry<String, ErrorEvent> entry : eventsById.entrySet()) {
            String spanId = entry.getKey();
            String parentId = resolveParentSpanId(spanId, entry.getValue(), eventsById);
            if (parentId != null && !createsCycle(spanId, parentId, parentById)) {
                parentById.put(spanId, parentId);
                childrenById.computeIfAbsent(parentId, ignored -> new ArrayList<>()).add(spanId);
            } else {
                rootSpanIds.add(spanId);
            }
        }

        Comparator<String> chronologicalOrder = Comparator
                .comparingLong((String id) -> eventsById.get(id).span().startTime())
                .thenComparing(Comparator.naturalOrder());

        rootSpanIds.sort(chronologicalOrder);
        for (List<String> children : childrenById.values()) {
            children.sort(chronologicalOrder);
        }

        Map<String, Integer> depthsById = computeDepths(rootSpanIds, childrenById);

        Map<String, TraceGraph.SpanNode> nodesById = new LinkedHashMap<>();
        for (Map.Entry<String, ErrorEvent> entry : eventsById.entrySet()) {
            String spanId = entry.getKey();
            ErrorEvent event = entry.getValue();
            List<String> children = List.copyOf(childrenById.getOrDefault(spanId, List.of()));
            nodesById.put(spanId, new TraceGraph.SpanNode(
                    spanId,
                    event,
                    parentById.get(spanId),
                    children,
                    spanClassifier.classify(event.span()),
                    depthsById.getOrDefault(spanId, 0)
            ));
        }

        return new TraceGraph(traceId, Collections.unmodifiableMap(nodesById), List.copyOf(rootSpanIds));
    }

    private String resolveParentSpanId(String spanId, ErrorEvent event, Map<String, ErrorEvent> eventsById) {
        List<ErrorEvent.Span.SpanReference> references = event.span().references();
        if (references == null || references.isEmpty()) {
            return null;
        }

        String followsFromCandidate = null;
        for (ErrorEvent.Span.SpanReference ref : references) {
            if (ref == null || ref.spanID() == null || ref.spanID().equals(spanId)) {
                continue;
            }
            if (!eventsById.containsKey(ref.spanID())) {
                continue;
            }
            if ("CHILD_OF".equalsIgnoreCase(ref.refType())) {
                return ref.spanID();
            }
            if (followsFromCandidate == null && "FOLLOWS_FROM".equalsIgnoreCase(ref.refType())) {
                followsFromCandidate = ref.spanID();
            }
        }

        return followsFromCandidate;
    }

    private boolean createsCycle(String childId, String candidateParentId, Map<String, String> parentById) {
        String cursor = candidateParentId;
        while (cursor != null) {
            if (cursor.equals(childId)) {
                return true;
            }
            cursor = parentById.get(cursor);
        }
        return false;
    }

    private Map<String, Integer> computeDepths(List<String> rootSpanIds, Map<String, List<String>> childrenById) {
        Map<String, Integer> depths = new HashMap<>();
        Queue<String> queue = new ArrayDeque<>();
        for (String rootId : rootSpanIds) {
            depths.put(rootId, 0);
            queue.add(rootId);
        }

        while (!queue.isEmpty()) {
            String currentId = queue.poll();
            int nextDepth = depths.get(currentId) + 1;
            for (String childId : childrenById.getOrDefault(currentId, List.of())) {
                depths.put(childId, nextDepth);
                queue.add(childId);
            }
        }

        return depths;
    }
}
