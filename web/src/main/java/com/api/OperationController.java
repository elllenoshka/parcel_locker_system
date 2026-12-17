package com.api;

import com.api.dto.OperationResponse;
import com.db.entity.OperationEntity;
import com.service.OperationService;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/v1")
public class OperationController {

    private final OperationService operationService;

    public OperationController(OperationService operationService) {
        this.operationService = operationService;
    }

    @PostMapping("/parcels/{id}/pickup-codes")
    public ResponseEntity<OperationResponse> createPickupCode(
            @PathVariable String id,
            @RequestHeader(value = "Idempotency-Key", required = false)
            String idempotencyKey,
            HttpSession session
    ) {
        Object userIdAttribute = session.getAttribute("userId");

        if (userIdAttribute == null) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Authentication required"
            );
        }

        OperationEntity operation = operationService.createPickupCodeOperation(
                userIdAttribute.toString(),
                id,
                idempotencyKey
        );

        return ResponseEntity.accepted()
                .header(HttpHeaders.LOCATION,
                        "/v1/operations/" + operation.getId())
                .header("Retry-After", "2")
                .body(OperationResponse.from(operation));
    }

    @GetMapping("/operations/{id}")
    public ResponseEntity<OperationResponse> getOperation(
            @PathVariable String id,
            HttpSession session
    ) {
        Object userIdAttribute = session.getAttribute("userId");

        if (userIdAttribute == null) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Authentication required"
            );
        }

        OperationEntity operation = operationService.getOperation(
                id,
                userIdAttribute.toString()
        );

        return ResponseEntity.ok(OperationResponse.from(operation));
    }
}
