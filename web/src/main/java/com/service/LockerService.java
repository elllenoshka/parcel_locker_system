package com.service;

import com.api.dto.CellSnapshotResponse;
import com.api.dto.FreeCells;
import com.api.dto.LockerResponse;
import com.api.dto.LockerSnapshotResponse;
import com.db.projection.CellSnapshotProjection;
import com.db.projection.LockerFreeCells;
import com.db.repository.CellRepository;
import com.db.repository.LockerRepository;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
public class LockerService {
    private final CellRepository cellRepository;
    private final LockerRepository lockerRepository;

    public LockerService(CellRepository cellRepository,
                         LockerRepository lockerRepository) {
        this.cellRepository = cellRepository;
        this.lockerRepository = lockerRepository;
    }

    public List<LockerResponse> getLockersWithFreeCells(String size) {
        List<LockerFreeCells> lockerFreeCells = cellRepository.countFreeCellsByLocker(size);
        return lockerFreeCells.stream()
                .map(x -> new LockerResponse(
                        x.getLockerId(),
                        x.getAddress(),
                        x.getTz(),
                        new FreeCells(
                                x.getFreeS(),
                                x.getFreeM(),
                                x.getFreeL()
                        )
                )).toList();
    }

    public List<LockerSnapshotResponse> getLockerSnapshot() {
        List<CellSnapshotProjection> projections =
                lockerRepository.getLockerSnapshot();

        Map<String, List<CellSnapshotProjection>> grouped =
                projections.stream()
                        .collect(Collectors.groupingBy(
                                CellSnapshotProjection::getLockerId,
                                LinkedHashMap::new,
                                Collectors.toList()
                        ));

        return grouped.entrySet().stream()
                .map(entry -> new LockerSnapshotResponse(
                        entry.getKey(),
                        entry.getValue().stream()
                                .map(row -> new CellSnapshotResponse(
                                        row.getSize(),
                                        row.getTotal().intValue(),
                                        row.getUsed().intValue()
                                ))
                                .toList()
                ))
                .toList();
    }

}