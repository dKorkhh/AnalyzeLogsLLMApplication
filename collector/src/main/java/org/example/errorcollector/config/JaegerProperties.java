package org.example.errorcollector.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

import java.util.List;

@Configuration
@ConfigurationProperties(prefix = "jaeger")
@Getter
@Setter
public class JaegerProperties {

    private String baseUrl;
    private int searchDepth;
    private List<String> excludedServices;

    @Bean
    public RestClient jaegerRestClient() {
        return RestClient.builder()
                .baseUrl(baseUrl)
                .build();
    }
}
