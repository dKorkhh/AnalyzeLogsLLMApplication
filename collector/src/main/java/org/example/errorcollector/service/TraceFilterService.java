package org.example.errorcollector.service;

import org.example.errorcollector.model.jaeger.*;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Service
public class TraceFilterService {

    private static final Set<String> LOG_FIELD_KEYS =
            Set.of("exception.message", "message", "event", "error.message");

    public Map<String, List<String>> extractErrorLogLinesByService(TraceData trace, Instant from) {
        Map<String, JaegerSpan> spansById = new HashMap<>();
        trace.spans().forEach(s -> spansById.put(s.spanID(), s));

        Map<String, List<String>> result = new HashMap<>();
        for (JaegerSpan span : trace.spans()) {
            Instant start = toInstant(span.startTime());
            if (start.isBefore(from)) continue;               // хвост из прошлого

            Map<String, String> tags = tagsOf(span.tags());
            if (!isError(tags)) continue;

            String owner = serviceOf(trace, span);
            String parent = parentOf(trace, span, spansById);
            String line = "%s ERROR service=%s op=%s calledBy=%s msg=%s"
                    .formatted(start, owner, span.operationName(), parent, message(span, tags))
                    .replaceAll("\\R", " ");                   // одна ошибка = одна строка файла

            result.computeIfAbsent(owner, k -> new ArrayList<>()).add(line);
        }
        return result;
    }

    private static boolean isError(Map<String, String> tags) {
        return "true".equalsIgnoreCase(tags.get("error"))
                || "ERROR".equalsIgnoreCase(tags.get("otel.status_code"));
    }

    private static Map<String, String> tagsOf(List<JaegerTag> tags) {
        Map<String, String> map = new HashMap<>();
        tags.forEach(t -> map.put(t.key(), String.valueOf(t.value())));
        return map;
    }

    private static String message(JaegerSpan span, Map<String, String> tags) {
        String fromEvents = span.logs().stream()
                .flatMap(l -> l.fields().stream())
                .filter(f -> LOG_FIELD_KEYS.contains(f.key()))
                .map(f -> String.valueOf(f.value()))
                .collect(Collectors.joining("; "));

        return Stream.of(tags.get("otel.status_description"), tags.get("exception.message"),
                        tags.get("http.status_code"), tags.get("rpc.grpc.status_code"), fromEvents)
                .filter(s -> s != null && !s.isBlank())
                .distinct()
                .collect(Collectors.joining(" | "));
    }

    private static String serviceOf(TraceData trace, JaegerSpan span) {
        return Optional.ofNullable(trace.processes().get(span.processID()))
                .map(JaegerProcess::serviceName).orElse("unknown");
    }

    private static String parentOf(TraceData trace, JaegerSpan span, Map<String, JaegerSpan> byId) {
        if (span.references().isEmpty()) return "";
        JaegerSpan parent = byId.get(span.references().get(0).spanID());
        return parent == null ? "" : serviceOf(trace, parent);
    }

    private static Instant toInstant(long micros) {
        return Instant.ofEpochSecond(Math.floorDiv(micros, 1_000_000L),
                Math.floorMod(micros, 1_000_000L) * 1000L);
    }
}
