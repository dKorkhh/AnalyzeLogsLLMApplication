package org.example.analyzelogs.llm;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.retry.annotation.Backoff;
import org.springframework.retry.annotation.Retryable;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

import java.util.Map;

@Service
@RequiredArgsConstructor
public class AgentClient {

    @Qualifier("groqRestClient")
    private final RestClient client;

    @Retryable(
            value = HttpClientErrorException.TooManyRequests.class,
            maxAttempts = 3,
            backoff = @Backoff(delay = 10000, multiplier = 2.0)
    )
    public JsonNode callWithRetry(Map<String, Object> body) {
        return client.post()
                .uri("/chat/completions")
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(JsonNode.class);
    }
}
