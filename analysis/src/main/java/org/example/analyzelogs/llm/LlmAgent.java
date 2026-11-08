package org.example.analyzelogs.llm;

import lombok.RequiredArgsConstructor;
import org.example.analyzelogs.ScenarioParser;
import org.example.analyzelogs.model.AnalysisResult;
import org.example.analyzelogs.model.Candidate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.example.analyzelogs.llm.LLMPromtData.SYSTEM;

@Service
@RequiredArgsConstructor
public class LlmAgent {
    private final ObjectMapper mapper;
    private final ScenarioParser loader;
    private final AgentClient agentClient;

    @Value("${agent.model}")
    private String model;

    @Value("${agent.reasoning-effort}")
    private String reasoningEffort;

    @Value("${agent.temperature}")
    private double temperature;

    @Value("${agent.max-completion-tokens}")
    private int maxTokens;

    public AnalysisResult analyze(String scenario) throws IOException {
        String topology = new String(
                new ClassPathResource("topology.txt").getInputStream().readAllBytes(),
                StandardCharsets.UTF_8);

        List<Candidate> candidates = null;
        Exception last = null;

        for (int attempt = 1; attempt <= 3 && candidates == null; attempt++) {
            String text = getResponseFromLLM(topology, scenario);
            try {
                candidates = mapper.convertValue(
                        extractJson(text).get("candidates"), new TypeReference<List<Candidate>>() {});
                candidates = candidateInTopologyReplacement(topology, candidates);
            } catch (Exception e) {
                last = e;
            }
        }

        if (candidates == null) {
            throw new IllegalStateException("Model returned invalid JSON 3 times", last);
        }

        return new AnalysisResult("llm-agent", scenario, candidates);
    }

    private List<Candidate> candidateInTopologyReplacement(String topology, List<Candidate> candidates) {
        Set<String> known = knownServices(topology);
        return candidates.stream()
                .map(c -> known.contains(c.service()) ? c
                        : new Candidate(c.service(), c.confidence(), "[НЕМАЄ В ТОПОЛОГІЇ] " + c.reason()))
                .toList();
    }

    private String getResponseFromLLM(String topology, String scenario) throws IOException {
        String user = "ТОПОЛОГІЯ:\n" + topology + "\n\nПОМИЛКИ З ЛОГІВ І ТРАС:\n" + loader.promptLogs(scenario);        JsonNode resp = agentClient.callWithRetry(buildMapBodyLLMAgent(user));
        String text = resp.at("/choices/0/message/content").asText("");
        if (text.isBlank()) {
            throw new IllegalStateException(
                    "Порожня відповідь моделі (finish_reason=" + resp.at("/choices/0/finish_reason").asText()
                            + "). Збільште max-completion-tokens або знизьте reasoning-effort.");
        }

        return text;
    }

    private Map<String, Object> buildMapBodyLLMAgent(String user) {
        return Map.of(
                "model", model,
                "messages", List.of(
                        Map.of("role", "system", "content", SYSTEM),
                        Map.of("role", "user", "content", user)),
                "temperature", temperature,
                "max_completion_tokens", maxTokens,
                "top_p", 1,
                "reasoning_effort", reasoningEffort,
                "response_format", Map.of("type", "json_object"),
                "stream", false);
    }

    private Set<String> knownServices(String topology) {
        return Arrays.stream(topology.split("->|,|\\R"))
                .map(String::trim).filter(s -> !s.isEmpty()).collect(Collectors.toSet());
    }

    private JsonNode extractJson(String text) throws IOException {
        int s = text.indexOf('{'), e = text.lastIndexOf('}');
        if (s < 0 || e <= s) throw new IOException("Немає Json в response: " + text);
        return mapper.readTree(text.substring(s, e + 1));
    }
}