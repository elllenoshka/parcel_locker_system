package com.api;

import com.api.dto.SnapshotResponse;
import com.service.LockerService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/internal")
public class InternalController {

    private final LockerService lockerService;

    public InternalController(LockerService lockerService) {
        this.lockerService = lockerService;
    }

    @GetMapping("/lockers/snapshot")
    public SnapshotResponse snapshot() {
        return new SnapshotResponse(
                lockerService.getLockerSnapshot()
        );
    }
}