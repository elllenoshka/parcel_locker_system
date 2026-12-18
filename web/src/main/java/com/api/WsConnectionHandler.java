package com.api;

import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

@Component
public class WsConnectionHandler extends TextWebSocketHandler {

    private final ConcurrentMap<String, WebSocketSession> connections =
            new ConcurrentHashMap<>();

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        connections.put(session.getId(), session);
    }

    @Override
    public void afterConnectionClosed(
            WebSocketSession session,
            CloseStatus status
    ) {
        connections.remove(session.getId());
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

    public int getConnectionCount() {
        return connections.size();
    }
}
