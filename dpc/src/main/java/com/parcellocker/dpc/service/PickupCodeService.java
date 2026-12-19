package com.parcellocker.dpc.service;

import java.security.SecureRandom;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PickupCodeService {

    private final JdbcTemplate jdbc;

    private final SecureRandom random = new SecureRandom();

    public PickupCodeService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private record ExistingOperation(
            String operationId,
            String eventId,
            String parcelId) {
    }

    @Transactional
    public void issue(
            String eventId,
            String operationId,
            String parcelId) {

        requireId(eventId, "eventId");
        requireId(operationId, "operationId");
        requireId(parcelId, "parcelId");

        // Захист від одночасної генерації кодів.
        jdbc.execute(
                "SELECT pg_advisory_xact_lock(761603001::bigint)");

        List<ExistingOperation> existing = jdbc.query("""
                SELECT operation_id, request_event_id, parcel_id
                FROM pickup_code_operations
                WHERE operation_id = ?
                   OR request_event_id = ?
                """,
                (rs, rowNum) -> new ExistingOperation(
                        rs.getString("operation_id"),
                        rs.getString("request_event_id"),
                        rs.getString("parcel_id")),
                operationId,
                eventId);

        // Повторний запит не створює нового коду.
        if (!existing.isEmpty()) {

            if (existing.size() != 1) {
                throw new IllegalArgumentException(
                        "Conflicting pickup operation identifiers");
            }

            ExistingOperation previous = existing.getFirst();

            if (!previous.operationId().equals(operationId)
                    || !previous.parcelId().equals(parcelId)) {

                throw new IllegalArgumentException(
                        "Pickup operation payload mismatch");
            }

            jdbc.update("""
                    UPDATE pickup_code_operations
                    SET published_at = NULL
                    WHERE operation_id = ?
                    """, operationId);

            return;
        }

        // Код можна видати тільки для успішно закладеної посилки.
        Boolean dropped = jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1
                    FROM drop_offs
                    WHERE parcel_id = ?
                      AND state = 'done'
                )
                """,
                Boolean.class,
                parcelId);

        if (!Boolean.TRUE.equals(dropped)) {

            saveResult(
                    eventId,
                    operationId,
                    parcelId,
                    "failed",
                    null,
                    "PARCEL_NOT_DROPPED",
                    "Parcel is not dropped"
            );

            return;
        }

        String pickupCode = getOrCreateCode(parcelId);

        saveResult(
                eventId,
                operationId,
                parcelId,
                "succeeded",
                pickupCode,
                null,
                null
        );
    }

    private String getOrCreateCode(String parcelId) {

        List<String> existing = jdbc.queryForList("""
                SELECT pickup_code
                FROM pickup_codes
                WHERE parcel_id = ?
                """,
                String.class,
                parcelId);

        if (!existing.isEmpty()) {
            return existing.getFirst();
        }

        for (int attempt = 0; attempt < 100; attempt++) {

            String code = String.format(
                    Locale.ROOT,
                    "%06d",
                    random.nextInt(1_000_000)
            );

            int inserted = jdbc.update("""
                    INSERT INTO pickup_codes
                        (parcel_id, pickup_code)
                    VALUES (?, ?)
                    ON CONFLICT DO NOTHING
                    """,
                    parcelId,
                    code);

            if (inserted == 1) {
                return code;
            }
        }

        throw new IllegalStateException(
                "Unable to generate a unique pickup code");
    }

    private void saveResult(
            String eventId,
            String operationId,
            String parcelId,
            String status,
            String pickupCode,
            String errorCode,
            String errorMessage) {

        jdbc.update("""
                INSERT INTO pickup_code_operations (
                    operation_id,
                    request_event_id,
                    parcel_id,
                    status,
                    pickup_code,
                    error_code,
                    error_message,
                    response_event_id
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """,
                operationId,
                eventId,
                parcelId,
                status,
                pickupCode,
                errorCode,
                errorMessage,
                UUID.randomUUID().toString());
    }

    private void requireId(String value, String field) {

        if (value == null
                || value.isBlank()
                || value.length() > 128) {

            throw new IllegalArgumentException(
                    "Invalid " + field);
        }
    }
}
