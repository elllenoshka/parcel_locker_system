package com.parcellocker.dpc.api;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class HistoryController {

    private final JdbcTemplate jdbc;

    public HistoryController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record HistoryRow(
            long id,
            String owner,
            long generation,
            long registered_generation,
            String event_type,
            String drop_id,
            String locker_id,
            String size,
            String reason,
            String created_at) {}

    @GetMapping("/v1/history")
    public Map<String, List<HistoryRow>> history() {

        List<HistoryRow> rows = jdbc.query("""
                SELECT id, owner, generation,
                       registered_generation,
                       event_type, drop_id,
                       locker_id, size, reason, created_at
                FROM coordinator_history
                ORDER BY id
                """,
                (rs, rowNum) -> new HistoryRow(
                        rs.getLong("id"),
                        rs.getString("owner"),
                        rs.getLong("generation"),
                        rs.getLong("registered_generation"),
                        rs.getString("event_type"),
                        rs.getString("drop_id"),
                        rs.getString("locker_id"),
                        rs.getString("size"),
                        rs.getString("reason"),
                        rs.getObject(
                                "created_at",
                                OffsetDateTime.class)
                                .toInstant().toString()));

        return Map.of("items", rows);
    }

    @GetMapping("/v1/history/check")
    public Map<String, Object> checkHistory() {

        List<HistoryRow> rows = history().get("items");

        boolean generationsValid = rows.stream()
                .allMatch(row ->
                        row.generation() >= 0
                        && row.registered_generation() >= 0
                        && row.generation() <= row.registered_generation());

        return Map.of(
                "ok", generationsValid,
                "items", rows,
                "count", rows.size());
    }
}
