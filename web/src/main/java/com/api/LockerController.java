package com.api;

import com.api.dto.LockerResponse;
import com.service.LockerService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/v1/lockers")
public class LockerController {

    private final LockerService lockerService;

    public LockerController(LockerService lockerService) {
        this.lockerService = lockerService;
    }

    @GetMapping
    public Map<String,List<LockerResponse>> getAllLockers(
            @RequestParam(required = false) String size) {
        if (size != null && !size.equals("S") && !size.equals("M") && !size.equals("L")) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "The request is invalid."
            );
        }
        return Map.of("items", lockerService.getLockersWithFreeCells(size));
    }
}
