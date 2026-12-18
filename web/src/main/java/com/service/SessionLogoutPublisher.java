package com.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;

import java.util.concurrent.TimeUnit;

@Service
public class SessionLogoutPublisher {

    private static final Logger log =
            LoggerFactory.getLogger(SessionLogoutPublisher.class);

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final String topic;

    public SessionLogoutPublisher(
            KafkaTemplate<String, String> kafkaTemplate,
            @Value("${app.ws.logout-topic:ws-session-events}") String topic) {
        this.kafkaTemplate = kafkaTemplate;
        this.topic = topic;
    }

    public void publish(String sessionId) {
        try {
            kafkaTemplate.send(topic, sessionId, sessionId)
                    .get(5, TimeUnit.SECONDS);

            log.info("Published session.logout for session {}", sessionId);

        } catch (Exception e) {
            log.error("Failed to publish session.logout for session {}", sessionId, e);
        }
    }
}