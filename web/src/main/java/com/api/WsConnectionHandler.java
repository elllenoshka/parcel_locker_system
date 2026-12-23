
package com.api;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.lifecycle.ApplicationReadiness;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.io.IOException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

@Component
public class WsConnectionHandler extends TextWebSocketHandler {

    private static final Logger log = LoggerFactory.getLogger(WsConnectionHandler.class);

    @Value("${INSTANCE:unknown}")
    private String instance;

    private final ConcurrentMap<String, WebSocketSession> connections =
            new ConcurrentHashMap<>();

    private final ApplicationReadiness readiness;

    public WsConnectionHandler(ApplicationReadiness readiness) {
        this.readiness = readiness;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        if (!readiness.isReady()) {
            try {
                session.close(new CloseStatus(1012, "Service Restart"));
            } catch (IOException e) {
                log.warn("websocket_rejected_during_shutdown instance={} sessionId={}",
                        instance, session.getId());
            }
            return;
        }

        WebSocketSession safeSession =
                new ConcurrentWebSocketSessionDecorator(
                        session,
                        10_000,
                        512 * 1024
                );

        connections.put(session.getId(), safeSession);
    }

    @Override
    public void afterConnectionClosed(
            WebSocketSession session,
            CloseStatus status
    ) {
        connections.remove(session.getId());
    }

    public void sendToUser(String userId, String message, String notificationId) {
        int localConnections = 0;
        int openConnections = 0;
        int sent = 0;
        int failed = 0;

        for (WebSocketSession session : connections.values()) {
            Object connectedUserId =
                    session.getAttributes().get("userId");

            if (!userId.equals(connectedUserId)) {
                continue;
            }

            localConnections++;
            if (session.isOpen()) {
                openConnections++;
                try {
                    session.sendMessage(new TextMessage(message));
                    sent++;
                } catch (IOException e) {
                    failed++;
                    log.warn("notification_ws_send_failed instance={} notificationId={} error={}",
                            instance, notificationId, e.getClass().getSimpleName());
                    try {
                        session.close(CloseStatus.SERVER_ERROR);
                    } catch (IOException ignored) {
                        // Connection may already be closed.
                    }
                }
            }
        }

        log.info("notification_ws_dispatch instance={} notificationId={} localConnections={} openConnections={} sent={} failed={}",
                instance, notificationId, localConnections, openConnections, sent, failed);
    }

    public void closeByHttpSession(String httpSessionId) {
        connections.values().forEach(session -> {
            Object sessionId = session.getAttributes().get("sessionId");

            if (httpSessionId.equals(sessionId)) {
                try {
                    if (session.isOpen()) {
                        session.close(CloseStatus.POLICY_VIOLATION);
                    }
                } catch (Exception e) {
                    // Connection may already be closed.
                }
            }
        });
    }


    public void closeAllForShutdown() {
        CloseStatus restart = new CloseStatus(1012, "Service Restart");
        connections.values().forEach(session -> {
            try {
                if (session.isOpen()) {
                    session.close(restart);
                }
            } catch (IOException e) {
                log.warn("websocket_shutdown_close_failed instance={} sessionId={} error={}",
                        instance, session.getId(), e.getClass().getSimpleName());
            }
        });
    }

    public int getConnectionCount() {
        return connections.size();
    }
}
