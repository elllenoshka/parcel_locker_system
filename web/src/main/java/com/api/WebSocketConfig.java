package com.api;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

@Configuration
@EnableWebSocket
public class WebSocketConfig implements WebSocketConfigurer {

    private final WsConnectionHandler connectionHandler;
    private final WsHandshakeInterceptor handshakeInterceptor;

    public WebSocketConfig(
            WsConnectionHandler connectionHandler,
            WsHandshakeInterceptor handshakeInterceptor
    ) {
        this.connectionHandler = connectionHandler;
        this.handshakeInterceptor = handshakeInterceptor;
    }

    @Override
    public void registerWebSocketHandlers(
            WebSocketHandlerRegistry registry
    ) {
        registry.addHandler(connectionHandler, "/v1/ws")
                .addInterceptors(handshakeInterceptor)
                .setAllowedOrigins("http://localhost:63342");
    }
}
