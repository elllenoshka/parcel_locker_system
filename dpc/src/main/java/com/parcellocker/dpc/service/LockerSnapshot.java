package com.parcellocker.dpc.service;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

public record LockerSnapshot(List<Locker> lockers) {

    private static final Pattern ID =
            Pattern.compile("[A-Za-z0-9_.-]{1,64}");

    private static final Set<String> SIZES =
            Set.of("S", "M", "L");

    public record Locker(
            @JsonProperty("locker_id") String lockerId,
            List<Cell> cells
    ) {
    }

    public record Cell(
            String size,
            Integer total,
            Integer used
    ) {
    }

    public record CellRow(
            String lockerId,
            String size,
            int total,
            int used
    ) {
    }

    public List<CellRow> validatedRows() {

        if (lockers == null || lockers.isEmpty()) {
            throw new IllegalArgumentException(
                    "Locker snapshot is empty");
        }

        List<CellRow> rows = new ArrayList<>();
        Set<String> lockerIds = new HashSet<>();

        for (Locker locker : lockers) {

            if (locker == null
                    || locker.lockerId() == null
                    || !ID.matcher(locker.lockerId()).matches()) {

                throw new IllegalArgumentException(
                        "Invalid locker_id");
            }

            if (!lockerIds.add(locker.lockerId())) {
                throw new IllegalArgumentException(
                        "Duplicate locker_id: " + locker.lockerId());
            }

            if (locker.cells() == null) {
                throw new IllegalArgumentException(
                        "Missing cells for locker "
                                + locker.lockerId());
            }

            Set<String> sizes = new HashSet<>();

            for (Cell cell : locker.cells()) {

                if (cell == null
                        || cell.size() == null
                        || !SIZES.contains(cell.size())) {

                    throw new IllegalArgumentException(
                            "Invalid cell size");
                }

                if (!sizes.add(cell.size())) {
                    throw new IllegalArgumentException(
                            "Duplicate cell size in locker "
                                    + locker.lockerId());
                }

                if (cell.total() == null
                        || cell.used() == null
                        || cell.total() < 0
                        || cell.used() < 0
                        || cell.used() > cell.total()) {

                    throw new IllegalArgumentException(
                            "Invalid cell counters for locker "
                                    + locker.lockerId()
                                    + ", size " + cell.size());
                }

                rows.add(new CellRow(
                        locker.lockerId(),
                        cell.size(),
                        cell.total(),
                        cell.used()
                ));
            }
        }

        if (rows.isEmpty()) {
            throw new IllegalArgumentException(
                    "Snapshot contains no cell resources");
        }

        return List.copyOf(rows);
    }
}
