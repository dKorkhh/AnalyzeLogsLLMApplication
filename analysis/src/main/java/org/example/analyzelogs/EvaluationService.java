package org.example.analyzelogs;

import lombok.RequiredArgsConstructor;
import org.example.analyzelogs.llm.LlmAgent;
import org.example.analyzelogs.model.AnalysisResult;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class EvaluationService {
    private final ScenarioParser loader;
    private final LlmAgent agent;

    public List<Map<String, Object>> run(int runs) throws IOException {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (String sc : loader.listScenarios()) {
            for (int i = 0; i < runs; i++) {
                AnalysisResult r = agent.analyze(sc);
                rows.add(Map.of("scenario", sc, "method", r.method(),
                        "run", i, "predicted", r.candidates()));

                try {
                    Thread.sleep(35_000);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                }
            }
        }
        return rows;
    }
}