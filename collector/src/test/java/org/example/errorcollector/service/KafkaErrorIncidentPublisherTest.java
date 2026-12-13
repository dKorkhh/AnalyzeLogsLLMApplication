package org.example.errorcollector.service;

import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.TopicPartition;
import org.example.errorcollector.config.KafkaIncidentProperties;
import org.example.errorcollector.dto.ErrorIncidentMessage;
import org.example.errorcollector.exception.IncidentPublishException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class KafkaErrorIncidentPublisherTest {

    @Mock
    private KafkaTemplate<String, String> kafkaTemplate;

    private final ObjectMapper objectMapper = JsonMapper.builder().build();

    @Test
    void publish_shouldSerializeAndSendToConfiguredTopicUsingFingerprintAsKey() {
        KafkaIncidentProperties properties = new KafkaIncidentProperties(true, "error-incidents", Duration.ofSeconds(5));
        KafkaErrorIncidentPublisher publisher = new KafkaErrorIncidentPublisher(kafkaTemplate, objectMapper, properties);
        ErrorIncidentMessage message = sampleMessage("trace-1", "fp-123");

        @SuppressWarnings("unchecked")
        SendResult<String, String> sendResult = mock(SendResult.class);
        when(sendResult.getRecordMetadata()).thenReturn(
                new RecordMetadata(new TopicPartition("error-incidents", 0), 0L, 42, 0L, 0, 0));
        when(kafkaTemplate.send(eq("error-incidents"), eq("fp-123"), anyString()))
                .thenReturn(CompletableFuture.completedFuture(sendResult));

        publisher.publish(message);

        ArgumentCaptor<String> payloadCaptor = ArgumentCaptor.forClass(String.class);
        verify(kafkaTemplate).send(eq("error-incidents"), eq("fp-123"), payloadCaptor.capture());

        String payload = payloadCaptor.getValue();
        assertThat(payload)
                .contains("\"schemaVersion\":1")
                .contains("\"traceId\":\"trace-1\"")
                .contains("\"fingerprint\":\"fp-123\"")
                .contains("\"serviceName\":\"payment\"");
    }

    @Test
    void publish_whenFingerprintIsBlank_shouldFallbackToTraceIdAsKey() {
        KafkaIncidentProperties properties = new KafkaIncidentProperties(true, "error-incidents", Duration.ofSeconds(5));
        KafkaErrorIncidentPublisher publisher = new KafkaErrorIncidentPublisher(kafkaTemplate, objectMapper, properties);
        ErrorIncidentMessage message = sampleMessage("trace-fallback", " ");

        when(kafkaTemplate.send(eq("error-incidents"), eq("trace-fallback"), anyString()))
                .thenReturn(CompletableFuture.completedFuture(null));

        publisher.publish(message);

        verify(kafkaTemplate).send(eq("error-incidents"), eq("trace-fallback"), anyString());
    }

    @Test
    void publish_whenDisabled_shouldSkipSendingToKafka() {
        KafkaIncidentProperties properties = new KafkaIncidentProperties(false, "error-incidents", Duration.ofSeconds(5));
        KafkaErrorIncidentPublisher publisher = new KafkaErrorIncidentPublisher(kafkaTemplate, objectMapper, properties);

        assertThat(publisher.isEnabled()).isFalse();
        publisher.publish(sampleMessage("trace-1", "fp-1"));

        verifyNoInteractions(kafkaTemplate);
    }

    @Test
    void publish_whenKafkaSendFails_shouldThrowIncidentPublishException() {
        KafkaIncidentProperties properties = new KafkaIncidentProperties(true, "error-incidents", Duration.ofSeconds(5));
        KafkaErrorIncidentPublisher publisher = new KafkaErrorIncidentPublisher(kafkaTemplate, objectMapper, properties);

        CompletableFuture<SendResult<String, String>> failedFuture =
                CompletableFuture.failedFuture(new RuntimeException("Broker unavailable"));
        when(kafkaTemplate.send(eq("error-incidents"), eq("fp-err"), anyString())).thenReturn(failedFuture);

        assertThatThrownBy(() -> publisher.publish(sampleMessage("trace-err", "fp-err")))
                .isInstanceOf(IncidentPublishException.class)
                .hasMessageContaining("error-incidents")
                .hasMessageContaining("trace-err");
    }

    @Test
    void properties_shouldApplySafeDefaultsForBlankTopicAndInvalidTimeout() {
        KafkaIncidentProperties properties = new KafkaIncidentProperties(true, "  ", Duration.ZERO);

        assertThat(properties.topic()).isEqualTo(KafkaIncidentProperties.DEFAULT_TOPIC);
        assertThat(properties.sendTimeout()).isEqualTo(KafkaIncidentProperties.DEFAULT_SEND_TIMEOUT);
    }

    private ErrorIncidentMessage sampleMessage(String traceId, String fingerprint) {
        ErrorIncidentMessage.RootCauseSpan rootCause = new ErrorIncidentMessage.RootCauseSpan(
                "span-1",
                "payment",
                "2.0.2",
                "nodejs",
                "Charge",
                "server",
                500L,
                new ErrorIncidentMessage.ErrorDetails("Error", "Invalid token", "at charge.js:21", null, 2L),
                null,
                null,
                new ErrorIncidentMessage.RpcContext("grpc", "oteldemo.PaymentService", "Charge"),
                null,
                Map.of("app.loyalty.level", "gold"),
                List.of()
        );
        return new ErrorIncidentMessage(
                ErrorIncidentMessage.CURRENT_SCHEMA_VERSION,
                traceId,
                Instant.parse("2026-12-12T15:30:00Z"),
                fingerprint,
                rootCause,
                List.of()
        );
    }
}
