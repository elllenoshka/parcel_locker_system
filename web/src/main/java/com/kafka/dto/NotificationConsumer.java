
package com.kafka;

import com.api.WsConnectionHandler;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
public class NotificationConsumer {

    private final WsConnectionHandler wsConnectionHandler;
    private final ObjectMapper objectMapper;

    public NotificationConsumer(
            WsConnectionHandler wsConnectionHandler,
            ObjectMapper objectMapper
    ) {
        this.wsConnectionHandler = wsConnectionHandler;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(
            topics = "${app.notifications.topic}",
            groupId = "${app.notifications.group-id}"
    )
    public void consume(String message) throws Exception {
        JsonNode event = objectMapper.readTree(message);

        String userId = event.path("userId").asText(null);

        if (userId == null || userId.isBlank()) {
            throw new IllegalArgumentException(
                    "Notification event has no userId"
            );
        }

        wsConnectionHandler.sendToUser(userId, message);
    }
}
