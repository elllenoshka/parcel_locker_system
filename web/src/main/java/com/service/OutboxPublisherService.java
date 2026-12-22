package com.service;

import com.db.entity.OutboxEventEntity;
import com.db.repository.OutboxEventRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;

@Service
public class OutboxPublisherService {

    private final OutboxEventRepository repository;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;
    private final O44Failpoint o44Failpoint;

    @Value("${app.notifications.topic}")
    private String notificationsTopic;

    @Value("${app.outbox.topic}")
    private String topic;

    public OutboxPublisherService(
            OutboxEventRepository repository,
            KafkaTemplate<String, String> kafkaTemplate,
            ObjectMapper objectMapper,
            O44Failpoint o44Failpoint
    ) {
        this.repository = repository;
        this.kafkaTemplate = kafkaTemplate;
        this.objectMapper = objectMapper;
        this.o44Failpoint = o44Failpoint;
    }

    @Scheduled(fixedDelay = 2000)
    @Transactional
    public void publishBatch() {
        List<OutboxEventEntity> events =
                repository.lockUnpublishedBatch(Instant.now(), 20);

        for (OutboxEventEntity event : events) {
            try {
                boolean isNotification =
                        "notification.created".equals(event.getEventType());

                String targetTopic = isNotification
                        ? notificationsTopic
                        : topic;

                String messageKey = event.getEntityId();

                if (isNotification) {
                    JsonNode payload =
                            objectMapper.readTree(event.getPayload());

                    JsonNode userId = payload.get("userId");

                    if (userId == null || userId.isNull()
                            || userId.asText().isBlank()) {
                        throw new IllegalArgumentException(
                                "Notification event has no userId"
                        );
                    }

                    messageKey = userId.asText();
                }

                ProducerRecord<String, String> record =
                        new ProducerRecord<>(
                                targetTopic,
                                messageKey,
                                event.getPayload()
                        );

                record.headers().add(
                        "event_id",
                        event.getId().getBytes(StandardCharsets.UTF_8)
                );

                record.headers().add(
                        "event_type",
                        event.getEventType().getBytes(StandardCharsets.UTF_8)
                );

                record.headers().add(
                        "entity_version",
                        event.getEntityVersion().toString()
                                .getBytes(StandardCharsets.UTF_8)
                );
                o44Failpoint.publisherBeforeSend(event.getId());

                kafkaTemplate.send(record).get(10, TimeUnit.SECONDS);

                event.setPublishedAt(Instant.now());
                event.setLastError(null);

            } catch (Exception e) {
                int attempts = event.getAttempts() == null
                        ? 1
                        : event.getAttempts() + 1;

                event.setAttempts(attempts);

                long delaySeconds = Math.min(
                        300,
                        (long) Math.pow(2, Math.min(attempts, 8))
                );

                event.setNextAttemptAt(
                        Instant.now().plusSeconds(delaySeconds)
                );

                String error = e.getMessage();

                event.setLastError(
                        error == null
                                ? "Kafka publish failed"
                                : error.substring(0, Math.min(error.length(), 1000))
                );
            }
        }
    }
}
