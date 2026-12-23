package com.api;

import com.service.WsTicketService;
import com.lifecycle.ApplicationReadiness;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.Map;

@Component
public class WsHandshakeInterceptor implements HandshakeInterceptor {

    private static final String ALLOWED_ORIGIN =
            "http://localhost:63342";

    private final WsTicketService ticketService;
    private final ApplicationReadiness readiness;

    public WsHandshakeInterceptor(
            WsTicketService ticketService,
            ApplicationReadiness readiness
    ) {
        this.ticketService = ticketService;
        this.readiness = readiness;
    }

    @Override
    public boolean beforeHandshake(
            ServerHttpRequest request,
            ServerHttpResponse response,
            WebSocketHandler wsHandler,
            Map<String, Object> attributes
    ) {
        if (!readiness.isReady()) {
            response.setStatusCode(HttpStatus.SERVICE_UNAVAILABLE);
            return false;
        }

        String origin = request.getHeaders().getOrigin();

        if (!ALLOWED_ORIGIN.equals(origin)) {
            response.setStatusCode(HttpStatus.FORBIDDEN);
            return false;
        }

        String ticket = UriComponentsBuilder
                .fromUri(request.getURI())
                .build()
                .getQueryParams()
                .getFirst("ticket");

        WsTicketService.TicketPrincipal principal =
                ticketService.consumeTicket(ticket);

        if (principal == null) {
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            return false;
        }

        attributes.put("userId", principal.userId());
        attributes.put("sessionId", principal.sessionId());

        return true;
    }

    @Override
    public void afterHandshake(
            ServerHttpRequest request,
            ServerHttpResponse response,
            WebSocketHandler wsHandler,
            Exception exception
    ) {
        // No additional action required.
    }
}
