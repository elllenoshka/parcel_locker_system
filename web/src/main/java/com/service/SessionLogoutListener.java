package com.service;

import com.api.WsConnectionHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Service;

@Service
public class SessionLogoutListener {

    private static final Logger log =
            LoggerFactory.getLogger(SessionLogoutListener.class);

    private final WsConnectionHandler wsConnectionHandler;

    public SessionLogoutListener(WsConnectionHandler wsConnectionHandler) {
        this.wsConnectionHandler = wsConnectionHandler;
    }

    @KafkaListener(
            topics = "${app.ws.logout-topic:ws-session-events}",
            groupId = "${KAFKA_CONSUMER_GROUP_ID:ws-logout-default}"
    )
    public void handleSessionLogout(String sessionId) {
        log.info("Received session.logout for session {}", sessionId);
        wsConnectionHandler.closeByHttpSession(sessionId);
    }
}