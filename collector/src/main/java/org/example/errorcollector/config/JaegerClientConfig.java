package org.example.errorcollector.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

@Configuration
@EnableConfigurationProperties(JaegerProperties.class)
public class JaegerClientConfig {

    @Bean
    public RestClient jaegerRestClient(JaegerProperties jaegerProperties) {
        String normalizedBaseUrl = jaegerProperties.baseUrl()
                .replaceAll("/+$", "")
                .replaceAll("/v3$", "");
        return RestClient.builder()
                .baseUrl(normalizedBaseUrl)
                .build();
    }
}
