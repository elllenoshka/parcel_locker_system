package com.parcellocker.dpc.api;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class PickupEffectsController {

    private static final String SELECT_EFFECTS = """
            SELECT operation_id, parcel_id, pickup_code, status, created_at
            FROM pickup_code_operations
            WHERE status = 'succeeded'
            """;

    private final JdbcClient jdbc;
    private final String expectedAuthorization;

    public PickupEffectsController(
            JdbcClient jdbc,
            @Value("${app.api-token}") String apiToken) {
        this.jdbc = jdbc;
        this.expectedAuthorization = "Bearer " + apiToken;
    }

    @GetMapping("/effects")
    public ResponseEntity<List<PickupEffect>> getEffects(
            @RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false)
            String authorization,
            @RequestParam(name = "operationId", required = false)
            String operationId) {

        if (!expectedAuthorization.equals(authorization)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .header(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
                    .build();
        }

        if (operationId != null
                && (operationId.isBlank() || operationId.length() > 128)) {
            return ResponseEntity.badRequest().build();
        }

        String operationFilter = operationId == null
                ? ""
                : " AND operation_id = :operationId\n";
        var query = jdbc.sql(
                SELECT_EFFECTS + operationFilter + " ORDER BY created_at, operation_id");

        if (operationId != null) {
            query.param("operationId", operationId);
        }

        List<PickupEffect> effects = query.query((rs, rowNum) -> new PickupEffect(
                rs.getString("operation_id"),
                rs.getString("parcel_id"),
                rs.getString("pickup_code"),
                rs.getString("status"),
                rs.getObject("created_at", OffsetDateTime.class)
                        .withOffsetSameInstant(ZoneOffset.UTC)
        )).list();

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(effects);
    }

    public record PickupEffect(
            String operationId,
            String parcelId,
            String pickupCode,
            String status,
            OffsetDateTime createdAt) {
    }
}
