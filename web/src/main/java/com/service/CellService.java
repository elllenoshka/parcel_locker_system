
package com.service;

import com.db.repository.CellRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class CellService {

    private final CellRepository cellRepository;

    public CellService(CellRepository cellRepository) {
        this.cellRepository = cellRepository;
    }

    @Transactional
    public void takeOutOfService(String cellId) {
        int updated = cellRepository.takeOutOfService(cellId);

        if (updated == 1) {
            return;
        }

        if (!cellRepository.existsById(cellId)) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "Cell not found."
            );
        }

        throw new ResponseStatusException(
                HttpStatus.CONFLICT,
                "Only a free cell can be taken out of service."
        );
    }
}