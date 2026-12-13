package org.example.errorcollector.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(KafkaIncidentProperties.class)
public class KafkaProducerConfig {
}
