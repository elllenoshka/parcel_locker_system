
package com.kafka;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.api.dto.DropOffResultType;
import com.service.DropOffResultService;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;

@Component
public class DropOffResultConsumer {

    private static final Logger log =
            LoggerFactory.getLogger(DropOffResultConsumer.class);

    private final ObjectMapper objectMapper;
    private final DropOffResultService dropOffResultService;

    public DropOffResultConsumer(
            ObjectMapper objectMapper,
            DropOffResultService dropOffResultService
    ) {
        this.objectMapper = objectMapper;
        this.dropOffResultService = dropOffResultService;
    }

    @KafkaListener(
            topics = "${app.outbox.topic}",
            groupId = "${app.kafka.drop-off-result-group-id}"
    )
    public void consume(ConsumerRecord<String, String> record) {

        JsonNode payload = null;
        String eventType = headerText(record, "event_type");

        // V1 compatibility: the old producer placed eventId/eventType in the
        // JSON body and used snake_case payload fields.
        if (eventType == null || eventType.isBlank()) {
            try {
                payload = objectMapper.readTree(record.value());
            } catch (Exception e) {
                throw new IllegalArgumentException("Invalid drop-off event JSON", e);
            }
            eventType = firstText(payload, "eventType", "event_type");
        }

        DropOffResultType resultType = DropOffResultType.fromEventType(eventType);
        if (resultType == null) {
            return;
        }

        if (payload == null) {
            try {
                payload = objectMapper.readTree(record.value());
            } catch (Exception e) {
                throw new IllegalArgumentException("Invalid drop-off event JSON", e);
            }
        }

        String eventId = headerText(record, "event_id");
        if (eventId == null || eventId.isBlank()) {
            eventId = firstText(payload, "eventId", "event_id");
        }
        if (eventId == null || eventId.isBlank()) {
            throw new IllegalArgumentException(
                    "Drop-off result event is missing event_id"
            );
        }

        try {
            String dropId = requiredText(payload, "dropId", "drop_id");
            String parcelId = requiredText(payload, "parcelId", "parcel_id");
            String lockerId = requiredText(payload, "lockerId", "locker_id");
            String cellSize = requiredText(payload, "cellSize", "size");
            String reasonCode = resultType.isFailure()
                    ? requiredText(payload, "reasonCode", "reason_code") : null;

            dropOffResultService.process(
                    eventId,
                    resultType,
                    dropId,
                    parcelId,
                    lockerId,
                    cellSize,
                    reasonCode
            );

            log.info(
                    "Drop-off result processed: eventId={}, dropId={}, parcelId={}",
                    eventId,
                    dropId,
                    parcelId
            );

        } catch (Exception e) {
            log.error(
                    "Failed to process drop-off event: eventId={}",
                    eventId,
                    e
            );

            throw new IllegalStateException(
                    "Failed to process drop-off event: " + eventId,
                    e
            );
        }
    }

    private String headerText(
            ConsumerRecord<String, String> record,
            String name
    ) {
        Header header = record.headers().lastHeader(name);
        if (header == null || header.value() == null) {
            return null;
        }
        return new String(header.value(), StandardCharsets.UTF_8);
    }

    private String firstText(JsonNode payload, String currentName, String legacyName) {
        String value = optionalText(payload, currentName);
        return value == null ? optionalText(payload, legacyName) : value;
    }

    private String optionalText(JsonNode payload, String field) {
        JsonNode value = payload.get(field);
        return value != null && value.isTextual() && !value.asText().isBlank()
                ? value.asText() : null;
    }

    private String requiredText(
            JsonNode payload,
            String currentName,
            String legacyName
    ) {
        String value = firstText(payload, currentName, legacyName);
        if (value == null) {
            throw new IllegalArgumentException(
                    "Drop-off event is missing required field: " + currentName
            );
        }
        return value;
    }
}
