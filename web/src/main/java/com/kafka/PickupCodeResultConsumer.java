package com.kafka;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.service.PickupCodeResultService;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;

@Component
public class PickupCodeResultConsumer {

    private final PickupCodeResultService resultService;
    private final ObjectMapper objectMapper;

    public PickupCodeResultConsumer(
            PickupCodeResultService resultService,
            ObjectMapper objectMapper
    ) {
        this.resultService = resultService;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(
            topics = "${app.pickup-results.topic}",
            groupId = "${app.pickup-results.group-id}"
    )
    public void consume(
            String message,
            @Header("event_id") String eventId,
            @Header("event_type") String eventType
    ) throws Exception {

        if (!"pickup_code.issue.succeeded".equals(eventType)
                && !"pickup_code.issue.failed".equals(eventType)) {
            throw new IllegalArgumentException(
                    "Unexpected event type: " + eventType
            );
        }

        JsonNode payload = objectMapper.readTree(message);

        String operationId = payload.path("operationId").asText(null);

        if (operationId == null || operationId.isBlank()) {
            throw new IllegalArgumentException(
                    "Pickup result has no operationId"
            );
        }

        if (eventId == null || eventId.isBlank()
                || !eventId.equals(payload.path("eventId").asText(null))) {
            throw new IllegalArgumentException(
                    "Invalid pickup result eventId"
            );
        }

        String expectedStatus =
                "pickup_code.issue.succeeded".equals(eventType)
                        ? "succeeded"
                        : "failed";

        if (!expectedStatus.equals(payload.path("status").asText())) {
            throw new IllegalArgumentException(
                    "Pickup result status does not match event type"
            );
        }

        resultService.complete(eventId, operationId, message);
    }
}