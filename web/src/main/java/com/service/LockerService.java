package com.service;

import com.api.dto.FreeCells;
import com.api.dto.LockerResponse;
import com.db.projection.LockerFreeCells;
import com.db.repository.CellRepository;
import com.db.repository.LockerRepository;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class LockerService {
    private final CellRepository cellRepository;

    public LockerService(CellRepository cellRepository) {
        this.cellRepository = cellRepository;
    }

    public List<LockerResponse> getLockersWithFreeCells(String size) {
        List<LockerFreeCells> lockerFreeCells = cellRepository.countFreeCellsByLocker(size);
        return lockerFreeCells.stream()
                .map(x-> new LockerResponse(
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


}
