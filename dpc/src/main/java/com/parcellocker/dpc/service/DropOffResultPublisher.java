package com.parcellocker.dpc.service;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

import org.apache.kafka.clients.producer.ProducerRecord;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnProperty(name = "app.dropoff.events.enabled", havingValue = "true")
public class DropOffResultPublisher {

    private final JdbcTemplate jdbc;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final String topic;

    public DropOffResultPublisher(
            JdbcTemplate jdbc,
            KafkaTemplate<String, String> kafkaTemplate,
            @Value("${app.dropoff.events.topic:parcel-events}") String topic) {
        this.jdbc = jdbc;
        this.kafkaTemplate = kafkaTemplate;
        this.topic = topic;
    }

    private record PendingResult(
            String dropId,
            String eventId,
            String eventType,
            String parcelId,
            String payload) {
    }

    @Scheduled(fixedDelayString = "${app.dropoff.events.publish-delay-ms:1000}")
    @Transactional
    public void publishPending() {
        var pending = jdbc.query("""
                SELECT drop_id, event_id, event_type,
                       payload ->> 'parcelId' AS parcel_id,
                       payload::text AS payload
                FROM drop_off_outbox
                WHERE published_at IS NULL
                ORDER BY created_at, drop_id
                LIMIT 1
                FOR UPDATE SKIP LOCKED
                """,
                (rs, rowNum) -> new PendingResult(
                        rs.getString("drop_id"),
                        rs.getString("event_id"),
                        rs.getString("event_type"),
                        rs.getString("parcel_id"),
                        rs.getString("payload")));

        if (pending.isEmpty()) {
            return;
        }

        PendingResult result = pending.getFirst();
        var record = new ProducerRecord<>(
                topic, result.parcelId(), result.payload());

        record.headers().add(
                "event_id",
                result.eventId().getBytes(StandardCharsets.UTF_8));
        record.headers().add(
                "event_type",
                result.eventType().getBytes(StandardCharsets.UTF_8));

        try {
            kafkaTemplate.send(record).get(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(
                    "Drop-off result publishing interrupted", e);
        } catch (Exception e) {
            throw new IllegalStateException(
                    "Unable to publish drop-off result " + result.dropId(), e);
        }

        jdbc.update("""
                UPDATE drop_off_outbox
                SET published_at = now()
                WHERE drop_id = ?
                """, result.dropId());
    }
}

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "app.dropoff.events.enabled", havingValue = "true")
class DropOffEventsSchedulingConfiguration {
}
