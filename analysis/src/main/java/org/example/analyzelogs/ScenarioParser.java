package org.example.analyzelogs;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class ScenarioParser {
    private final ObjectMapper mapper;

    private static final Pattern TS = Pattern.compile("\\d{4}-\\d{2}-\\d{2}T[\\d:.+\\-Z]+");
    private static final Pattern HEX = Pattern.compile("\\b[0-9a-fA-F]{12,}\\b");
    private static final Pattern NUMS = Pattern.compile("\\d+");

    @Value("${agent.max-patterns-per-service}")
    private int maxPatterns;

    @Value("${agent.max-prompt-chars}")
    private int maxPromptChars;

    @Value("${scenarios.dir}")
    private Path dir;

    private static final Comparator<Map.Entry<String, List<String>>> NOISIEST_FIRST =
            Comparator.comparingInt((Map.Entry<String, List<String>> e) -> e.getValue().size())
                    .reversed()
                    .thenComparing(Map.Entry::getKey);

    public List<String> listScenarios() throws IOException {
        try (var s = Files.list(dir)) {
            return s.filter(Files::isDirectory).map(p -> p.getFileName().toString()).sorted().toList();
        }
    }

    public String promptLogs(String name) throws IOException {
        String text = errorLines(name).entrySet().stream()
                .sorted(NOISIEST_FIRST)
                .map(e -> formatService(e.getKey(), e.getValue()))
                .collect(Collectors.joining());
        return truncate(text);
    }

    private String formatService(String service, List<String> lines) {
        List<LogPattern> patterns = groupByPattern(lines);
        String header = "=== %s (всього помилок: %d, унікальних: %d) ===\n"
                .formatted(service, lines.size(), patterns.size());
        String body = patterns.stream()
                .limit(maxPatterns)
                .map(this::formatPattern)
                .collect(Collectors.joining());
        return header.concat(body);
    }

    private static List<LogPattern> groupByPattern(List<String> lines) {
        return lines.stream()
                .collect(Collectors.groupingBy(ScenarioParser::normalize, LinkedHashMap::new, Collectors.toList()))
                .values().stream()
                .map(group -> new LogPattern(group.get(0), group.size()))
                .sorted(Comparator.comparingInt(LogPattern::count).reversed())
                .toList();
    }

    private String formatPattern(LogPattern p) {
        return "[x%d] %s\n".formatted(p.count(), shorten(p.example(), 300));
    }

    private static String shorten(String s, int max) {
        return s.length() > max ? s.substring(0, max) + "..." : s;
    }

    private String truncate(String text) {
        return text.length() <= maxPromptChars
                ? text
                : text.substring(0, maxPromptChars) + "\n...[обрізано за лімітом]";
    }

    private Map<String, List<String>> errorLines(String name) throws IOException {
        Map<String, List<String>> result = new TreeMap<>();
        try (var files = Files.list(dir.resolve(name).resolve("logs"))) {
            for (Path f : files.toList()) {
                String svc = f.getFileName().toString().replace(".log", "");
                List<String> errors = Files.readAllLines(f).stream()
                        .filter(l -> l.toLowerCase().matches(".*(error|exception|fail|panic|fatal).*"))
                        .toList();
                result.put(svc, errors);
            }
        }
        return result;
    }

    private static String normalize(String line) {
        String s = TS.matcher(line).replaceAll("<ts>");
        s = HEX.matcher(s).replaceAll("<id>");
        return NUMS.matcher(s).replaceAll("#");
    }
}
