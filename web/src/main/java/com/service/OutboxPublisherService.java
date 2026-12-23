package com.service;

import com.db.entity.OutboxEventEntity;
import com.db.repository.OutboxEventRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

@Service
public class OutboxPublisherService {

    private static final Logger log =
            LoggerFactory.getLogger(OutboxPublisherService.class);

    private final OutboxEventRepository repository;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;
    private final ReentrantLock lifecycleLock = new ReentrantLock();

    private volatile boolean stopping;

    @Value("${app.notifications.topic}")
    private String notificationsTopic;

    @Value("${app.outbox.topic}")
    private String topic;

    public OutboxPublisherService(
            OutboxEventRepository repository,
            KafkaTemplate<String, String> kafkaTemplate,
            ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager
    ) {
        this.repository = repository;
        this.kafkaTemplate = kafkaTemplate;
        this.objectMapper = objectMapper;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.transactionTemplate.setTimeout(30);
    }

    @Scheduled(fixedDelay = 2000)
    public void publishBatch() {
        lifecycleLock.lock();
        try {
            if (stopping) {
                return;
            }

            // Keep the lock until the transaction has committed or rolled back.
            transactionTemplate.execute(status -> {
                publishBatchInTransaction();
                return null;
            });
        } finally {
            lifecycleLock.unlock();
        }
    }

    public void stopAndAwait() {
        stopping = true;

        boolean acquired = false;
        try {
            acquired = lifecycleLock.tryLock(25, TimeUnit.SECONDS);
            if (!acquired) {
                log.warn("outbox_shutdown_wait_timeout");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("outbox_shutdown_wait_interrupted");
        } finally {
            if (acquired) {
                lifecycleLock.unlock();
            }
        }
    }

    private void publishBatchInTransaction() {
        List<OutboxEventEntity> events =
                repository.lockUnpublishedBatch(Instant.now(), 20);

        for (OutboxEventEntity event : events) {
            if (stopping) {
                break;
            }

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