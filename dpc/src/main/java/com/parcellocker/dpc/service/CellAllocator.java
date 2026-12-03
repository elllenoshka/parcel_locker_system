package com.parcellocker.dpc.service;

import java.util.Locale;
import java.util.concurrent.locks.ReentrantLock;

import com.parcellocker.dpc.api.DropOffRequest;
import com.parcellocker.dpc.repository.DropOffRepository;
import com.parcellocker.dpc.repository.LockerCellRepository;
import com.parcellocker.dpc.repository.LockerCellRepository.Counter;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class CellAllocator {

    private static final Logger log =
            LoggerFactory.getLogger(CellAllocator.class);

    private final ReentrantLock lock = new ReentrantLock();

    private final TransactionTemplate tx;
    private final LockerCellRepository cells;
    private final DropOffRepository dropOffs;

    private final String resourceMode;
    private final long raceDelayMs;

    public CellAllocator(
            PlatformTransactionManager txManager,
            LockerCellRepository cells,
            DropOffRepository dropOffs,
            @Value("${app.resource-mode:locked}") String resourceMode,
            @Value("${app.resource-race-delay-ms:0}") long raceDelayMs) {

        this.tx = new TransactionTemplate(txManager);
        this.cells = cells;
        this.dropOffs = dropOffs;

        this.resourceMode = resourceMode.trim().toLowerCase(Locale.ROOT);
        this.raceDelayMs = raceDelayMs;

        if (!this.resourceMode.equals("locked")
                && !this.resourceMode.equals("unprotected")) {
            throw new IllegalArgumentException(
                    "RESOURCE_MODE must be locked or unprotected");
        }

        if (raceDelayMs < 0) {
            throw new IllegalArgumentException(
                    "RESOURCE_RACE_DELAY_MS cannot be negative");
        }

        log.info(
                "CELL_ALLOCATOR_STARTED mode={} race_delay_ms={}",
                this.resourceMode,
                raceDelayMs
        );
    }

    /**
     * Виділяє комірку та змінює стан запиту.
     */
    public void allocate(DropOffRequest request) {

        if (resourceMode.equals("unprotected")) {

            // Демонстраційний режим без блокування.
            tx.executeWithoutResult(status ->
                    allocateInTransaction(request, true));

            return;
        }

        // Робочий режим: критична секція захищена.
        lock.lock();

        try {
            tx.executeWithoutResult(status ->
                    allocateInTransaction(request, false));
        } finally {
            lock.unlock();
        }
    }

    /**
     * Перевірка ресурсу та його зміна
     * виконуються в одній транзакції.
     */
    private void allocateInTransaction(
            DropOffRequest request,
            boolean demonstrateRace) {

        Counter counter = cells.findCounter(
                request.lockerId(),
                request.size()
        ).orElseThrow(() ->
                new IllegalStateException("locker cells not found"));

        log.info(
                "CELL_ALLOCATOR_READ drop_id={} used={} total={}",
                request.dropId(),
                counter.used(),
                counter.total()
        );

        // Перевірка наявності вільної комірки.
        if (counter.used() >= counter.total()) {

            dropOffs.updateState(
                    request.dropId(),
                    "rejected",
                    "no free cells"
            );

            log.info(
                    "CELL_ALLOCATOR_REJECTED drop_id={}",
                    request.dropId()
            );

            return;
        }

        // Затримка лише для демонстрації гонки потоків.
        if (demonstrateRace) {
            pauseForRaceTest();
        }

        // Збільшення лічильника.
        cells.setUsed(
                request.lockerId(),
                request.size(),
                counter.used() + 1
        );

        // Фіксація успішного закладання.
        dropOffs.updateState(
                request.dropId(),
                "done",
                null
        );

        log.info(
                "CELL_ALLOCATOR_DONE drop_id={} new_used={}",
                request.dropId(),
                counter.used() + 1
        );
    }

    /**
     * Штучно збільшує вікно гонки потоків.
     * Використовується тільки в unprotected режимі.
     */
    private void pauseForRaceTest() {

        if (raceDelayMs == 0) {
            return;
        }

        try {
            Thread.sleep(raceDelayMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();

            throw new IllegalStateException(
                    "Race test interrupted", e);
        }
    }
}