package com.parcellocker.dpc.repository;

import com.parcellocker.dpc.service.LockerSnapshot;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class LockerSnapshotStore {

    private final JdbcTemplate jdbc;

    public LockerSnapshotStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public void synchronize(
            List<LockerSnapshot.CellRow> rows) {

        if (rows == null || rows.isEmpty()) {
            throw new IllegalArgumentException(
                    "Locker snapshot is empty");
        }

        // Захист від одночасної початкової синхронізації.
        jdbc.execute(
                "SELECT pg_advisory_xact_lock(761603002::bigint)");

        List<LockerSnapshot.CellRow> existing = jdbc.query("""
                SELECT locker_id, size, total, used
                FROM locker_cells
                WHERE web_managed = true
                ORDER BY locker_id, size
                FOR UPDATE
                """,
                (rs, rowNum) -> new LockerSnapshot.CellRow(
                        rs.getString("locker_id"),
                        rs.getString("size"),
                        rs.getInt("total"),
                        rs.getInt("used")
                ));

        Set<LockerSnapshot.CellRow> incoming =
                new HashSet<>(rows);

        Set<LockerSnapshot.CellRow> stored =
                new HashSet<>(existing);

        // Не перезаписуємо наявні ресурси застарілим
        // або неузгодженим станом із Web Backend.
        if (!incoming.containsAll(stored)) {
            throw new IllegalStateException(
                    "Web and DPC resource states do not match");
        }

        for (LockerSnapshot.CellRow row : rows) {

            // Повторна синхронізація не змінює ресурс.
            if (stored.contains(row)) {
                continue;
            }

            int inserted = jdbc.update("""
                    INSERT INTO locker_cells (
                        locker_id,
                        size,
                        total,
                        used,
                        web_managed
                    )
                    VALUES (?, ?, ?, ?, true)
                    ON CONFLICT (locker_id, size) DO NOTHING
                    """,
                    row.lockerId(),
                    row.size(),
                    row.total(),
                    row.used());

            if (inserted != 1) {
                throw new IllegalStateException(
                        "Resource conflict for locker "
                                + row.lockerId()
                                + ", size " + row.size());
            }
        }
    }

    public boolean existsManagedResource(
            String lockerId,
            String size) {

        Boolean exists = jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1
                    FROM locker_cells
                    WHERE locker_id = ?
                      AND size = ?
                      AND web_managed = true
                )
                """,
                Boolean.class,
                lockerId,
                size);

        return Boolean.TRUE.equals(exists);
    }
}
