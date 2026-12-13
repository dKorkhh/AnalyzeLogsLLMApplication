package org.example.errorcollector.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@ConfigurationProperties(prefix = "kafka.incidents")
public record KafkaIncidentProperties(
        boolean enabled,
        String topic,
        Duration sendTimeout) {
}
