package com.parcellocker.dpc.service;

import java.sql.Types;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.parcellocker.dpc.api.ApiException;
import com.parcellocker.dpc.api.DropOffRequest;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RayEffectService {

    private final JdbcClient jdbc;

    public RayEffectService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record EffectDecision(
            @JsonProperty("drop_id") String dropId,
            String decision,
            String reason,
            boolean replayed) {
    }

    private record PendingDrop(
            String parcelId,
            String lockerId,
            String size,
            String state) {
    }

    @Transactional
    public EffectDecision accept(DropOffRequest request) {

        var drop = jdbc.sql("""
                SELECT parcel_id, locker_id, size, state
                FROM drop_offs
                WHERE drop_id = :dropId
                FOR UPDATE
                """)
                .param("dropId", request.dropId())
                .query((rs, rowNum) -> new PendingDrop(
                        rs.getString("parcel_id"),
                        rs.getString("locker_id"),
                        rs.getString("size"),
                        rs.getString("state")))
                .optional()
                .orElseThrow(() -> new ApiException(
                        HttpStatus.NOT_FOUND,
                        "Drop-off not found",
                        "Unknown drop_id"));

        if (!drop.parcelId().equals(request.parcelId())
                || !drop.lockerId().equals(request.lockerId())
                || !drop.size().equals(request.size())) {

            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "Effect conflict",
                    "Effect does not match the accepted request");
        }

        var existing = jdbc.sql("""
                SELECT decision, reason
                FROM drop_off_effects
                WHERE drop_id = :dropId
                """)
                .param("dropId", request.dropId())
                .query((rs, rowNum) -> new EffectDecision(
                        request.dropId(),
                        rs.getString("decision"),
                        rs.getString("reason"),
                        true))
                .optional();

        if (existing.isPresent()) {
            return existing.get();
        }

        if (!"queued".equals(drop.state())
                && !"processing".equals(drop.state())) {

            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "Invalid drop-off state",
                    "Drop-off has already been finalized");
        }

        int updated = jdbc.sql("""
                UPDATE locker_cells
                SET used = used + 1
                WHERE locker_id = :lockerId
                  AND size = :size
                  AND used < total
                """)
                .param("lockerId", request.lockerId())
                .param("size", request.size())
                .update();

        String decision = updated == 1 ? "done" : "rejected";

        String reason = updated == 1 ? null : "no free cells";

        jdbc.sql("""
                INSERT INTO drop_off_effects
                    (drop_id, decision, reason)
                VALUES (:dropId, :decision, :reason)
                """)
                .param("dropId", request.dropId())
                .param("decision", decision)
                .param("reason", reason, Types.VARCHAR)
                .update();

        jdbc.sql("""
                UPDATE drop_offs
                SET state = :decision,
                    reason = :reason,
                    updated_at = now()
                WHERE drop_id = :dropId
                """)
                .param("dropId", request.dropId())
                .param("decision", decision)
                .param("reason", reason, Types.VARCHAR)
                .update();

        return new EffectDecision(
                request.dropId(),
                decision,
                reason,
                false
        );
    }
}
