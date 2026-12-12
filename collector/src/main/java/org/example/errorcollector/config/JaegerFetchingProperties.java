package org.example.errorcollector.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@ConfigurationProperties(prefix = "jaeger.fetching")
public record JaegerFetchingProperties(
        boolean enabled,
        Duration interval
) {
    public JaegerFetchingProperties {
        if (interval == null || interval.isZero() || interval.isNegative()) {
            interval = Duration.ofMinutes(1);
        }
    }
}
