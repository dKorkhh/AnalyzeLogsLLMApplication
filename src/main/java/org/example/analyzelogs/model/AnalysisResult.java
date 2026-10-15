package org.example.analyzelogs.model;

import java.util.List;

public record AnalysisResult(String method, String scenario, List<Candidate> candidates) { }
