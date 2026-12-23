
package com.api;

import com.api.dto.CurrentUserResponse;
import com.api.dto.LoginRequest;
import com.service.AuthService;
import com.service.SessionLogoutPublisher;
import com.service.WsTicketService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/v1/auth")
public class AuthController {

    private final AuthService authService;
    private final WsConnectionHandler wsConnectionHandler;
    private final SessionLogoutPublisher sessionLogoutPublisher;
    private final WsTicketService wsTicketService;

    public AuthController(
            AuthService authService,
            WsConnectionHandler wsConnectionHandler,
            SessionLogoutPublisher sessionLogoutPublisher,
            WsTicketService wsTicketService
    ) {
        this.authService = authService;
        this.wsConnectionHandler = wsConnectionHandler;
        this.sessionLogoutPublisher = sessionLogoutPublisher;
        this.wsTicketService = wsTicketService;
    }

    @PostMapping("/login")
    public ResponseEntity<CurrentUserResponse> login(
            @Valid @RequestBody LoginRequest request,
            HttpServletRequest httpRequest
    ) {
        CurrentUserResponse user = authService.login(request);

        HttpSession session = httpRequest.getSession(true);
        session.setAttribute("userId", user.id());

        return ResponseEntity.ok(user);
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest request) {
        HttpSession session = request.getSession(false);

        if (session == null) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "A valid session is required."
            );
        }

        String sessionId = session.getId();

        // A ticket created before logout must not authorize a later handshake.
        wsTicketService.revokeOutstandingForSession(sessionId);

        // Do not invalidate the HTTP session unless the cross-gateway logout
        // signal has been acknowledged by Kafka.
        sessionLogoutPublisher.publish(sessionId);
        wsConnectionHandler.closeByHttpSession(sessionId);

        session.invalidate();

        return ResponseEntity.noContent().build();
    }
}
