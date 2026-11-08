package org.example.errorcollector;

import org.example.errorcollector.config.JaegerProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@SpringBootApplication
@EnableConfigurationProperties(JaegerProperties.class)
public class ErrorCollectorApplication {

    public static void main(String[] args) {
        SpringApplication.run(ErrorCollectorApplication.class, args);
    }

}
