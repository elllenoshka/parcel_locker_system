package com.parcellocker.dpc.service;

import com.parcellocker.dpc.api.DropOffRequest;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;

@Service
public class FencingService {

    private final JdbcTemplate jdbc;

    public FencingService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private record RegisteredRole(
            String owner,
            long generation) {}

    private RegisteredRole lockRole() {
        return jdbc.queryForObject("""
                SELECT owner, generation
                FROM coordinator_generation
                WHERE role_name = 'cell-allocator'
                FOR UPDATE
                """,
                (rs, rowNum) -> new RegisteredRole(
                        rs.getString("owner"),
                        rs.getLong("generation")));
    }

    @Transactional
    public boolean register(String owner, long generation) {

        RegisteredRole current = lockRole();

        if (generation <= 0
                || generation < current.generation()) {
            return false;
        }

        if (generation == current.generation()) {
            return owner.equals(current.owner());
        }

        jdbc.update("""
                UPDATE coordinator_generation
                SET owner = ?, generation = ?
                WHERE role_name = 'cell-allocator'
                """, owner, generation);

        jdbc.update("""
                INSERT INTO coordinator_history
                    (owner, generation, registered_generation,
                     event_type)
                VALUES (?, ?, ?, 'registered')
                """, owner, generation, generation);

        return true;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean checkGeneration(
            String owner, long generation) {

        RegisteredRole current = lockRole();

        return generation > 0
                && generation == current.generation()
                && owner.equals(current.owner());
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void recordOperation(
            String owner,
            long generation,
            DropOffRequest request,
            boolean accepted,
            String reason) {

        RegisteredRole current = lockRole();

        jdbc.update("""
                INSERT INTO coordinator_history
                    (owner, generation, registered_generation,
                     event_type, drop_id, locker_id, size, reason)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """,
                owner,
                generation,
                current.generation(),
                accepted ? "accepted" : "rejected",
                request.dropId(),
                request.lockerId(),
                request.size(),
                reason);
    }
}
