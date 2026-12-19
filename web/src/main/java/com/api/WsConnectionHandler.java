
package com.api;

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

    private final ConcurrentMap<String, WebSocketSession> connections =
            new ConcurrentHashMap<>();

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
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

    public void sendToUser(String userId, String message) {
        connections.values().forEach(session -> {
            Object connectedUserId =
                    session.getAttributes().get("userId");

            if (userId.equals(connectedUserId) && session.isOpen()) {
                try {
                    session.sendMessage(new TextMessage(message));
                } catch (IOException e) {
                    try {
                        session.close(CloseStatus.SERVER_ERROR);
                    } catch (IOException ignored) {
                        // Connection may already be closed.
                    }
                }
            }
        });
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
