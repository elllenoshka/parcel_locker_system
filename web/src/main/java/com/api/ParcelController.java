package com.api;

import com.api.dto.CreateParcelRequest;
import com.api.dto.CreateParcelResponse;
import com.api.dto.ParcelItemResponse;
import com.api.dto.ParcelPageResponse;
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


    @GetMapping
    public ResponseEntity<ParcelPageResponse> listParcels(
            @RequestHeader("X-User-Id") String senderId,
            @RequestParam(defaultValue = "20") int limit,
            @RequestParam(required = false) String cursor
    ) {
        ParcelPageResponse response = parcelService.listParcels(
                senderId,
                limit,
                cursor
        );

        return ResponseEntity.ok(response);
    }

    @GetMapping("/{id}")
    public ResponseEntity<ParcelItemResponse> getParcelById(
            @RequestHeader("X-User-Id") String senderId,
            @PathVariable String id
    ) {
        ParcelItemResponse response = parcelService.getParcelById(senderId, id);
        return ResponseEntity.ok(response);
    }

}