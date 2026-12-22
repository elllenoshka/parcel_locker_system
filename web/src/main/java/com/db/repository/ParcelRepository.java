package com.db.repository;

import com.db.entity.ParcelEntity;
import com.db.projection.ParcelListRow;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public interface ParcelRepository extends JpaRepository<ParcelEntity, String> {

    @Query(value = """
            SELECT
                p.id AS "id",
                c.locker_id AS "lockerId",
                p.cell_id AS "cellId",
                p.recipient_phone AS "recipientPhone",
                p.weight_g AS "weightG",
                p.size AS "size",
                p.status AS "status",
                p.version AS "version",
                p.created_at AS "createdAt",
                p.expires_at AS "expiresAt"
            FROM parcel p
            JOIN cell c ON c.id = p.cell_id
            WHERE EXISTS (
                    SELECT 1
                    FROM app_user u
                    WHERE u.id = :userId AND u.role = 'staff'
                )
                OR p.sender_id = :userId
                OR (
                        p.recipient_phone IS NOT NULL
                        AND p.recipient_phone = (
                            SELECT u.phone
                            FROM app_user u
                            WHERE u.id = :userId AND u.phone IS NOT NULL
                        )
                    )
            ORDER BY p.created_at DESC, p.id DESC
            LIMIT :fetchLimit
            """, nativeQuery = true)
    List<ParcelListRow> findFirstPage(
            @Param("userId") String userId,
            @Param("fetchLimit") int fetchLimit
    );

    @Query(value = """
            SELECT
                p.id AS "id",
                c.locker_id AS "lockerId",
                p.cell_id AS "cellId",
                p.recipient_phone AS "recipientPhone",
                p.weight_g AS "weightG",
                p.size AS "size",
                p.status AS "status",
                p.version AS "version",
                p.created_at AS "createdAt",
                p.expires_at AS "expiresAt"
            FROM parcel p
            JOIN cell c ON c.id = p.cell_id
            WHERE (
                EXISTS (
                    SELECT 1
                    FROM app_user u
                    WHERE u.id = :userId AND u.role = 'staff'
                )
                OR p.sender_id = :userId
                OR (
                    p.recipient_phone IS NOT NULL
                    AND p.recipient_phone = (
                        SELECT u.phone
                        FROM app_user u
                        WHERE u.id = :userId AND u.phone IS NOT NULL
                    )
                )
            ) AND (p.created_at, p.id) < (:cursorCreatedAt, :cursorId)
            ORDER BY p.created_at DESC, p.id DESC
            LIMIT :fetchLimit
            """, nativeQuery = true)
    List<ParcelListRow> findNextPage(
            @Param("userId") String userId,
            @Param("cursorCreatedAt") Instant cursorCreatedAt,
            @Param("cursorId") String cursorId,
            @Param("fetchLimit") int fetchLimit
    );

    @Query(value = """
            SELECT
                p.id AS "id",
                c.locker_id AS "lockerId",
                p.cell_id AS "cellId",
                p.recipient_phone AS "recipientPhone",
                p.weight_g AS "weightG",
                p.size AS "size",
                p.status AS "status",
                p.version AS "version",
                p.created_at AS "createdAt",
                p.expires_at AS "expiresAt"
            FROM parcel p
            JOIN cell c ON c.id = p.cell_id
            WHERE p.id = :parcelId
              AND (
                  EXISTS (
                      SELECT 1
                      FROM app_user u
                      WHERE u.id = :userId
                        AND u.role = 'staff'
                  )
                  OR p.sender_id = :userId
                  OR (
                        p.recipient_phone IS NOT NULL
                        AND p.recipient_phone = (
                            SELECT u.phone
                            FROM app_user u
                            WHERE u.id = :userId
                            AND u.phone IS NOT NULL
                        )
                  )
              )
            """, nativeQuery = true)
    Optional<ParcelListRow> findParcelByIdAndUserId(
            @Param("parcelId") String parcelId,
            @Param("userId") String userId
    );

    @Query(value = """
    WITH target AS MATERIALIZED (
        SELECT id, version
        FROM parcel
        WHERE id = :parcelId
          AND sender_id = :userId
        FOR UPDATE
    ),
    updated AS (
        UPDATE parcel p
        SET recipient_phone = :recipientPhone,
            version = p.version + 1
        FROM target t
        WHERE p.id = t.id
          AND t.version = :expectedVersion
        RETURNING p.version
    )
    SELECT
        CASE
            WHEN EXISTS (SELECT 1 FROM updated) THEN 'UPDATED'
            WHEN EXISTS (SELECT 1 FROM target) THEN 'STALE'
            ELSE 'NOT_FOUND'
        END AS result,
        (SELECT version FROM updated) AS version
    """, nativeQuery = true)
    Map<String, Object> updateRecipientPhoneIfVersionMatches(
            @Param("parcelId") String parcelId,
            @Param("userId") String userId,
            @Param("recipientPhone") String recipientPhone,
            @Param("expectedVersion") Long expectedVersion
    );

    @Query(value = """
    SELECT EXISTS (
        SELECT 1
        FROM parcel p
        JOIN app_user u ON u.phone = p.recipient_phone
        WHERE p.id = :parcelId
          AND u.id = :userId
          AND p.status = 'dropped'
    )
    """, nativeQuery = true)
    boolean isRecipientOfDroppedParcel(
            @Param("parcelId") String parcelId,
            @Param("userId") String userId
    );


    @Query(value = """
        SELECT
            p.id AS "id",
            c.locker_id AS "lockerId",
            p.cell_id AS "cellId",
            p.recipient_phone AS "recipientPhone",
            p.weight_g AS "weightG",
            c.size AS "size",
            p.status AS "status",
            p.version AS "version",
            p.created_at AS "createdAt",
            p.expires_at AS "expiresAt"
        FROM parcel p
        JOIN cell c ON c.id = p.cell_id
        WHERE p.id = :parcelId
          AND p.sender_id = :senderId
          AND c.status = 'reserved'
        """, nativeQuery = true)
    Optional<ParcelListRow> findParcelForDropOff(
            @Param("parcelId") String parcelId,
            @Param("senderId") String senderId
    );


    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM ParcelEntity p WHERE p.id = :parcelId")
    Optional<ParcelEntity> findByIdForUpdate(
            @Param("parcelId") String parcelId
    );


}