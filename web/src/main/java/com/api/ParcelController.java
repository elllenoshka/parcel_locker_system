package com.api;

import com.api.dto.CreateParcelRequest;
import com.api.dto.CreateParcelResponse;
import com.service.ParcelService;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;


@RestController
@RequestMapping("/v1/parcels")
public class ParcelController {

    private final ParcelService parcelService;

    public ParcelController(ParcelService parcelService) {
        this.parcelService = parcelService;
    }

    @PostMapping
    public ResponseEntity<CreateParcelResponse> createParcel(
            @RequestHeader("X-User-Id") String senderId,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody CreateParcelRequest request
    ) {
        CreateParcelResponse response = parcelService.createParcel(
                senderId,
                idempotencyKey,
                request
        );

        return ResponseEntity
                .status(HttpStatus.CREATED)
                .header(HttpHeaders.LOCATION, "/v1/parcels/" + response.id())
                .body(response);
    }
}