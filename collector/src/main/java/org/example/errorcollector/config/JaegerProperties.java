package org.example.errorcollector.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

@ConfigurationProperties(prefix = "jaeger")
public record JaegerProperties(
        String baseUrl,
        int searchDepth,
        List<String> excludedServices
) { }
