package com.db.repository;

import com.db.entity.CellEntity;
import com.db.projection.LockerFreeCells;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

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
}
