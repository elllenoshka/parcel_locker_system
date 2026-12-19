package com.parcellocker.dpc.service;

import java.nio.charset.StandardCharsets;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Component
@ConditionalOnProperty(
        name = "app.pickup.enabled",
        havingValue = "true"
)
public class PickupCodeRequestConsumer {

    private final PickupCodeService pickupCodeService;
    private final JsonMapper mapper;

    public PickupCodeRequestConsumer(
            PickupCodeService pickupCodeService,
            JsonMapper mapper) {

        this.pickupCodeService = pickupCodeService;
        this.mapper = mapper;
    }

    @KafkaListener(
            topics = "${app.pickup.request-topic}"
    )
    public void consume(ConsumerRecord<String, String> record) {

        String eventType = readHeader(record, "event_type");

        // Інші події з топіка не обробляємо.
        if (!"pickup_code.issue.requested".equals(eventType)) {
            return;
        }

        String eventId = readHeader(record, "event_id");

        if (eventId == null || eventId.isBlank()) {
            throw new IllegalArgumentException(
                    "Missing event_id header"
            );
        }

        JsonNode payload = mapper.readTree(record.value());

        String operationId = requireField(payload, "operationId");
        String parcelId = requireField(payload, "parcelId");
        String operationType = requireField(payload, "operationType");

        if (!"pickup_code.issue".equals(operationType)) {
            throw new IllegalArgumentException(
                    "Invalid operation type"
            );
        }

        pickupCodeService.issue(
                eventId,
                operationId,
                parcelId
        );
    }

    private String readHeader(
            ConsumerRecord<String, String> record,
            String name) {

        Header header = record.headers().lastHeader(name);

        if (header == null || header.value() == null) {
            return null;
        }

        return new String(
                header.value(),
                StandardCharsets.UTF_8
        );
    }

    private String requireField(
            JsonNode payload,
            String name) {

        JsonNode field = payload.path(name);

        if (!field.isString() || field.asText().isBlank()) {
            throw new IllegalArgumentException(
                    "Missing or invalid field: " + name
            );
        }

        return field.asText();
    }
}
