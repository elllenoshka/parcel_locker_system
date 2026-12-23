package com.api;

import com.lifecycle.ApplicationReadiness;
import org.junit.jupiter.api.Test;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketSession;

import java.io.IOException;

import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WsConnectionHandlerShutdownTest {

    @Test
    void closesEveryOpenSocketWithServiceRestartCode() throws IOException {
        WebSocketSession session = mock(WebSocketSession.class);
        when(session.getId()).thenReturn("socket-1");
        when(session.isOpen()).thenReturn(true);

        ApplicationReadiness readiness = new ApplicationReadiness();
        readiness.onApplicationReady(null);
        WsConnectionHandler handler = new WsConnectionHandler(readiness);
        handler.afterConnectionEstablished(session);
        handler.closeAllForShutdown();

        verify(session).close(argThat(status ->
                status.getCode() == 1012
                        && "Service Restart".equals(status.getReason())));
    }
}
