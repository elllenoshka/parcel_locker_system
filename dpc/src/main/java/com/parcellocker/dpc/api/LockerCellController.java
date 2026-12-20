package com.parcellocker.dpc.api;

import java.util.List;
import java.util.Map;

import com.parcellocker.dpc.repository.LockerCellRepository;
import com.parcellocker.dpc.repository.LockerCellRepository.CellRow;
import com.parcellocker.dpc.service.LockerSyncService;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1")
public class LockerCellController {

    private final LockerCellRepository cells;
    private final ObjectProvider<LockerSyncService> lockerSync;

    public LockerCellController(
            LockerCellRepository cells,
            ObjectProvider<LockerSyncService> lockerSync) {

        this.cells = cells;
        this.lockerSync = lockerSync;
    }

    @GetMapping("/locker-sync")
    public Map<String, Boolean> synchronizationStatus() {

        LockerSyncService sync = lockerSync.getIfAvailable();

        return Map.of(
                "enabled", sync != null,
                "ready", sync == null || sync.isReady()
        );
    }

    @GetMapping("/locker-cells/{lockerId}")
    public LockerCellsResponse get(
            @PathVariable("lockerId") String lockerId) {

        LockerSyncService sync = lockerSync.getIfAvailable();

        if (sync != null && !sync.isReady()) {

            throw new ApiException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Locker synchronization pending",
                    "Locker resources are not synchronized",
                    5);
        }

        List<CellRow> rows = cells.findByLocker(lockerId);

        // У режимі інтеграції показуємо лише ресурси Web.
        if (sync != null) {

            rows = rows.stream()
                    .filter(row -> sync.containsResource(
                            lockerId, row.size()))
                    .toList();
        }

        if (rows.isEmpty()) {

            throw new ApiException(
                    HttpStatus.NOT_FOUND,
                    "Locker not found",
                    "No locker " + lockerId);
        }

        List<CellState> states = rows.stream()
                .map(r -> new CellState(
                        r.size(),
                        r.total(),
                        r.used(),
                        r.total() - r.used(),
                        r.done()))
                .toList();

        boolean invariantOk = rows.stream()
                .allMatch(r ->
                        r.used() >= 0
                                && r.used() <= r.total()
                                && (sync != null
                                    || r.used() == r.done()));

        return new LockerCellsResponse(
                lockerId,
                states,
                invariantOk);
    }
}
