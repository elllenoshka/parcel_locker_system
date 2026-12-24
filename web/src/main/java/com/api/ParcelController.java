
package com.api;

import com.api.dto.*;
import com.db.entity.OperationEntity;
import com.service.OperationService;
import com.service.ParcelRedirectService;
import com.service.ParcelService;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@Validated
@RestController
@RequestMapping("/v1/parcels")
public class ParcelController {

    private final ParcelService parcelService;
    private final ParcelRedirectService parcelRedirectService;
    private final OperationService operationService;

    public ParcelController(
            ParcelService parcelService,
            ParcelRedirectService parcelRedirectService,
            OperationService operationService
    ) {
        this.parcelService = parcelService;
        this.parcelRedirectService = parcelRedirectService;
        this.operationService = operationService;
    }

    @PostMapping
    public ResponseEntity<CreateParcelResponse> createParcel(
            HttpSession session,
            @RequestHeader("Idempotency-Key")
            @jakarta.validation.constraints.Size(
                    min = 8,
                    max = 128,
                    message = "Idempotency-Key must contain between 8 and 128 characters."
            )
            String idempotencyKey,
            @Valid @RequestBody CreateParcelRequest request,
            @RequestHeader(
                    name = "X-Test-Fail-After-Commit",
                    required = false
            ) Boolean failAfterCommit
    ) {
        String senderId = getUserId(session);

        CreateParcelResponse response = parcelService.createParcel(
                senderId,
                idempotencyKey,
                request
        );

        if (Boolean.TRUE.equals(failAfterCommit)) {
            Runtime.getRuntime().halt(137);
        }

        return ResponseEntity
                .status(HttpStatus.CREATED)
                .header(HttpHeaders.LOCATION, "/v1/parcels/" + response.id())
                .body(response);
    }

    @GetMapping
    public ResponseEntity<ParcelPageResponse> listParcels(
            HttpSession session,
            @RequestParam(defaultValue = "20") int limit,
            @RequestParam(required = false) String cursor
    ) {
        String senderId = getUserId(session);

        ParcelPageResponse response = parcelService.listParcels(
                senderId,
                limit,
                cursor
        );

        return ResponseEntity.ok(response);
    }


    @GetMapping("/{id}")
    public ResponseEntity<ParcelItemResponse> getParcelById(
            HttpSession session,
            @PathVariable String id
    ) {
        String senderId = getUserId(session);

        ParcelWithVersion result =
                parcelService.getParcelWithVersion(senderId, id);

        return ResponseEntity.ok()
                .header(HttpHeaders.ETAG, "\"" + result.version() + "\"")
                .body(result.response());
    }


    @PatchMapping("/{id}")
    public ResponseEntity<ParcelItemResponse> updateRecipientPhone(
            HttpSession session,
            @PathVariable String id,
            @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch,
            @Valid @RequestBody UpdateRecipientPhoneRequest request
    ) {
        String senderId = getUserId(session);

        if (ifMatch == null || ifMatch.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.PRECONDITION_REQUIRED,
                    "If-Match header is required."
            );
        }

        if (!ifMatch.matches("\"[0-9]+\"")) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "If-Match must contain a quoted version number."
            );
        }

        Long expectedVersion;

        try {
            expectedVersion = Long.parseLong(
                    ifMatch.substring(1, ifMatch.length() - 1)
            );
        } catch (NumberFormatException e) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "If-Match version is invalid."
            );
        }

        Long newVersion = parcelService.updateRecipientPhone(
                senderId,
                id,
                request.recipientPhone(),
                expectedVersion
        );

        ParcelItemResponse response = parcelService.getParcelById(senderId, id);

        return ResponseEntity.ok()
                .header(HttpHeaders.ETAG, "\"" + newVersion + "\"")
                .body(response);
    }

    @PostMapping("/{id}/drop-off")
    public ResponseEntity<OperationResponse> dropOffParcel(
            HttpSession session,
            @PathVariable String id,
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey
    ) {
        String senderId = getUserId(session);

        OperationEntity operation = operationService.createDropOffOperation(
                senderId, id, idempotencyKey
        );
        parcelService.submitDropOffOperation(
                senderId, id, idempotencyKey, operation.getId()
        );
        operationService.markDropOffRunning(operation.getId());
        // The DPC result event can arrive before the HTTP submission returns.
        // Reload so the 202 body does not return a stale pending version.
        OperationEntity currentOperation = operationService.getOperation(
                operation.getId(), senderId
        );

        return ResponseEntity.accepted()
                .header(HttpHeaders.LOCATION, "/v1/operations/" + operation.getId())
                .header("Retry-After", "2")
                .body(OperationResponse.from(currentOperation));
    }


    @PostMapping("/{id}/redirect")
    public ResponseEntity<ParcelItemResponse> redirectParcel(
            HttpSession session,
            @PathVariable String id,
            @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch,
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody RedirectParcelRequest request
    ) {
        String userId = getUserId(session);
        String role = (String) session.getAttribute("role");
        boolean isStaff = "staff".equalsIgnoreCase(role);

        if (ifMatch == null || ifMatch.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.PRECONDITION_REQUIRED,
                    "If-Match header is required."
            );
        }

        if (!ifMatch.matches("\"[0-9]+\"")) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "If-Match must contain a quoted version number."
            );
        }

        long expectedVersion;
        try {
            expectedVersion = Long.parseLong(
                    ifMatch.substring(1, ifMatch.length() - 1)
            );
        } catch (NumberFormatException exception) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "If-Match version is invalid."
            );
        }

        ParcelWithVersion result = parcelRedirectService.redirect(
                userId,
                id,
                request.targetLockerId(),
                idempotencyKey,
                expectedVersion
        );

        return ResponseEntity.ok()
                .header(HttpHeaders.ETAG, "\"" + result.version() + "\"")
                .body(result.response());
    }

    @PostMapping("/{id}/cancel")
    public ResponseEntity<ParcelItemResponse> cancelParcel(
            HttpSession session,
            @PathVariable String id
    ) {
        String senderId = getUserId(session);

        ParcelWithVersion result = parcelService.cancelParcel(senderId, id);

        return ResponseEntity.ok()
                .header(HttpHeaders.ETAG, "\"" + result.version() + "\"")
                .body(result.response());
    }

    private String getUserId(HttpSession session) {
        String userId = (String) session.getAttribute("userId");

        if (userId == null) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "A valid session is required."
            );
        }

        return userId;
    }
}
