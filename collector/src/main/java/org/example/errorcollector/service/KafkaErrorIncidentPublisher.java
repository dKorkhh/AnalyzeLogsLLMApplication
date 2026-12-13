package org.example.errorcollector.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.example.errorcollector.config.KafkaIncidentProperties;
import org.example.errorcollector.dto.ErrorIncidentMessage;
import org.example.errorcollector.exception.IncidentPublishException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.util.concurrent.TimeUnit;

@Slf4j
@Service
@RequiredArgsConstructor
public class KafkaErrorIncidentPublisher implements ErrorIncidentPublisher {

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;
    private final KafkaIncidentProperties properties;

    @Override
    public boolean isEnabled() {
        return properties.enabled();
    }

    @Override
    public void publish(ErrorIncidentMessage incident) {
        if (!properties.enabled()) {
            log.debug("Kafka incident publishing is disabled; skipping traceId={}", incident.traceId());
            return;
        }

        String key = resolveMessageKey(incident);
        String payload = serialize(incident);

        try {
            SendResult<String, String> result = kafkaTemplate
                    .send(properties.topic(), key, payload)
                    .get(properties.sendTimeout().toMillis(), TimeUnit.MILLISECONDS);

            RecordMetadata metadata = result != null ? result.getRecordMetadata() : null;
            if (metadata != null) {
                log.debug("Published error incident to topic={} partition={} offset={} traceId={} fingerprint={}",
                        metadata.topic(), metadata.partition(), metadata.offset(),
                        incident.traceId(), incident.fingerprint());
            } else {
                log.debug("Published error incident to topic={} traceId={} fingerprint={}",
                        properties.topic(), incident.traceId(), incident.fingerprint());
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IncidentPublishException(
                    "Interrupted while publishing error incident for traceId=" + incident.traceId(), ex);
        } catch (Exception ex) {
            throw new IncidentPublishException(
                    "Failed to publish error incident to Kafka topic '" + properties.topic()
                            + "' for traceId=" + incident.traceId(), ex);
        }
    }

    private String resolveMessageKey(ErrorIncidentMessage incident) {
        if (incident.fingerprint() != null && !incident.fingerprint().isBlank()) {
            return incident.fingerprint();
        }
        return incident.traceId();
    }

    private String serialize(ErrorIncidentMessage incident) {
        try {
            return objectMapper.writeValueAsString(incident);
        } catch (Exception ex) {
            throw new IncidentPublishException(
                    "Failed to serialize error incident for traceId=" + incident.traceId(), ex);
        }
    }
}
