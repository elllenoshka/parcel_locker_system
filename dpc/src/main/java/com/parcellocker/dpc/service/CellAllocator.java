
package com.parcellocker.dpc.service;

import java.util.Locale;
import java.util.concurrent.locks.ReentrantLock;

import com.parcellocker.dpc.api.DropOffRequest;
import com.parcellocker.dpc.api.CoordinatorController;
import com.parcellocker.dpc.repository.DropOffRepository;
import com.parcellocker.dpc.repository.LockerCellRepository;
import com.parcellocker.dpc.repository.LockerCellRepository.Counter;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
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

    private final FencingService fencing;
    private final ObjectProvider<CoordinatorController> coordinator;
    private final ObjectProvider<CoordinatorPauseExperiment> pauseExperiment;

    private final String resourceMode;
    private final long raceDelayMs;

    public CellAllocator(
            PlatformTransactionManager txManager,
            LockerCellRepository cells,
            DropOffRepository dropOffs,
            FencingService fencing,
            ObjectProvider<CoordinatorController> coordinator,
            ObjectProvider<CoordinatorPauseExperiment> pauseExperiment,
            @Value("${app.resource-mode:locked}") String resourceMode,
            @Value("${app.resource-race-delay-ms:0}") long raceDelayMs) {

        this.tx = new TransactionTemplate(txManager);
        this.cells = cells;
        this.dropOffs = dropOffs;
        this.fencing = fencing;
        this.coordinator = coordinator;
        this.pauseExperiment = pauseExperiment;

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

        CoordinatorController controller =
                coordinator.getIfAvailable();

        if (controller != null) {
            var permit = controller.currentPermit();

            allocateFenced(
                    request,
                    permit.owner(),
                    permit.generation());

            return;
        }

        // Попередні режими роботи для ЛР1.
        if (resourceMode.equals("unprotected")) {

            tx.executeWithoutResult(status ->
                    allocateInTransaction(request, true, null));

            return;
        }

        lock.lock();

        try {
            tx.executeWithoutResult(status ->
                    allocateInTransaction(request, false, null));
        } finally {
            lock.unlock();
        }
    }

    /**
     * Перевірка покоління, зміна ресурсу та запис історії
     * виконуються в одній транзакції.
     */
    void allocateFenced(
            DropOffRequest request,
            String owner,
            long generation) {

        CoordinatorPauseExperiment experiment =
                pauseExperiment.getIfAvailable();

        // Керована пауза після отримання покоління.
        // Виконується до відкриття транзакції.
        if (experiment != null) {
            experiment.beforeAllocation(
                    request, owner, generation);
        }

        // Вимкнення захисту лише для тестового сценарію О6.3.
        boolean bypassFencing = experiment != null
                && generation > 0
                && experiment.bypassFencing(request);

        tx.executeWithoutResult(status -> {

            boolean valid = bypassFencing
                    || fencing.checkGeneration(owner, generation);

            var existing = dropOffs.findById(request.dropId())
                    .orElseThrow();

            boolean pending = "queued".equals(existing.state())
                    || "processing".equals(existing.state());

            if (!valid) {

                if (pending) {
                    dropOffs.updateState(
                            request.dropId(),
                            "rejected",
                            "invalid coordinator generation");
                }

                fencing.recordOperation(
                        owner,
                        generation,
                        request,
                        false,
                        "invalid coordinator generation");

                return;
            }

            if (!pending) {
                return;
            }

            boolean accepted =
                    allocateInTransaction(
                            request, false, experiment);

            fencing.recordOperation(
                    owner,
                    generation,
                    request,
                    accepted,
                    accepted ? null : "no free cells");
        });
    }

    private boolean allocateInTransaction(
            DropOffRequest request,
            boolean demonstrateRace,
            CoordinatorPauseExperiment experiment) {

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

        // Контрольна точка експерименту після читання ресурсу.
        if (experiment != null) {
            experiment.afterCounterRead(request, counter);
        }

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

            return false;
        }

        if (demonstrateRace) {
            pauseForRaceTest();
        }

        cells.setUsed(
                request.lockerId(),
                request.size(),
                counter.used() + 1
        );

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

        return true;
    }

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
