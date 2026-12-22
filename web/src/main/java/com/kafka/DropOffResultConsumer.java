
package com.kafka;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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

    private static final String EXPECTED_EVENT_TYPE = "drop_off.completed";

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

        Header eventTypeHeader =
                record.headers().lastHeader("event_type");

        if (eventTypeHeader == null) {
            return;
        }

        String eventType = new String(
                eventTypeHeader.value(),
                StandardCharsets.UTF_8
        );

        if (!EXPECTED_EVENT_TYPE.equals(eventType)) {
            return;
        }

        Header eventIdHeader =
                record.headers().lastHeader("event_id");

        if (eventIdHeader == null) {
            throw new IllegalArgumentException(
                    "Drop-off completion event is missing event_id header"
            );
        }

        String eventId = new String(
                eventIdHeader.value(),
                StandardCharsets.UTF_8
        );

        try {
            JsonNode payload = objectMapper.readTree(record.value());

            String dropId = requiredText(payload, "dropId");
            String parcelId = requiredText(payload, "parcelId");
            String lockerId = requiredText(payload, "lockerId");
            String cellSize = requiredText(payload, "cellSize");

            dropOffResultService.process(
                    eventId,
                    dropId,
                    parcelId,
                    lockerId,
                    cellSize
            );

            log.info(
                    "Drop-off completion event processed: eventId={}, dropId={}, parcelId={}",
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

    private String requiredText(JsonNode payload, String field) {

        JsonNode value = payload.get(field);

        if (value == null || !value.isTextual()
                || value.asText().isBlank()) {
            throw new IllegalArgumentException(
                    "Drop-off event is missing required field: " + field
            );
        }

        return value.asText();
    }
}
