package org.example.analyzelogs;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.retry.annotation.EnableRetry;

@EnableRetry
@SpringBootApplication
public class AnalyzeLogsApplication {

    public static void main(String[] args) {
        SpringApplication.run(AnalyzeLogsApplication.class, args);
    }

}
