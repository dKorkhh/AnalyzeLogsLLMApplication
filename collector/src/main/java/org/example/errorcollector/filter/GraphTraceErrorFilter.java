package org.example.errorcollector.filter;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.errorcollector.dto.ErrorEvent;
import org.example.errorcollector.filter.TraceGraph.SpanNode;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Slf4j
@Service
@RequiredArgsConstructor
public class GraphTraceErrorFilter implements TraceErrorFilter {

    private static final double SEQUENTIAL_RETRY_OVERLAP_THRESHOLD = 0.8;

    private final SpanClassifier spanClassifier;
    private final TraceGraphBuilder traceGraphBuilder;

    @Override
    public List<ErrorEvent> filter(List<ErrorEvent> events) {
        if (events == null || events.isEmpty()) {
            return List.of();
        }

        Map<String, List<ErrorEvent>> eventsByTrace = groupByTraceId(events);
        List<ErrorEvent> filteredEvents = new ArrayList<>();

        for (Map.Entry<String, List<ErrorEvent>> entry : eventsByTrace.entrySet()) {
            filteredEvents.addAll(analyzeTrace(entry.getKey(), entry.getValue()));
        }

        log.debug("Filtered {} spans down to {} genuine error spans across {} traces",
                events.size(), filteredEvents.size(), eventsByTrace.size());
        return List.copyOf(filteredEvents);
    }

    @Override
    public List<TraceIncident> filterIncidents(List<ErrorEvent> events) {
        if (events == null || events.isEmpty()) {
            return List.of();
        }

        Map<String, List<ErrorEvent>> eventsByTrace = groupByTraceId(events);
        List<TraceIncident> incidents = new ArrayList<>();

        for (Map.Entry<String, List<ErrorEvent>> entry : eventsByTrace.entrySet()) {
            incidents.addAll(analyzeTraceIncidents(entry.getKey(), entry.getValue()));
        }

        log.debug("Filtered {} spans down to {} trace incident(s) across {} traces",
                events.size(), incidents.size(), eventsByTrace.size());
        return incidents;
    }

    private Map<String, List<ErrorEvent>> groupByTraceId(List<ErrorEvent> events) {
        Map<String, List<ErrorEvent>> grouped = new LinkedHashMap<>();
        for (ErrorEvent event : events) {
            if (event == null || event.traceId() == null || event.span() == null) {
                continue;
            }
            grouped.computeIfAbsent(event.traceId(), ignored -> new ArrayList<>()).add(event);
        }
        return grouped;
    }

    private List<ErrorEvent> analyzeTrace(String traceId, List<ErrorEvent> traceEvents) {
        AnalyzedTrace analyzed = buildAnalyzedErrorSubgraph(traceId, traceEvents);
        if (analyzed == null) {
            return List.of();
        }
        return orderByRootCauseAndCascade(analyzed.graph(), analyzed.errorSubgraph());
    }

    private List<TraceIncident> analyzeTraceIncidents(String traceId, List<ErrorEvent> traceEvents) {
        AnalyzedTrace analyzed = buildAnalyzedErrorSubgraph(traceId, traceEvents);
        if (analyzed == null) {
            return List.of();
        }
        return buildIncidents(traceId, analyzed.graph(), analyzed.errorSubgraph());
    }

    private AnalyzedTrace buildAnalyzedErrorSubgraph(String traceId, List<ErrorEvent> traceEvents) {
        TraceGraph graph = traceGraphBuilder.build(traceId, traceEvents);

        Map<String, SpanClassification> classifications = new LinkedHashMap<>();
        for (SpanNode node : graph.nodesById().values()) {
            classifications.put(node.spanId(), node.classification());
        }

        detectAndMarkGraphRetries(graph, classifications);

        propagateTransportNoise(graph, classifications);

        ErrorSubgraph errorSubgraph = buildErrorSubgraph(graph, classifications);
        if (errorSubgraph.errorSpanIds().isEmpty()) {
            return null;
        }
        return new AnalyzedTrace(graph, errorSubgraph);
    }

    private void detectAndMarkGraphRetries(TraceGraph graph, Map<String, SpanClassification> classifications) {
        detectRetriesInSiblings(graph.rootSpanIds(), graph, classifications);
        for (SpanNode node : graph.nodesById().values()) {
            if (node.childSpanIds().size() >= 2) {
                detectRetriesInSiblings(node.childSpanIds(), graph, classifications);
            }
        }
    }

    private void detectRetriesInSiblings(List<String> siblingIds,
                                         TraceGraph graph,
                                         Map<String, SpanClassification> classifications) {
        if (siblingIds.size() < 2) {
            return;
        }

        Map<String, List<SpanNode>> bySignature = new LinkedHashMap<>();
        for (String siblingId : siblingIds) {
            SpanNode sibling = graph.nodesById().get(siblingId);
            String signature = spanClassifier.buildRetrySignature(sibling.event().span());
            bySignature.computeIfAbsent(signature, ignored -> new ArrayList<>()).add(sibling);
        }

        for (List<SpanNode> group : bySignature.values()) {
            if (group.size() < 2) {
                continue;
            }
            for (List<SpanNode> chain : splitIntoSequentialChains(group)) {
                if (chain.size() >= 2) {
                    applyRetryRulesToChain(chain, graph, classifications);
                }
            }
        }
    }

    private List<List<SpanNode>> splitIntoSequentialChains(List<SpanNode> sortedGroup) {
        List<List<SpanNode>> chains = new ArrayList<>();
        List<SpanNode> currentChain = new ArrayList<>();
        currentChain.add(sortedGroup.getFirst());

        for (int i = 1; i < sortedGroup.size(); i++) {
            SpanNode previous = currentChain.getLast();
            SpanNode current = sortedGroup.get(i);
            if (isSequentialAttempt(previous, current)) {
                currentChain.add(current);
            } else {
                chains.add(currentChain);
                currentChain = new ArrayList<>();
                currentChain.add(current);
            }
        }
        chains.add(currentChain);
        return chains;
    }

    private boolean isSequentialAttempt(SpanNode previous, SpanNode current) {
        long prevStart = previous.event().span().startTime();
        long prevDuration = Math.max(0L, previous.event().span().duration());
        long currStart = current.event().span().startTime();
        long sequentialBoundary = prevStart + (long) (prevDuration * SEQUENTIAL_RETRY_OVERLAP_THRESHOLD);
        return currStart >= sequentialBoundary;
    }

    private void applyRetryRulesToChain(List<SpanNode> chain,
                                        TraceGraph graph,
                                        Map<String, SpanClassification> classifications) {
        int lastSuccessIndex = -1;
        for (int i = 0; i < chain.size(); i++) {
            if (classifications.get(chain.get(i).spanId()) == SpanClassification.INFO) {
                lastSuccessIndex = i;
            }
        }

        if (lastSuccessIndex > 0) {
            for (int i = 0; i < lastSuccessIndex; i++) {
                SpanNode attempt = chain.get(i);
                if (classifications.get(attempt.spanId()).isFailure()) {
                    markSubtreeAsRetryNoise(attempt.spanId(), graph, classifications);
                }
            }
        }

        List<SpanNode> trailingErrors = new ArrayList<>();
        for (int i = lastSuccessIndex + 1; i < chain.size(); i++) {
            SpanNode attempt = chain.get(i);
            if (classifications.get(attempt.spanId()).isError()) {
                trailingErrors.add(attempt);
            }
        }
        if (trailingErrors.size() >= 2) {
            for (int i = 0; i < trailingErrors.size() - 1; i++) {
                markSubtreeAsRetryNoise(trailingErrors.get(i).spanId(), graph, classifications);
            }
        }
    }

    private void markSubtreeAsRetryNoise(String rootSpanId,
                                         TraceGraph graph,
                                         Map<String, SpanClassification> classifications) {
        classifications.put(rootSpanId, SpanClassification.RETRY_NOISE);
        SpanNode node = graph.nodesById().get(rootSpanId);
        if (node == null) {
            return;
        }
        for (String childId : node.childSpanIds()) {
            markSubtreeAsRetryNoise(childId, graph, classifications);
        }
    }

    private void propagateTransportNoise(TraceGraph graph, Map<String, SpanClassification> classifications) {
        for (String rootId : graph.rootSpanIds()) {
            propagateTransportNoiseDfs(rootId, graph, classifications);
        }
    }

    private SubtreeNoiseSummary propagateTransportNoiseDfs(String spanId,
                                                           TraceGraph graph,
                                                           Map<String, SpanClassification> classifications) {
        SpanNode node = graph.nodesById().get(spanId);
        boolean hasErrorDescendant = false;
        boolean hasTimeoutDescendant = false;
        boolean hasGatewayDescendant = false;

        for (String childId : node.childSpanIds()) {
            SubtreeNoiseSummary childSummary = propagateTransportNoiseDfs(childId, graph, classifications);
            hasErrorDescendant |= childSummary.hasError();
            hasTimeoutDescendant |= childSummary.hasTimeoutNoise();
            hasGatewayDescendant |= childSummary.hasGatewayNoise();
        }

        SpanClassification current = classifications.get(spanId);
        if (current.isError()
                && !hasErrorDescendant
                && (hasTimeoutDescendant || hasGatewayDescendant)
                && !spanClassifier.hasExceptionLog(node.event().span())) {
            current = hasTimeoutDescendant
                    ? SpanClassification.TIMEOUT_NOISE
                    : SpanClassification.GATEWAY_NOISE;
            classifications.put(spanId, current);
        }

        if (current == SpanClassification.RETRY_NOISE) {
            return new SubtreeNoiseSummary(false, false, false);
        }

        return new SubtreeNoiseSummary(
                hasErrorDescendant || current.isError(),
                hasTimeoutDescendant || current == SpanClassification.TIMEOUT_NOISE,
                hasGatewayDescendant || current == SpanClassification.GATEWAY_NOISE
        );
    }

    private ErrorSubgraph buildErrorSubgraph(TraceGraph graph, Map<String, SpanClassification> classifications) {
        List<String> errorSpanIds = new ArrayList<>();
        for (SpanNode node : graph.nodesById().values()) {
            if (classifications.get(node.spanId()).isError()) {
                errorSpanIds.add(node.spanId());
            }
        }

        Map<String, String> errorParentById = new HashMap<>();
        Map<String, List<String>> errorChildrenById = new HashMap<>();

        for (String spanId : errorSpanIds) {
            String ancestorId = graph.nodesById().get(spanId).parentSpanId();
            while (ancestorId != null && !classifications.get(ancestorId).isError()) {
                ancestorId = graph.nodesById().get(ancestorId).parentSpanId();
            }
            if (ancestorId != null) {
                errorParentById.put(spanId, ancestorId);
                errorChildrenById.computeIfAbsent(ancestorId, ignored -> new ArrayList<>()).add(spanId);
            }
        }

        return new ErrorSubgraph(errorSpanIds, errorParentById, errorChildrenById);
    }

    private List<ErrorEvent> orderByRootCauseAndCascade(TraceGraph graph, ErrorSubgraph errorSubgraph) {
        List<SpanNode> errorLeaves = findPrioritizedErrorLeaves(graph, errorSubgraph);

        List<ErrorEvent> ordered = new ArrayList<>(errorSubgraph.errorSpanIds().size());
        Set<String> visited = new HashSet<>();

        for (SpanNode leaf : errorLeaves) {
            String cursorId = leaf.spanId();
            while (cursorId != null) {
                if (visited.add(cursorId)) {
                    ordered.add(graph.nodesById().get(cursorId).event());
                }
                cursorId = errorSubgraph.errorParentById().get(cursorId);
            }
        }

        if (ordered.size() < errorSubgraph.errorSpanIds().size()) {
            errorSubgraph.errorSpanIds().stream()
                    .filter(id -> !visited.contains(id))
                    .map(id -> graph.nodesById().get(id))
                    .sorted(Comparator.comparingInt(SpanNode::depth).reversed())
                    .map(SpanNode::event)
                    .forEach(ordered::add);
        }

        return ordered;
    }

    private List<TraceIncident> buildIncidents(String traceId, TraceGraph graph, ErrorSubgraph errorSubgraph) {
        return findPrioritizedErrorLeaves(graph, errorSubgraph).stream()
                .map(leaf -> new TraceIncident(
                        traceId,
                        leaf.event(),
                        collectCascade(leaf, graph, errorSubgraph)))
                .toList();
    }

    private static List<ErrorEvent> collectCascade(SpanNode leaf, TraceGraph graph, ErrorSubgraph errorSubgraph) {
        Map<String, String> parentById = errorSubgraph.errorParentById();
        Set<String> seenInPath = new HashSet<>();
        seenInPath.add(leaf.spanId());

        return Stream.iterate(parentById.get(leaf.spanId()), Objects::nonNull, parentById::get)
                .takeWhile(seenInPath::add)
                .map(graph.nodesById()::get)
                .filter(Objects::nonNull)
                .map(SpanNode::event)
                .toList();
    }

    private List<SpanNode> findPrioritizedErrorLeaves(TraceGraph graph, ErrorSubgraph errorSubgraph) {
        Map<String, List<String>> childrenById = errorSubgraph.errorChildrenById();

        List<SpanNode> errorLeaves = errorSubgraph.errorSpanIds().stream()
                .filter(spanId -> childrenById.getOrDefault(spanId, List.of()).isEmpty())
                .map(graph.nodesById()::get)
                .toList();

        Map<String, Integer> scoresById = errorLeaves.stream()
                .collect(Collectors.toMap(SpanNode::spanId, this::computeRootCauseScore));

        Comparator<SpanNode> rootCausePriority = Comparator
                .comparingInt((SpanNode node) -> scoresById.getOrDefault(node.spanId(), 0)).reversed()
                .thenComparing(Comparator.comparingInt(SpanNode::depth).reversed())
                .thenComparingLong(node -> node.event().span().startTime())
                .thenComparing(SpanNode::spanId);

        return errorLeaves.stream()
                .sorted(rootCausePriority)
                .toList();
    }

    private int computeRootCauseScore(SpanNode node) {
        ErrorEvent.Span span = node.event().span();
        int score = node.depth() * 3;
        if (spanClassifier.hasExceptionLog(span)) {
            score += 50;
        }
        if (spanClassifier.hasStackTrace(span)) {
            score += 20;
        }
        if (spanClassifier.hasErrorDescription(span)) {
            score += 10;
        }
        if (spanClassifier.isServerOrInternalSpan(span)) {
            score += 10;
        }
        return score;
    }

    private record AnalyzedTrace(TraceGraph graph, ErrorSubgraph errorSubgraph) {
    }

    private record SubtreeNoiseSummary(boolean hasError, boolean hasTimeoutNoise, boolean hasGatewayNoise) {
    }

    private record ErrorSubgraph(
            List<String> errorSpanIds,
            Map<String, String> errorParentById,
            Map<String, List<String>> errorChildrenById
    ) {
    }
}
