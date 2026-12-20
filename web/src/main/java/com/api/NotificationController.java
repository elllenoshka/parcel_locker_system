package com.api;

import com.api.dto.NotificationHeadResponse;
import com.api.dto.NotificationPageResponse;
import com.service.NotificationService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/v1/me/notifications")
public class NotificationController {

    private final NotificationService notificationService;

    public NotificationController(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    @GetMapping("/head")
    public ResponseEntity<NotificationHeadResponse> head(
            HttpServletRequest request) {

        String userId = getCurrentUserId(request);

        return ResponseEntity.ok(notificationService.head(userId));
    }

    @GetMapping
    public ResponseEntity<NotificationPageResponse> history(
            HttpServletRequest request,
            @RequestParam(defaultValue = "0") long after,
            @RequestParam(required = false) Long through,
            @RequestParam(defaultValue = "50") int limit) {

        String userId = getCurrentUserId(request);

        return ResponseEntity.ok(
                notificationService.history(userId, after, through, limit)
        );
    }

    private String getCurrentUserId(HttpServletRequest request) {
        HttpSession session = request.getSession(false);

        if (session == null || session.getAttribute("userId") == null) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "A valid session is required."
            );
        }

        return (String) session.getAttribute("userId");
    }
}
