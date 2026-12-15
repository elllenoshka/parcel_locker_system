package com.parcellocker.dpc.service;

import com.parcellocker.dpc.api.DropOffRequest;
import com.parcellocker.dpc.repository.DropOffRepository;
import com.parcellocker.dpc.repository.LockerCellRepository;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = "app.coordinator-enabled=false")
@EnabledIfEnvironmentVariable(
        named = "DPC_FENCING_TEST",
        matches = "true")
class FencingIntegrationTest {

    @Autowired
    private FencingService fencing;

    @Autowired
    private CellAllocator allocator;

    @Autowired
    private DropOffRepository dropOffs;

    @Autowired
    private LockerCellRepository cells;

    @Autowired
    private JdbcTemplate jdbc;

    private static final String LOCKER = "locker-fencing";

    @Test
    void rejectsStaleAndUnregisteredGenerations() {

        jdbc.update("""
                INSERT INTO locker_cells
                    (locker_id, size, total, used)
                VALUES (?, 'M', 10, 0)
                """, LOCKER);

        // Контрольні покоління для інтеграційного тесту.
        long oldGeneration = 10;
        long newGeneration = 20;

        assertTrue(fencing.register(
                "coordinator-a", oldGeneration));

        DropOffRequest first = request("fencing-first");

        allocator.allocateFenced(
                first, "coordinator-a", oldGeneration);

        assertState(first, "done");
        assertUsed(1);

        // Реєстрація нового власника ролі.
        assertTrue(fencing.register(
                "coordinator-b", newGeneration));

        assertFalse(fencing.register(
                "coordinator-a", oldGeneration));

        // Старе покоління має бути відхилене.
        DropOffRequest stale = request("fencing-stale");

        allocator.allocateFenced(
                stale, "coordinator-a", oldGeneration);

        assertState(stale, "rejected");
        assertUsed(1);

        // Незареєстроване майбутнє покоління.
        DropOffRequest future = request("fencing-future");

        allocator.allocateFenced(
                future, "coordinator-b", 30);

        assertState(future, "rejected");
        assertUsed(1);

        // Неправильний власник із поточним поколінням.
        DropOffRequest wrongOwner = request("fencing-wrong");

        allocator.allocateFenced(
                wrongOwner, "coordinator-a", newGeneration);

        assertState(wrongOwner, "rejected");
        assertUsed(1);

        // Координатор без зареєстрованого покоління.
        DropOffRequest noPermit = request("fencing-zero");

        allocator.allocateFenced(
                noPermit, "coordinator-b", 0);

        assertState(noPermit, "rejected");
        assertUsed(1);

        // Новий власник може змінювати ресурс.
        DropOffRequest second = request("fencing-second");

        allocator.allocateFenced(
                second, "coordinator-b", newGeneration);

        assertState(second, "done");
        assertUsed(2);

        // Повтор операції не займає ще одну комірку.
        allocator.allocateFenced(
                second, "coordinator-b", newGeneration);

        assertUsed(2);

        Long accepted = jdbc.queryForObject("""
                SELECT count(*)
                FROM coordinator_history
                WHERE locker_id = ?
                  AND event_type = 'accepted'
                """, Long.class, LOCKER);

        Long rejected = jdbc.queryForObject("""
                SELECT count(*)
                FROM coordinator_history
                WHERE locker_id = ?
                  AND event_type = 'rejected'
                """, Long.class, LOCKER);

        Long invalidAccepted = jdbc.queryForObject("""
                SELECT count(*)
                FROM coordinator_history
                WHERE event_type = 'accepted'
                  AND generation <> registered_generation
                """, Long.class);

        assertEquals(2L, accepted.longValue());
        assertEquals(4L, rejected.longValue());
        assertEquals(0L, invalidAccepted.longValue());

        var resource = cells.findByLocker(LOCKER).getFirst();

        assertEquals(resource.used(), resource.done());
        assertTrue(resource.used() <= resource.total());

        System.out.println("Accepted operations: " + accepted);
        System.out.println("Rejected operations: " + rejected);
        System.out.println("Invalid accepted operations: "
                + invalidAccepted);
        System.out.println("Resource invariant: OK");
    }

    private DropOffRequest request(String id) {

        DropOffRequest request = new DropOffRequest(
                id, "parcel-" + id, LOCKER, "M");

        assertTrue(dropOffs.insertQueued(request));

        return request;
    }

    private void assertState(
            DropOffRequest request, String expected) {

        var stored = dropOffs.findById(
                request.dropId()).orElseThrow();

        assertEquals(expected, stored.state());

        if ("rejected".equals(expected)) {
            assertEquals(
                    "invalid coordinator generation",
                    stored.reason());
        }
    }

    private void assertUsed(int expected) {

        int used = cells.findCounter(LOCKER, "M")
                .orElseThrow().used();

        assertEquals(expected, used);
    }
}
