
package com.api;

import com.api.dto.CurrentUserResponse;
import com.service.AuthService;
import com.service.CellService;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/v1/cells")
public class CellController {

    private final AuthService authService;
    private final CellService cellService;

    public CellController(
            AuthService authService,
            CellService cellService
    ) {
        this.authService = authService;
        this.cellService = cellService;
    }

    @PostMapping("/{id}/service")
    public ResponseEntity<Void> takeOutOfService(
            HttpSession session,
            @PathVariable String id
    ) {
        String userId = (String) session.getAttribute("userId");

        if (userId == null) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "A valid session is required."
            );
        }

        CurrentUserResponse user = authService.getCurrentUser(userId);

        if (!"staff".equals(user.role())) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Only staff can take a cell out of service."
            );
        }

        cellService.takeOutOfService(id);

        return ResponseEntity.noContent().build();
    }
}
