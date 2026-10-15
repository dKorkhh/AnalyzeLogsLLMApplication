package org.example.analyzelogs;

import lombok.RequiredArgsConstructor;
import org.example.analyzelogs.llm.LlmAgent;
import org.example.analyzelogs.model.AnalysisResult;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class RcaController {
    private final ScenarioParser loader;
    private final LlmAgent agent;
    private final EvaluationService evaluationService;

    @PostMapping("/analyze/{scenario}")
    AnalysisResult analyze(@PathVariable String scenario) throws IOException {
        return agent.analyze(scenario);
    }

    @GetMapping("/evaluate")
    List<Map<String, Object>> evaluate(@RequestParam(defaultValue = "3") int runs) throws IOException {
        return evaluationService.run(runs);
    }

    @GetMapping("/prompt/{scenario}")
    String prompt(@PathVariable String scenario) throws IOException {
        return loader.promptLogs(scenario);
    }
}
