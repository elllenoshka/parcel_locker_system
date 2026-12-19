package com.parcellocker.dpc.service;

import java.nio.charset.StandardCharsets;
import java.util.List;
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

import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@Service
@ConditionalOnProperty(
        name = "app.pickup.enabled",
        havingValue = "true"
)
public class PickupCodeResultPublisher {

    private final JdbcTemplate jdbc;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final JsonMapper mapper;
    private final String resultTopic;

    public PickupCodeResultPublisher(
            JdbcTemplate jdbc,
            KafkaTemplate<String, String> kafkaTemplate,
            JsonMapper mapper,
            @Value("${app.pickup.result-topic}")
            String resultTopic) {

        this.jdbc = jdbc;
        this.kafkaTemplate = kafkaTemplate;
        this.mapper = mapper;
        this.resultTopic = resultTopic;
    }

    private record PendingResult(
            String operationId,
            String parcelId,
            String status,
            String pickupCode,
            String errorCode,
            String errorMessage,
            String responseEventId) {
    }

    @Scheduled(
            fixedDelayString = "${app.pickup.publish-delay-ms:1000}"
    )
    @Transactional
    public void publishPending() {

        List<PendingResult> results = jdbc.query("""
                SELECT operation_id,
                       parcel_id,
                       status,
                       pickup_code,
                       error_code,
                       error_message,
                       response_event_id
                FROM pickup_code_operations
                WHERE published_at IS NULL
                ORDER BY created_at, operation_id
                LIMIT 1
                FOR UPDATE SKIP LOCKED
                """,
                (rs, rowNum) -> new PendingResult(
                        rs.getString("operation_id"),
                        rs.getString("parcel_id"),
                        rs.getString("status"),
                        rs.getString("pickup_code"),
                        rs.getString("error_code"),
                        rs.getString("error_message"),
                        rs.getString("response_event_id")
                ));

        for (PendingResult result : results) {
            publish(result);
        }
    }

    private void publish(PendingResult result) {

        ObjectNode payload = mapper.createObjectNode();

        payload.put("eventId", result.responseEventId());
        payload.put("operationId", result.operationId());
        payload.put("parcelId", result.parcelId());
        payload.put("operationType", "pickup_code.issue");
        payload.put("status", result.status());

        String eventType;

        if ("succeeded".equals(result.status())) {

            payload.put("pickupCode", result.pickupCode());

            eventType = "pickup_code.issue.succeeded";

        } else {

            ObjectNode error = payload.putObject("error");

            error.put("code", result.errorCode());
            error.put("message", result.errorMessage());

            eventType = "pickup_code.issue.failed";
        }

        ProducerRecord<String, String> record =
                new ProducerRecord<>(
                        resultTopic,
                        result.parcelId(),
                        payload.toString()
                );

        record.headers().add(
                "event_id",
                result.responseEventId()
                        .getBytes(StandardCharsets.UTF_8)
        );

        record.headers().add(
                "event_type",
                eventType.getBytes(StandardCharsets.UTF_8)
        );

        try {
            kafkaTemplate.send(record)
                    .get(10, TimeUnit.SECONDS);

        } catch (InterruptedException e) {

            Thread.currentThread().interrupt();

            throw new IllegalStateException(
                    "Pickup result publishing interrupted", e
            );

        } catch (Exception e) {

            throw new IllegalStateException(
                    "Unable to publish pickup result", e
            );
        }

        // Позначаємо результат надісланим лише після ACK від Kafka.
        jdbc.update("""
                UPDATE pickup_code_operations
                SET published_at = now()
                WHERE operation_id = ?
                """,
                result.operationId());
    }
}

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(
        name = "app.pickup.enabled",
        havingValue = "true"
)
class PickupCodeSchedulingConfiguration {
}
