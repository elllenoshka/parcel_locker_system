package com.kafka.dto;

import com.api.WsConnectionHandler;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
public class NotificationConsumer {

    private static final Logger log = LoggerFactory.getLogger(NotificationConsumer.class);

    @Value("${INSTANCE:unknown}")
    private String instance;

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

        String notificationId = event.path("notificationId").asText(null);
        log.info("notification_received instance={} notificationId={}",
                instance, notificationId);

        wsConnectionHandler.sendToUser(userId, message, notificationId);
    }
}
