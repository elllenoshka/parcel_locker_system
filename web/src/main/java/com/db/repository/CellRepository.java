package com.db.repository;

import com.db.entity.CellEntity;
import com.db.projection.LockerFreeCells;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

public interface CellRepository extends JpaRepository<CellEntity, String> {

    @Query(value = """
                    SELECT
                        l.id AS "lockerId",
                        l.address AS "address",
                        l.tz AS "tz",
                        COUNT(*) FILTER (WHERE c.size = 'S') AS "freeS",
                        COUNT(*) FILTER (WHERE c.size = 'M') AS "freeM",
                        COUNT(*) FILTER (WHERE c.size = 'L') AS "freeL"
                    FROM locker l JOIN cell c ON c.locker_id = l.id
                    WHERE c.status = 'free'
                    GROUP BY l.id, l.address, l.tz
                    HAVING
                        CASE :size
                            WHEN 'S' THEN COUNT(*) > 0
                            WHEN 'M' THEN COUNT(*) FILTER (WHERE c.size IN ('M', 'L')) > 0
                            WHEN 'L' THEN COUNT(*) FILTER (WHERE c.size = 'L') > 0
                            ELSE COUNT(*) > 0
                        END
            """, nativeQuery = true)
    List<LockerFreeCells> countFreeCellsByLocker(String size);

    @Query(value = """
        SELECT *
        FROM cell
        WHERE locker_id = :lockerId
          AND status = 'free'
          AND (
              (:size = 'S' AND size IN ('S', 'M', 'L'))
              OR (:size = 'M' AND size IN ('M', 'L'))
              OR (:size = 'L' AND size = 'L')
          )
        ORDER BY
            CASE size
                WHEN 'S' THEN 1
                WHEN 'M' THEN 2
                WHEN 'L' THEN 3
            END,
            id
        LIMIT 1
        FOR UPDATE SKIP LOCKED
        """, nativeQuery = true)
    Optional<CellEntity> findAvailableCellForUpdate(
            @Param("lockerId") String lockerId,
            @Param("size") String size
    );

    @Modifying
    @Transactional
    @Query(value = """
    UPDATE cell
    SET status = 'out_of_service',
        version = version + 1
    WHERE id = :cellId
      AND status = 'free'
    """, nativeQuery = true)
    int takeOutOfService(@Param("cellId") String cellId);


    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM CellEntity c WHERE c.id = :cellId")
    Optional<CellEntity> findByIdForUpdate(
            @Param("cellId") String cellId
    );
}
